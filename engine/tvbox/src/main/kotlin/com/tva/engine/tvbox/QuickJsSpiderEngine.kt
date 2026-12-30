package com.tva.engine.tvbox

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated QuickJS sandbox executor for TVA Standard JS Spiders.
 * Enforces execution timeout (8s) and optional host domain whitelist for safe AI self-healing.
 */
@Singleton
class QuickJsSpiderEngine @Inject constructor(
    private val okHttpClient: OkHttpClient,
) : QuickJsSpiderRunner {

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
                        val parsed = targetUrl.toHttpUrlOrNull()
                            ?: error("Invalid URL in QuickJS spider: $targetUrl")
                        if (!allowedDomain.isNullOrBlank() &&
                            !parsed.host.endsWith(allowedDomain, ignoreCase = true)
                        ) {
                            error("Domain '${parsed.host}' blocked by TVA QuickJS sandbox whitelist ($allowedDomain)")
                        }
                        val req = Request.Builder().url(parsed).get().build()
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
        val homeRes = evaluateJsFunction(
            scriptCode = scriptCode,
            invocationExpr = "JSON.stringify(homeContent())",
            allowedDomain = allowedDomain,
        )
        val homeOk = homeRes.getOrNull()?.length?.let { it > 20 } == true

        val searchRes = evaluateJsFunction(
            scriptCode = scriptCode,
            invocationExpr = "JSON.stringify(searchContent(${quoteJs(testKeyword)}))",
            allowedDomain = allowedDomain,
        )
        val searchOk = searchRes.getOrNull()?.length?.let { it > 10 } == true

        val playRes = evaluateJsFunction(
            scriptCode = scriptCode,
            invocationExpr = "typeof playerContent === 'function' ? 'ok' : ''",
            allowedDomain = allowedDomain,
        )
        val playOk = playRes.getOrNull() == "ok"

        val err = listOfNotNull(
            homeRes.exceptionOrNull()?.message,
            searchRes.exceptionOrNull()?.message,
            playRes.exceptionOrNull()?.message,
        ).joinToString("; ")

        return QuickJsSpiderAssertionReport(
            homePassed = homeOk,
            searchPassed = searchOk,
            playUrlPassed = playOk,
            errorDetail = err,
        )
    }

    private fun quoteJs(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
