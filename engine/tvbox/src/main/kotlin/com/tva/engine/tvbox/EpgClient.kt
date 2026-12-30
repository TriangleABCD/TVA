package com.tva.engine.tvbox

import com.tva.core.model.EpgProgram
import com.tva.core.model.LiveChannelEpg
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight EPG client supporting:
 * 1. DIYP JSON EPG endpoints (`?ch=CCTV1&date=yyyy-MM-dd`) — instant, tiny payload per channel
 * 2. Standard XMLTV XML (`<programme channel="..." start="..." stop="..."><title>...</title></programme>`)
 */
@Singleton
class EpgClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val cache = ConcurrentHashMap<String, List<EpgProgram>>()

    suspend fun fetchChannelEpg(
        channelName: String,
        epgBaseUrl: String = BuiltInLiveIndexes.DEFAULT_DIYP_EPG_URL,
        nowMs: Long = System.currentTimeMillis(),
    ): LiveChannelEpg = withContext(Dispatchers.IO) {
        val cleanName = channelName.trim()
        if (cleanName.isBlank()) return@withContext LiveChannelEpg(channelName = "")
        val dateStr = formatDate(nowMs)
        val cacheKey = "$cleanName|$dateStr"

        val programs = cache[cacheKey] ?: run {
            val fetched = fetchDiypPrograms(
                channelName = cleanName,
                epgBaseUrl = epgBaseUrl.ifBlank { BuiltInLiveIndexes.DEFAULT_DIYP_EPG_URL },
                dateStr = dateStr,
            )
            if (fetched.isNotEmpty()) {
                cache[cacheKey] = fetched
            }
            fetched
        }

        pickCurrentAndNext(cleanName, programs, nowMs)
    }

    private suspend fun fetchDiypPrograms(
        channelName: String,
        epgBaseUrl: String,
        dateStr: String,
    ): List<EpgProgram> {
        val base = epgBaseUrl.trim()
        // If URL looks like an XMLTV file, skip DIYP query mode
        if (base.endsWith(".xml", ignoreCase = true) || base.endsWith(".xml.gz", ignoreCase = true)) {
            return emptyList()
        }
        val queryUrl = base.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("ch", channelName.replace("-", ""))
            ?.addQueryParameter("date", dateStr)
            ?.build()
            ?: return emptyList()

        return withTimeoutOrNull(4_000L) {
            runCatching {
                val req = Request.Builder().url(queryUrl).get().build()
                okHttpClient.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val body = resp.body?.string().orEmpty()
                    parseDiypJson(body, dateStr)
                }
            }.getOrDefault(emptyList())
        }.orEmpty()
    }

    fun parseDiypJson(rawJson: String, dateStr: String): List<EpgProgram> = runCatching {
        val root = json.parseToJsonElement(rawJson.trim()).jsonObject
        val arr = root["epg_data"] as? JsonArray ?: return emptyList()
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val start = obj["start"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val end = obj["end"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isBlank() || start.isBlank() || end.isBlank()) return@mapNotNull null
            val startMs = sdf.parse("$dateStr $start")?.time ?: return@mapNotNull null
            var endMs = sdf.parse("$dateStr $end")?.time ?: return@mapNotNull null
            if (endMs <= startMs) endMs += 24L * 3600L * 1000L
            EpgProgram(title = title, startEpochMs = startMs, endEpochMs = endMs)
        }.sortedBy { it.startEpochMs }
    }.getOrDefault(emptyList())

    fun parseXmlTv(xmlContent: String, targetChannelIdOrName: String, nowMs: Long = System.currentTimeMillis()): LiveChannelEpg {
        val doc = Jsoup.parse(xmlContent, "", Parser.xmlParser())
        val normalizedTarget = targetChannelIdOrName.replace("-", "").lowercase()
        val programs = doc.select("programme").mapNotNull { elem ->
            val ch = elem.attr("channel").replace("-", "").lowercase()
            if (ch != normalizedTarget && !ch.contains(normalizedTarget)) return@mapNotNull null
            val title = elem.selectFirst("title")?.text()?.trim().orEmpty()
            val startMs = parseXmlTvTimestamp(elem.attr("start")) ?: return@mapNotNull null
            val endMs = parseXmlTvTimestamp(elem.attr("stop")) ?: return@mapNotNull null
            if (title.isBlank()) return@mapNotNull null
            EpgProgram(title = title, startEpochMs = startMs, endEpochMs = endMs)
        }.sortedBy { it.startEpochMs }
        return pickCurrentAndNext(targetChannelIdOrName, programs, nowMs)
    }

    fun pickCurrentAndNext(channelName: String, programs: List<EpgProgram>, nowMs: Long): LiveChannelEpg {
        val currentIdx = programs.indexOfFirst { it.isLiveAt(nowMs) }
        val current = programs.getOrNull(currentIdx)
        val next = if (currentIdx >= 0) {
            programs.getOrNull(currentIdx + 1)
        } else {
            programs.firstOrNull { it.startEpochMs > nowMs }
        }
        return LiveChannelEpg(channelName = channelName, current = current, next = next)
    }

    private fun parseXmlTvTimestamp(raw: String): Long? {
        val trimmed = raw.trim()
        if (trimmed.length < 14) return null
        val patterns = listOf("yyyyMMddHHmmss Z", "yyyyMMddHHmmss")
        for (p in patterns) {
            val sdf = SimpleDateFormat(p, Locale.US)
            if (!p.contains("Z")) sdf.timeZone = TimeZone.getDefault()
            val parsed = runCatching { sdf.parse(trimmed)?.time }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun formatDate(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))
}
