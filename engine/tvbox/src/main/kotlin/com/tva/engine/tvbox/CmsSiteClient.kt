package com.tva.engine.tvbox

import com.tva.core.model.HomeContentResult
import com.tva.core.model.SiteConfig
import com.tva.core.model.VodCategory
import com.tva.core.model.VodDetail
import com.tva.core.model.VodEpisode
import com.tva.core.model.VodItem
import com.tva.core.model.VodPlayGroup
import com.tva.core.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Full Apple CMS (MacCMS v10) JSON & XML API client — supports standard TVBox
 * type=1 (JSON) and type=0 (XML) vod resource sites with automatic format sniffing.
 */
@Singleton
class CmsSiteClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val pruner: SourcePruner,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fetchHome(site: SiteConfig): Result<HomeContentResult> = withContext(Dispatchers.IO) {
        runCatching {
            val categories = runCatching {
                val listRaw = executeGet(site, mapOf("ac" to "list"))
                parseCategories(listRaw)
            }.getOrDefault(emptyList())

            val itemsRaw = executeGet(site, mapOf("ac" to "detail", "pg" to "1"))
            val items = parseVodList(itemsRaw, site)

            HomeContentResult(
                siteKey = site.key,
                siteName = site.name,
                categories = categories,
                items = items,
            )
        }
    }

    suspend fun fetchCategory(
        site: SiteConfig,
        typeId: String,
        page: Int = 1,
    ): Result<List<VodItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val params = buildMap {
                put("ac", "detail")
                put("pg", page.coerceAtLeast(1).toString())
                if (typeId.isNotBlank() && typeId != "all") {
                    put("t", typeId)
                }
            }
            val raw = executeGet(site, params)
            parseVodList(raw, site)
        }
    }

    suspend fun search(
        site: SiteConfig,
        keyword: String,
        page: Int = 1,
    ): Result<List<VodItem>> = withContext(Dispatchers.IO) {
        runCatching {
            require(keyword.isNotBlank()) { "Keyword cannot be blank" }
            val raw = executeGet(
                site,
                mapOf(
                    "ac" to "detail",
                    "wd" to keyword.trim(),
                    "pg" to page.coerceAtLeast(1).toString(),
                ),
            )
            parseVodList(raw, site)
        }
    }

    suspend fun fetchDetail(
        site: SiteConfig,
        vodId: String,
    ): Result<VodDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = executeGet(site, mapOf("ac" to "detail", "ids" to vodId))
            parseVodDetail(raw, site, vodId)
        }
    }

    private suspend fun executeGet(site: SiteConfig, queryParams: Map<String, String>): String {
        val parsed = site.api.trim().toHttpUrlOrNull()
            ?: error("Invalid site API URL: ${site.api}")
        val urlBuilder = parsed.newBuilder()
        queryParams.forEach { (k, v) -> urlBuilder.setQueryParameter(k, v) }

        val reqBuilder = Request.Builder().url(urlBuilder.build()).get()
        site.headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        okHttpClient.executeCancellable(reqBuilder.build()).use { resp ->
            if (!resp.isSuccessful) {
                error("Site ${site.name} HTTP ${resp.code}")
            }
            return resp.body?.string().orEmpty().trim()
        }
    }

    internal fun parseCategories(raw: String): List<VodCategory> {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("<")) {
            val doc = Jsoup.parse(trimmed, "", Parser.xmlParser())
            doc.select("class > ty").mapNotNull { el ->
                val id = el.attr("id").trim()
                val name = el.text().trim()
                if (id.isNotBlank() && name.isNotBlank()) VodCategory(id, name) else null
            }
        } else {
            val root = json.parseToJsonElement(trimmed).jsonObject
            val arr = root["class"] as? JsonArray ?: return emptyList()
            arr.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["type_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val name = obj["type_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (id.isNotBlank() && name.isNotBlank()) VodCategory(id, name) else null
            }
        }
    }

    internal fun parseVodList(raw: String, site: SiteConfig): List<VodItem> {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("<")) {
            val doc = Jsoup.parse(trimmed, "", Parser.xmlParser())
            doc.select("list > video").mapNotNull { video ->
                val id = video.selectFirst("id")?.text()?.trim().orEmpty()
                val name = video.selectFirst("name")?.text()?.trim().orEmpty()
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                VodItem(
                    id = id,
                    siteKey = site.key,
                    siteName = site.name,
                    title = name,
                    posterUrl = video.selectFirst("pic")?.text()?.trim().orEmpty(),
                    remarks = video.selectFirst("note")?.text()?.trim().orEmpty(),
                    year = video.selectFirst("year")?.text()?.trim().orEmpty(),
                    synopsis = cleanHtmlText(video.selectFirst("des")?.text().orEmpty()),
                )
            }
        } else {
            val root = json.parseToJsonElement(trimmed).jsonObject
            val list = root["list"] as? JsonArray ?: return emptyList()
            list.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj.str("vod_id")
                val name = obj.str("vod_name")
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                VodItem(
                    id = id,
                    siteKey = site.key,
                    siteName = site.name,
                    title = name,
                    posterUrl = obj.str("vod_pic"),
                    remarks = obj.str("vod_remarks"),
                    year = obj.str("vod_year"),
                    rating = obj.str("vod_douban_score").ifBlank { obj.str("vod_score") },
                    synopsis = cleanHtmlText(obj.str("vod_content").ifBlank { obj.str("vod_blurb") }),
                )
            }
        }
    }

    internal fun parseVodDetail(raw: String, site: SiteConfig, fallbackId: String): VodDetail {
        val trimmed = raw.trim()
        if (trimmed.startsWith("<")) {
            val doc = Jsoup.parse(trimmed, "", Parser.xmlParser())
            val video = doc.selectFirst("list > video")
                ?: error("No <video> found in XML detail response")
            val groups = video.select("dl > dd").mapNotNull { dd ->
                val flag = dd.attr("flag").trim().ifBlank { "默认线路" }
                val episodes = parseEpisodeBlock(dd.text().trim())
                if (episodes.isEmpty()) null else scoreAndPruneGroup(site.name, flag, episodes)
            }.sortedWith(compareBy<VodPlayGroup> { it.pruned }.thenByDescending { it.score })

            return VodDetail(
                id = video.selectFirst("id")?.text()?.trim().orEmpty().ifBlank { fallbackId },
                siteKey = site.key,
                siteName = site.name,
                title = video.selectFirst("name")?.text()?.trim().orEmpty(),
                posterUrl = video.selectFirst("pic")?.text()?.trim().orEmpty(),
                year = video.selectFirst("year")?.text()?.trim().orEmpty(),
                area = video.selectFirst("area")?.text()?.trim().orEmpty(),
                genre = video.selectFirst("type")?.text()?.trim().orEmpty(),
                actors = video.selectFirst("actor")?.text()?.trim().orEmpty(),
                director = video.selectFirst("director")?.text()?.trim().orEmpty(),
                remarks = video.selectFirst("note")?.text()?.trim().orEmpty(),
                synopsis = cleanHtmlText(video.selectFirst("des")?.text().orEmpty()),
                playGroups = groups,
            )
        } else {
            val root = json.parseToJsonElement(trimmed).jsonObject
            val obj = (root["list"] as? JsonArray)?.firstOrNull() as? JsonObject
                ?: error("Empty detail list for vodId=$fallbackId")

            val flags = obj.str("vod_play_from").split("$$$")
            val urlBlocks = obj.str("vod_play_url").split("$$$")

            val groups = urlBlocks.mapIndexedNotNull { idx, block ->
                val flag = flags.getOrNull(idx)?.trim().orEmpty().ifBlank { "线路 ${idx + 1}" }
                val episodes = parseEpisodeBlock(block)
                if (episodes.isEmpty()) null else scoreAndPruneGroup(site.name, flag, episodes)
            }.sortedWith(compareBy<VodPlayGroup> { it.pruned }.thenByDescending { it.score })

            return VodDetail(
                id = obj.str("vod_id").ifBlank { fallbackId },
                siteKey = site.key,
                siteName = site.name,
                title = obj.str("vod_name"),
                posterUrl = obj.str("vod_pic"),
                year = obj.str("vod_year"),
                area = obj.str("vod_area"),
                genre = obj.str("type_name"),
                rating = obj.str("vod_douban_score").ifBlank { obj.str("vod_score") },
                actors = obj.str("vod_actor"),
                director = obj.str("vod_director"),
                remarks = obj.str("vod_remarks"),
                synopsis = cleanHtmlText(obj.str("vod_content").ifBlank { obj.str("vod_blurb") }),
                playGroups = groups,
            )
        }
    }

    internal fun parseEpisodeBlock(block: String): List<VodEpisode> {
        if (block.isBlank()) return emptyList()
        return block.split("#")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexedNotNull { index, entry ->
                val dollarIdx = entry.indexOf('$')
                val (name, url) = if (dollarIdx > 0) {
                    entry.substring(0, dollarIdx).trim() to entry.substring(dollarIdx + 1).trim()
                } else {
                    "第${index + 1}集" to entry
                }
                if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
                    VodEpisode(name = name.ifBlank { "第${index + 1}集" }, url = url)
                } else {
                    null
                }
            }
    }

    private fun scoreAndPruneGroup(
        siteName: String,
        flag: String,
        episodes: List<VodEpisode>,
    ): VodPlayGroup {
        val sampleUrl = episodes.firstOrNull()?.url.orEmpty()
        val evaluated = pruner.evaluate(
            com.tva.core.model.StreamCandidate(
                siteKey = "",
                siteName = siteName,
                label = flag,
                url = sampleUrl,
                resolutionTag = if (sampleUrl.contains(".m3u8", ignoreCase = true)) "HLS" else "",
            ),
        )
        // Prefer direct m3u8 / mp4 streams over web-embed links
        val directBonus = if (sampleUrl.contains(".m3u8", ignoreCase = true) ||
            sampleUrl.contains(".mp4", ignoreCase = true)
        ) 20f else 0f
        return VodPlayGroup(
            flag = flag,
            episodes = episodes,
            pruned = evaluated.pruned,
            pruneReason = evaluated.pruneReason,
            score = (evaluated.healthScore + directBonus).coerceAtMost(100f),
        )
    }

    private fun JsonObject.str(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

    private fun cleanHtmlText(raw: String): String =
        if (raw.contains("<")) Jsoup.parse(raw).text().trim() else raw.trim()
}
