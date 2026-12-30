package com.tva.engine.agent

import com.tva.core.database.dao.QuickJsSpiderDao
import com.tva.core.database.entity.QuickJsSpiderEntity
import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.LlmConfig
import com.tva.core.model.QuickJsSpiderRecord
import com.tva.core.model.SpiderSelfHealResult
import com.tva.engine.playback.PlaybackProbe
import com.tva.engine.tvbox.DomSanitizer
import com.tva.engine.tvbox.QuickJsSpiderEngine
import com.tva.engine.tvbox.QuickJsSpiderRunner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * F5: QuickJS Spider Self-Healing Workflow.
 * Pipeline:
 * 1. Enforce 24h per-site cooldown (unless manually forced by user)
 * 2. Fetch compact <4KB structural DOM skeleton via DomSanitizer
 * 3. Ask Smart LLM to patch the TVA QuickJS spider code (bounded max 3 attempts)
 * 4. Run 3 strict assertions inside QuickJS sandbox (domain-whitelisted, 32MB cap, 8s timeout)
 *    + optional real L1 PlaybackProbe on extracted stream URL
 * 5. Atomically persist new version with previousScriptCode backup for 1-click rollback,
 *    and produce a clean unified diff for TemPad audit UI.
 */
@Singleton
class QuickJsSpiderSelfHealWorkflow @Inject constructor(
    private val spiderDao: QuickJsSpiderDao,
    private val domSanitizer: DomSanitizer,
    private val spiderEngine: QuickJsSpiderEngine,
    private val playbackProbe: PlaybackProbe,
    private val llmClient: OpenAiCompatibleClient,
) {
    private val lastHealAttemptAt = ConcurrentHashMap<String, Long>()

    fun observeSpiders(): Flow<List<QuickJsSpiderRecord>> =
        spiderDao.observeAll().map { list -> list.map { it.toRecord() } }

    suspend fun getAllSpiders(): List<QuickJsSpiderRecord> =
        spiderDao.getAll().map { it.toRecord() }

    suspend fun getSpider(siteKey: String): QuickJsSpiderRecord? =
        spiderDao.get(siteKey)?.toRecord()

    suspend fun saveOrRegisterSpider(
        siteKey: String,
        scriptCode: String,
        note: String = "初始注册脚本",
    ): QuickJsSpiderRecord {
        val existing = spiderDao.get(siteKey)
        val nextVersion = (existing?.version ?: 0) + 1
        val entity = QuickJsSpiderEntity(
            siteKey = siteKey,
            version = nextVersion,
            scriptCode = scriptCode,
            previousScriptCode = existing?.scriptCode,
            updatedAtEpochMs = System.currentTimeMillis(),
            lastHealNote = note,
        )
        spiderDao.upsert(entity)
        return entity.toRecord()
    }

    /**
     * Rolls back a spider to its immediately preceding working script version.
     */
    suspend fun rollbackSpider(siteKey: String): Result<QuickJsSpiderRecord> = runCatching {
        val current = spiderDao.get(siteKey) ?: error("未找到站点爬虫：$siteKey")
        val prev = current.previousScriptCode?.takeIf { it.isNotBlank() }
            ?: error("该爬虫暂无可恢复的上一版本")
        val restored = QuickJsSpiderEntity(
            siteKey = siteKey,
            version = current.version + 1,
            scriptCode = prev,
            previousScriptCode = current.scriptCode,
            updatedAtEpochMs = System.currentTimeMillis(),
            lastHealNote = "已回滚至上一版本（原 v${current.version} 已保留）",
        )
        spiderDao.upsert(restored)
        restored.toRecord()
    }

    /**
     * Executes the bounded self-healing loop for a broken QuickJS spider.
     */
    suspend fun selfHeal(
        config: LlmConfig,
        siteKey: String,
        targetUrl: String,
        allowedDomain: String,
        brokenScript: String? = null,
        errorHint: String = "页面结构变更，首页与搜索解析返回空列表",
        testKeyword: String = "流浪地球",
        forceRun: Boolean = false,
        verifyPlayUrlWithProbe: Boolean = false,
        fallbackRawHtml: String? = null,
        runnerOverride: QuickJsSpiderRunner? = null,
        maxAttempts: Int = 3,
    ): SpiderSelfHealResult {
        if (!config.isConfigured) {
            return SpiderSelfHealResult(
                siteKey = siteKey,
                success = false,
                summary = "请先在「手机助手 → AI设置」填写 API 密钥后再启用爬虫自动修复",
            )
        }

        val now = System.currentTimeMillis()
        val lastRun = lastHealAttemptAt[siteKey]
        if (!forceRun && lastRun != null && now - lastRun < COOLDOWN_MS) {
            return SpiderSelfHealResult(
                siteKey = siteKey,
                success = false,
                summary = "该站点 24 小时内已尝试过自动修复，如需强制重试请手动触发",
            )
        }
        lastHealAttemptAt[siteKey] = now

        val stored = spiderDao.get(siteKey)
        val baseScript = brokenScript?.takeIf { it.isNotBlank() }
            ?: stored?.scriptCode
            ?: DEFAULT_TEMPLATE_SPIDER

        val domSkeleton = if (!fallbackRawHtml.isNullOrBlank()) {
            domSanitizer.sanitizeHtml(fallbackRawHtml)
        } else {
            domSanitizer.fetchSanitizedDom(targetUrl).getOrElse { ex ->
                return SpiderSelfHealResult(
                    siteKey = siteKey,
                    success = false,
                    summary = "拉取目标网页失败：${ex.message}",
                )
            }
        }

        val runner = runnerOverride ?: spiderEngine
        var lastFailure = errorHint
        var lastReportHome = false
        var lastReportSearch = false
        var lastReportPlay = false

        for (attempt in 1..maxAttempts.coerceIn(1, 3)) {
            val llmResp = llmClient.chatCompletion(
                config = config,
                messages = listOf(
                    AgentMessage(
                        role = AgentRole.SYSTEM,
                        content = """
                            你是 TVA QuickJS 影视爬虫修复专家。
                            请根据报错信息和最新精简网页 DOM，修复以下 JS 爬虫脚本。
                            硬性规范：
                            1. 必须实现四个顶层同步函数：homeContent()、searchContent(keyword)、detailContent(vodId)、playerContent(flag, id)。
                            2. 仅允许调用内置函数 tvaHttpGet(url)（仅访问白名单域名 $allowedDomain），禁止任何文件系统或外部域名请求。
                            3. 返回数据结构：
                               - homeContent() => { class: [{type_id, type_name}], list: [{vod_id, vod_name, vod_pic, vod_remarks}] }
                               - searchContent(kw) => { list: [{vod_id, vod_name, vod_pic}] }
                               - detailContent(id) => { list: [{vod_id, vod_name, vod_play_from, vod_play_url}] }
                               - playerContent(flag, id) => { url: "https://..." }
                            4. 仅输出可直接执行的纯 JavaScript 代码，不要包含解释说明文字。
                        """.trimIndent(),
                    ),
                    AgentMessage(
                        role = AgentRole.USER,
                        content = buildString {
                            appendLine("站点标识：$siteKey（允许域名：$allowedDomain，目标页：$targetUrl）")
                            appendLine("第 $attempt 次修复，当前故障/上次断言反馈：$lastFailure")
                            appendLine("\n--- 现有旧版脚本 ---")
                            appendLine(baseScript.take(4_000))
                            appendLine("\n--- 目标网页精简 DOM 骨架 (<4KB) ---")
                            appendLine(domSkeleton)
                        },
                    ),
                ),
                useSmartModel = true,
                temperature = 0.15,
            )

            val rawCode = llmResp.getOrNull()?.content.orEmpty()
            val candidateCode = extractJavaScriptCode(rawCode)
            if (candidateCode.isBlank()) {
                lastFailure = llmResp.exceptionOrNull()?.message ?: "模型未返回有效 JavaScript 代码"
                continue
            }

            val assertion = runner.runSelfHealAssertions(
                siteKey = siteKey,
                allowedDomain = allowedDomain,
                scriptCode = candidateCode,
                testKeyword = testKeyword,
            )
            lastReportHome = assertion.homePassed
            lastReportSearch = assertion.searchPassed
            lastReportPlay = assertion.playUrlPassed

            if (!assertion.allPassed) {
                lastFailure = "沙箱断言未全部通过：${assertion.errorDetail}"
                continue
            }

            if (verifyPlayUrlWithProbe && assertion.samplePlayUrl.isNotBlank()) {
                val probe = playbackProbe.probeL1(assertion.samplePlayUrl)
                if (!probe.playable) {
                    lastReportPlay = false
                    lastFailure = "提取出的播放链接无法起播：${probe.failureReason} (${assertion.samplePlayUrl})"
                    continue
                }
            }

            // All assertions passed — atomic save with previous version backup!
            val newVersion = (stored?.version ?: 0) + 1
            val diff = computeLineDiff(baseScript, candidateCode)
            val healNote = "第 $attempt 次修复通过 3 项沙箱断言（首页/搜索/播放解析全绿）"
            spiderDao.upsert(
                QuickJsSpiderEntity(
                    siteKey = siteKey,
                    version = newVersion,
                    scriptCode = candidateCode,
                    previousScriptCode = baseScript,
                    updatedAtEpochMs = System.currentTimeMillis(),
                    lastHealNote = healNote,
                ),
            )
            return SpiderSelfHealResult(
                siteKey = siteKey,
                success = true,
                newVersion = newVersion,
                summary = "✅ 爬虫 $siteKey 自愈成功（已升级至 v$newVersion，旧版已保留可一键回滚）",
                diffText = diff,
                homePassed = true,
                searchPassed = true,
                playPassed = true,
            )
        }

        return SpiderSelfHealResult(
            siteKey = siteKey,
            success = false,
            newVersion = stored?.version ?: 0,
            summary = "⚠ 尝试 $maxAttempts 次后未通过沙箱全部断言，已丢弃补丁保留原脚本：$lastFailure",
            homePassed = lastReportHome,
            searchPassed = lastReportSearch,
            playPassed = lastReportPlay,
        )
    }

    fun extractJavaScriptCode(raw: String): String {
        val trimmed = raw.trim()
        val fenceRegex = Regex("```(?:javascript|js)?\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val fenced = fenceRegex.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
        return (fenced ?: trimmed).trim()
    }

    /**
     * Produces a lightweight readable unified diff (+/- lines) for TemPad audit display.
     */
    fun computeLineDiff(oldCode: String, newCode: String): String {
        val oldLines = oldCode.lines()
        val newLines = newCode.lines()
        val oldSet = oldLines.toSet()
        val newSet = newLines.toSet()
        val out = StringBuilder()
        oldLines.forEach { line ->
            if (line !in newSet && line.isNotBlank()) {
                out.append("- ").append(line).append('\n')
            }
        }
        newLines.forEach { line ->
            if (line !in oldSet && line.isNotBlank()) {
                out.append("+ ").append(line).append('\n')
            }
        }
        return out.toString().trim().ifBlank { "（脚本内容无行级差异）" }
    }

    private fun QuickJsSpiderEntity.toRecord() = QuickJsSpiderRecord(
        siteKey = siteKey,
        siteName = siteKey,
        version = version,
        scriptCode = scriptCode,
        previousScriptCode = previousScriptCode,
        updatedAtEpochMs = updatedAtEpochMs,
        lastHealNote = lastHealNote,
    )

    companion object {
        private const val COOLDOWN_MS = 24L * 60L * 60L * 1000L

        val DEFAULT_TEMPLATE_SPIDER = """
            // TVA Standard QuickJS Spider Template
            function homeContent() {
              return { class: [], list: [] };
            }
            function searchContent(keyword) {
              return { list: [] };
            }
            function detailContent(vodId) {
              return { list: [] };
            }
            function playerContent(flag, id) {
              return { url: id };
            }
        """.trimIndent()
    }
}
