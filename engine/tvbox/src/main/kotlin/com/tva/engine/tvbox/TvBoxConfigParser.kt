package com.tva.engine.tvbox

import com.tva.core.model.LiveSourceConfig
import com.tva.core.model.SiteConfig
import com.tva.core.model.TvBoxConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Multi-format config parser supporting:
 * 1. Standard TVBox JSON (`sites` + `lives`) with // and /* */ comment tolerance
 * 2. MoonTV / LibreTV JSON (`api_site` map of Apple CMS endpoints)
 * 3. TVBox Multi-Repo JSON (`urls` list of sub-config URLs)
 */
@Singleton
class TvBoxConfigParser @Inject constructor() {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(rawText: String): Result<TvBoxConfig> = runCatching {
        val cleaned = stripJsonComments(rawText).trim()
        require(cleaned.startsWith("{")) { "配置内容不是有效的 JSON 格式" }
        val root = json.parseToJsonElement(cleaned).jsonObject

        val tvboxSites = root["sites"]
            ?.takeIf { it is JsonArray }
            ?.jsonArray
            ?.mapNotNull { elem -> parseSite(elem as? JsonObject ?: return@mapNotNull null) }
            .orEmpty()

        val moonTvSites = (root["api_site"] as? JsonObject)
            ?.entries
            ?.mapNotNull { (key, value) -> parseApiSiteEntry(key, value as? JsonObject ?: return@mapNotNull null) }
            .orEmpty()

        val mergedSites = (tvboxSites + moonTvSites).distinctBy { it.api.trimEnd('/') }

        val lives = root["lives"]
            ?.takeIf { it is JsonArray }
            ?.jsonArray
            ?.mapNotNull { elem -> parseLive(elem as? JsonObject ?: return@mapNotNull null) }
            .orEmpty()

        TvBoxConfig(
            sites = mergedSites,
            lives = lives,
            spider = root["spider"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            wallpaper = root["wallpaper"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    /**
     * Extracts sub-repository URLs if the JSON is a TVBox multi-repo (`{"urls":[...]}`).
     */
    fun extractMultiRepoUrls(rawText: String): List<Pair<String, String>> = runCatching {
        val cleaned = stripJsonComments(rawText).trim()
        if (!cleaned.startsWith("{")) return emptyList()
        val root = json.parseToJsonElement(cleaned).jsonObject
        val urls = root["urls"] as? JsonArray ?: return emptyList()
        urls.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "子片源仓" }
            if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
                name to url
            } else {
                null
            }
        }
    }.getOrDefault(emptyList())

    private fun parseSite(obj: JsonObject): SiteConfig? {
        val key = obj["key"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val api = obj["api"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (key.isBlank() || api.isBlank()) return null

        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { key }
        val type = obj["type"]?.jsonPrimitive?.intOrNull ?: 1
        val searchable = obj["searchable"]?.jsonPrimitive?.intOrNull?.let { it != 0 }
            ?: obj["searchable"]?.jsonPrimitive?.booleanOrNull
            ?: true
        val quickSearch = obj["quickSearch"]?.jsonPrimitive?.intOrNull?.let { it != 0 }
            ?: obj["quickSearch"]?.jsonPrimitive?.booleanOrNull
            ?: true
        val ext = when (val extElem = obj["ext"]) {
            null -> ""
            is JsonPrimitive -> extElem.contentOrNull.orEmpty()
            else -> extElem.toString()
        }

        return SiteConfig(
            key = key,
            name = name,
            type = type,
            api = api,
            searchable = searchable,
            quickSearch = quickSearch,
            ext = ext,
        )
    }

    private fun parseApiSiteEntry(key: String, obj: JsonObject): SiteConfig? {
        val api = obj["api"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (api.isBlank()) return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { key }
        return SiteConfig(
            key = key,
            name = name,
            type = 1,
            api = api,
            searchable = true,
            quickSearch = true,
        )
    }

    private fun parseLive(obj: JsonObject): LiveSourceConfig? {
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (url.isBlank()) return null
        return LiveSourceConfig(
            name = name.ifBlank { "直播源" },
            url = url,
            epg = obj["epg"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    internal fun stripJsonComments(input: String): String {
        val out = StringBuilder(input.length)
        var inString = false
        var escaped = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (inString) {
                out.append(c)
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
                i++
                continue
            }
            if (c == '"') {
                inString = true
                out.append(c)
                i++
            } else if (c == '/' && i + 1 < input.length && input[i + 1] == '/') {
                i += 2
                while (i < input.length && input[i] != '\n') i++
            } else if (c == '/' && i + 1 < input.length && input[i + 1] == '*') {
                i += 2
                while (i + 1 < input.length && !(input[i] == '*' && input[i + 1] == '/')) i++
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
