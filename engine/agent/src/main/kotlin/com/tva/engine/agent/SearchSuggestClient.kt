package com.tva.engine.agent

import com.tva.core.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides instant China-direct TV search suggestions (supporting Pinyin initials like
 * "lldq" -> "流浪地球", "mcdjj" -> "漫长的季节") and trending hot search chips.
 */
@Singleton
class SearchSuggestClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fetchSuggestions(
        query: String,
        suggestBaseUrl: String = DEFAULT_SUGGEST_BASE,
    ): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = "${suggestBaseUrl.trimEnd('/')}/?if=mobile&key=$encoded"
        withTimeoutOrNull(3_500L) {
            runCatching {
                val req = Request.Builder().url(url).get().build()
                okHttpClient.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    parseIqiyiSuggestions(resp.body?.string().orEmpty())
                }
            }.getOrDefault(emptyList())
        }.orEmpty()
    }

    suspend fun fetchHotKeywords(
        hotRankBaseUrl: String = DEFAULT_HOT_RANK_BASE,
    ): List<String> = withContext(Dispatchers.IO) {
        val url = "${hotRankBaseUrl.trimEnd('/')}/v1/rank?cat=2"
        val fetched = withTimeoutOrNull(3_500L) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("Referer", "https://www.360kan.com/rank/general")
                    .get()
                    .build()
                okHttpClient.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    parseHotKeywords(resp.body?.string().orEmpty())
                }
            }.getOrDefault(emptyList())
        }.orEmpty()
        fetched.ifEmpty { FALLBACK_HOT_WORDS }
    }

    internal fun parseIqiyiSuggestions(rawJson: String): List<String> = runCatching {
        val root = json.parseToJsonElement(rawJson.trim()).jsonObject
        val arr = root["data"] as? JsonArray ?: return emptyList()
        arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
        }.distinct().take(10)
    }.getOrDefault(emptyList())

    internal fun parseHotKeywords(rawJson: String): List<String> = runCatching {
        val root = json.parseToJsonElement(rawJson.trim()).jsonObject
        val arr = root["data"] as? JsonArray ?: return emptyList()
        arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            obj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
        }.distinct().take(10)
    }.getOrDefault(emptyList())

    companion object {
        const val DEFAULT_SUGGEST_BASE = "https://suggest.video.iqiyi.com"
        const val DEFAULT_HOT_RANK_BASE = "https://api.web.360kan.com"

        val FALLBACK_HOT_WORDS = listOf(
            "漫长的季节", "流浪地球2", "三体", "狂飙",
            "庆余年", "星际穿越", "繁花", "唐朝诡事录",
        )
    }
}
