package com.tva.engine.playback

import com.tva.core.network.ProbeHttpClient
import com.tva.core.network.executeCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

data class StreamProbeResult(
    val playable: Boolean,
    val httpCode: Int,
    val ttffMs: Long,
    val contentType: String = "",
    val isHls: Boolean = false,
    val resolvedSegmentUrl: String = "",
    val failureReason: String = "",
)

/**
 * Real stream reachability & HLS segment probe (L1).
 * Goes beyond a simple ping: validates media headers and probes the first segment of an m3u8 playlist.
 */
@Singleton
class PlaybackProbe @Inject constructor(
    @param:ProbeHttpClient private val httpClient: OkHttpClient,
) {
    suspend fun probeL1(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): StreamProbeResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        runCatching {
            val req = buildRequest(url, headers, rangeFirstBytes = true)
            val resp = withTimeoutOrNull(4_500L) {
                httpClient.executeCancellable(req)
            } ?: return@withContext StreamProbeResult(
                playable = false,
                httpCode = -1,
                ttffMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                failureReason = "连接超时",
            )
            resp.use { r ->
                val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                val code = r.code
                val contentType = r.header("Content-Type").orEmpty()
                if (code !in 200..299) {
                    return@withContext StreamProbeResult(
                        playable = false,
                        httpCode = code,
                        ttffMs = elapsed,
                        contentType = contentType,
                        failureReason = "HTTP $code",
                    )
                }

                val isHls = url.contains(".m3u8", ignoreCase = true) ||
                    contentType.contains("mpegurl", ignoreCase = true)

                if (!isHls) {
                    val isHtmlErrorPage = contentType.contains("text/html", ignoreCase = true)
                    return@withContext StreamProbeResult(
                        playable = !isHtmlErrorPage,
                        httpCode = code,
                        ttffMs = elapsed,
                        contentType = contentType,
                        isHls = false,
                        failureReason = if (isHtmlErrorPage) "Returned HTML instead of media stream" else "",
                    )
                }

                val playlistBody = r.body?.string().orEmpty()
                if (!playlistBody.contains("#EXTM3U")) {
                    return@withContext StreamProbeResult(
                        playable = false,
                        httpCode = code,
                        ttffMs = elapsed,
                        contentType = contentType,
                        isHls = true,
                        failureReason = "Invalid M3U8 playlist (missing #EXTM3U)",
                    )
                }

                val firstEntry = playlistBody.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    ?: return@withContext StreamProbeResult(
                        playable = false,
                        httpCode = code,
                        ttffMs = elapsed,
                        contentType = contentType,
                        isHls = true,
                        failureReason = "Empty M3U8 playlist",
                    )

                val resolvedSegment = resolveRelativeUrl(url, firstEntry)
                val segReq = buildRequest(resolvedSegment, headers, rangeFirstBytes = true)
                val segResp = withTimeoutOrNull(4_000L) {
                    httpClient.executeCancellable(segReq)
                } ?: return@withContext StreamProbeResult(
                    playable = false,
                    httpCode = -1,
                    ttffMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    isHls = true,
                    resolvedSegmentUrl = resolvedSegment,
                    failureReason = "视频分片超时",
                )
                segResp.use { sr ->
                    val totalElapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    val ok = sr.code in 200..299
                    StreamProbeResult(
                        playable = ok,
                        httpCode = sr.code,
                        ttffMs = totalElapsed,
                        contentType = sr.header("Content-Type").orEmpty(),
                        isHls = true,
                        resolvedSegmentUrl = resolvedSegment,
                        failureReason = if (ok) "" else "Segment HTTP ${sr.code}",
                    )
                }
            }
        }.getOrElse { ex ->
            StreamProbeResult(
                playable = false,
                httpCode = -1,
                ttffMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                failureReason = ex.message ?: ex.javaClass.simpleName,
            )
        }
    }

    private fun buildRequest(
        url: String,
        headers: Map<String, String>,
        rangeFirstBytes: Boolean,
    ): Request {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (rangeFirstBytes && !url.contains(".m3u8", ignoreCase = true)) {
            builder.header("Range", "bytes=0-1023")
        }
        return builder.build()
    }

    private fun resolveRelativeUrl(baseUrl: String, entry: String): String {
        if (entry.startsWith("http://", ignoreCase = true) || entry.startsWith("https://", ignoreCase = true)) {
            return entry
        }
        return runCatching { URI(baseUrl).resolve(entry).toString() }.getOrDefault(entry)
    }
}
