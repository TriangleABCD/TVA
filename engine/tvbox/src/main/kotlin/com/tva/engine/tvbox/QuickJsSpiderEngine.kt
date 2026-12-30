package com.tva.engine.tvbox

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated QuickJS sandbox executor for TVA Standard JS Spiders.
 * Security guardrails:
 * - 32 MB memory cap & 8s execution timeout
 * - No filesystem or arbitrary OS access
 * - Strict host domain whitelist on `tvaHttpGet(url)`
 * - Full 3-assertion self-healing test harness (homeContent -> searchContent -> detailContent + playerContent)
 */
@Singleton
class QuickJsSpiderEngine @Inject constructor(
    private val okHttpClient: OkHttpClient,
) : QuickJsSpiderRunner {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun evaluateJsFunction(
        scriptCode: String,
        invocationExpr: String,
        allowedDomain: String? = null,
        timeoutMs: Long = 8_000L,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withTimeout(timeoutMs) {
                QuickJs.create(jobDispatcher = Dispatchers.IO).use { qjs ->
                    qjs.memoryLimit = 32L * 1024 * 1024
                    qjs.function("tvaHttpGet") { args: Array<Any?> ->
                        val targetUrl = args.firstOrNull()?.toString().orEmpty()
                        val validatedUrl = validateAllowedUrl(targetUrl, allowedDomain)
                        val req = Request.Builder()
                            .url(validatedUrl)
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13; TV) AppleWebKit/537.36")
                            .get()
                            .build()
                        okHttpClient.newCall(req).execute().use { resp ->
                            resp.body?.string().orEmpty()
                        }
                    }

                    qjs.evaluate<Any?>(scriptCode)
                    val result = qjs.evaluate<Any?>(invocationExpr)
                    result?.toString().orEmpty()
                }
            }
        }
    }

    override suspend fun runSelfHealAssertions(
        siteKey: String,
        allowedDomain: String,
        scriptCode: String,
        testKeyword: String,
    ): QuickJsSpiderAssertionReport {
        val errors = mutableListOf<String>()

        // Assertion 1: homeContent() returns valid JSON with items
        val homeRes = evaluateJsFunction(
            scriptCode = scriptCode,
            invocationExpr = "JSON.stringify(homeContent())",
            allowedDomain = allowedDomain,
        )
        val homeCheck = homeRes.getOrNull()?.let { validateHomePayload(it) }
        val homePassed = homeCheck?.passed == true
        if (!homePassed) {
            errors += homeRes.exceptionOrNull()?.message
                ?: homeCheck?.reason
                ?: "断言1失败：homeContent() 未返回有效影片列表"
        }

        // Assertion 2: searchContent(testKeyword) returns valid JSON with >= 1 item
        val searchRes = evaluateJsFunction(
            scriptCode = scriptCode,
            invocationExpr = "JSON.stringify(searchContent(${quoteJs(testKeyword)}))",
            allowedDomain = allowedDomain,
        )
        val searchCheck = searchRes.getOrNull()?.let { validateSearchPayload(it) }
        val searchPassed = searchCheck?.passed == true
        if (!searchPassed) {
            errors += searchRes.exceptionOrNull()?.message
                ?: searchCheck?.reason
                ?: "断言2失败：searchContent() 未返回有效搜索结果"
        }

        // Assertion 3: detailContent(sampleVodId) + playerContent(flag, url) yields valid http(s) stream URL
        val sampleVodId = searchCheck?.firstVodId?.ifBlank { homeCheck?.firstVodId.orEmpty() }
            ?: homeCheck?.firstVodId.orEmpty()
        var samplePlayUrl = ""
        var playUrlPassed = false

        if (sampleVodId.isNotBlank()) {
            val detailRes = evaluateJsFunction(
                scriptCode = scriptCode,
                invocationExpr = "typeof detailContent === 'function' ? JSON.stringify(detailContent(${quoteJs(sampleVodId)})) : ''",
                allowedDomain = allowedDomain,
            )
            val detailPlayPair = detailRes.getOrNull()?.let { extractFirstEpisodeFromDetail(it) }
            val (flag, rawIdOrUrl) = detailPlayPair ?: ("default" to sampleVodId)

            val playerRes = evaluateJsFunction(
                scriptCode = scriptCode,
                invocationExpr = "typeof playerContent === 'function' ? JSON.stringify(playerContent(${quoteJs(flag)}, ${quoteJs(rawIdOrUrl)})) : ''",
                allowedDomain = allowedDomain,
            )
            val resolvedUrl = playerRes.getOrNull()?.let { extractPlayUrlFromPlayer(it) }.orEmpty()
                .ifBlank { if (isHttpUrl(rawIdOrUrl)) rawIdOrUrl else "" }

            if (isHttpUrl(resolvedUrl)) {
                samplePlayUrl = resolvedUrl
                playUrlPassed = true
            } else {
                errors += detailRes.exceptionOrNull()?.message
                    ?: playerRes.exceptionOrNull()?.message
                    ?: "断言3失败：detailContent/playerContent 未提取出有效 http(s) 播放链接"
            }
        } else {
            errors += "断言3跳过：前两项断言未获取到样本影片 ID"
        }

        return QuickJsSpiderAssertionReport(
            homePassed = homePassed,
            searchPassed = searchPassed,
            playUrlPassed = playUrlPassed,
            samplePlayUrl = samplePlayUrl,
            errorDetail = errors.distinct().joinToString("；"),
        )
    }

    data class PayloadCheck(
        val passed: Boolean,
        val firstVodId: String = "",
        val reason: String = "",
    )

    fun validateAllowedUrl(targetUrl: String, allowedDomain: String?): String {
        val parsed = targetUrl.trim().toHttpUrlOrNull()
            ?: error("QuickJS 沙箱拒绝无效 URL: $targetUrl")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            error("QuickJS 沙箱仅允许 http/https 请求")
        }
        val whitelist = allowedDomain?.trim()?.lowercase().orEmpty()
        if (whitelist.isNotBlank()) {
            val host = parsed.host.lowercase()
            val allowed = host == whitelist || host.endsWith(".$whitelist")
            if (!allowed) {
                error("域名 '$host' 不在沙箱白名单 '$whitelist' 内，已拦截")
            }
        }
        return parsed.toString()
    }

    fun validateHomePayload(rawJson: String, minItems: Int = 3): PayloadCheck = runCatching {
        val root = json.parseToJsonElement(rawJson.trim()).jsonObject
        val list = root["list"] as? JsonArray ?: return PayloadCheck(false, reason = "homeContent 缺少 list 数组")
        val validItems = list.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj["vod_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = obj["vod_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (id.isNotBlank() && name.isNotBlank()) id else null
        }
        if (validItems.size >= minItems) {
            PayloadCheck(passed = true, firstVodId = validItems.first())
        } else {
            PayloadCheck(false, validItems.firstOrNull().orEmpty(), "homeContent 有效影片数不足 (${validItems.size} < $minItems)")
        }
    }.getOrElse { ex ->
        PayloadCheck(false, reason = "homeContent JSON 解析失败：${ex.message}")
    }

    fun validateSearchPayload(rawJson: String): PayloadCheck = runCatching {
        val root = json.parseToJsonElement(rawJson.trim()).jsonObject
        val list = root["list"] as? JsonArray ?: return PayloadCheck(false, reason = "searchContent 缺少 list 数组")
        val validIds = list.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val id = obj["vod_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = obj["vod_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (id.isNotBlank() && name.isNotBlank()) id else null
        }
        if (validIds.isNotEmpty()) {
            PayloadCheck(passed = true, firstVodId = validIds.first())
        } else {
            PayloadCheck(false, reason = "searchContent 未返回有效影片条目")
        }
    }.getOrElse { ex ->
        PayloadCheck(false, reason = "searchContent JSON 解析失败：${ex.message}")
    }

    fun extractFirstEpisodeFromDetail(rawJson: String): Pair<String, String>? = runCatching {
        if (rawJson.isBlank()) return null
        val root = json.parseToJsonElement(rawJson.trim()).jsonObject
        val list = root["list"] as? JsonArray ?: return null
        val first = list.firstOrNull() as? JsonObject ?: return null
        val flag = first["vod_play_from"]?.jsonPrimitive?.contentOrNull
            ?.split("$$$")?.firstOrNull()?.trim().orEmpty().ifBlank { "default" }
        val playUrlBlock = first["vod_play_url"]?.jsonPrimitive?.contentOrNull
            ?.split("$$$")?.firstOrNull().orEmpty()
        val firstEpisode = playUrlBlock.split("#").firstOrNull().orEmpty()
        val episodeUrl = if (firstEpisode.contains('$')) {
            firstEpisode.substringAfter('$').trim()
        } else {
            firstEpisode.trim()
        }
        if (episodeUrl.isBlank()) null else flag to episodeUrl
    }.getOrNull()

    fun extractPlayUrlFromPlayer(rawJson: String): String = runCatching {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.removeSurrounding("\"")
        }
        val obj = json.parseToJsonElement(trimmed).jsonObject
        obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    }.getOrDefault("")

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun quoteJs(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}
