package com.tva.engine.agent

import com.tva.core.model.AgentEvent
import com.tva.core.model.LlmConfig
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.jsoup.Jsoup
import javax.inject.Inject
import javax.inject.Singleton

/**
 * F0 Agent Workflow — Automatic TVBox Source Discovery & Real Playback Probing.
 * Uses bounded ReAct tool calls to inspect user-supplied index/subscription pages,
 * validate candidate configs with PlaybackProbe, and commit a new Sacred Timeline snapshot.
 */
@Singleton
class SourceDiscoveryWorkflow @Inject constructor(
    private val agentRuntime: TvaAgentRuntime,
    private val sourceManager: TvBoxSourceManager,
    private val timelineManager: SacredTimelineManager,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun discoverAndHeal(
        config: LlmConfig,
        userInstruction: String,
    ): Flow<AgentEvent> {
        val tools = listOf(
            buildFetchIndexTool(),
            buildProbeAndCommitTool(),
            buildTimelineStatusTool(),
        )

        val systemPrompt = """
            你是 TVA（时间变异管理局）的「神圣时间线寻源管家」。
            你的目标是帮助用户从其提供的索引页面、仓库链接或候选 URL 中发现可用的 TVBox JSON 或 CMS 影视源链接，并通过真实起播探针验证后提交为新的「神圣时间线」快照。
            工作规则：
            1. 如果用户提供了网页/索引页 URL，先用 fetch_index_url 提取其中的候选 .json 或 /provide/vod 链接。
            2. 选出最有希望的候选 URL，调用 probe_and_commit_config 执行真机级起播探测并自动剪枝提交。
            3. 如果第一个候选不可用，再尝试下一个候选（最多尝试 3 个）。
            4. 最终用简洁中文汇总结果：成功提交了哪个源、测通了几个健康站点、平均健康分多少。严禁编造未实测的链接。
        """.trimIndent()

        return agentRuntime.run(
            config = config,
            systemPrompt = systemPrompt,
            userPrompt = userInstruction,
            allowedTools = tools,
            maxStepsOverride = 6,
        )
    }

    private fun buildFetchIndexTool(): TvaTool = object : TvaTool {
        override val name = "fetch_index_url"
        override val displayLabel = "拉取候选源索引页"
        override val description = "Fetch a public webpage, README, or JSON index URL and extract candidate http(s) URLs."
        override val parametersSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("url") {
                    put("type", "string")
                    put("description", "HTTP or HTTPS URL of the index page or raw file")
                }
            }
        }

        override suspend fun execute(argumentsJson: String): Result<String> = runCatching {
            val url = json.parseToJsonElement(argumentsJson).jsonObject["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            require(url.startsWith("http")) { "Missing valid url argument" }
            val raw = sourceManager.fetchRawText(url).getOrThrow()
            val plain = if (raw.contains("<html", ignoreCase = true)) {
                Jsoup.parse(raw).text()
            } else {
                raw
            }
            val urlRegex = Regex("""https?://[^\s"'<>)\]]+""")
            val links = urlRegex.findAll(raw)
                .map { it.value.trimEnd(',', '.', ';') }
                .filter {
                    it.contains(".json", ignoreCase = true) ||
                        it.contains("provide/vod", ignoreCase = true) ||
                        it.contains("tvbox", ignoreCase = true) ||
                        it.contains("raw.githubusercontent", ignoreCase = true)
                }
                .distinct()
                .take(20)
                .toList()

            buildJsonObject {
                put("fetchedBytes", raw.length)
                put("candidateLinksCount", links.size)
                put("candidateLinks", links.joinToString("\n"))
                put("preview", plain.take(800))
            }.toString()
        }
    }

    private fun buildProbeAndCommitTool(): TvaTool = object : TvaTool {
        override val name = "probe_and_commit_config"
        override val displayLabel = "实测起播探针并提交时间线"
        override val description = "Fetch a candidate TVBox JSON or CMS VOD API URL, run real playback probes across sites, prune dead/ad sites, and commit as active Sacred Timeline if healthy."
        override val parametersSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("url") {
                    put("type", "string")
                    put("description", "Candidate TVBox JSON config URL or Apple CMS API URL")
                }
                putJsonObject("label") {
                    put("type", "string")
                    put("description", "Short Chinese label for this timeline snapshot")
                }
            }
        }

        override suspend fun execute(argumentsJson: String): Result<String> = runCatching {
            val args = json.parseToJsonElement(argumentsJson).jsonObject
            val url = args["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val label = args["label"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "AI 自动寻源" }
            val summary = timelineManager.importAndAudit(input = url, label = label, runProbe = true).getOrThrow()

            buildJsonObject {
                put("committedSnapshotId", summary.snapshotVersionId ?: -1L)
                put("totalSites", summary.totalSites)
                put("healthySites", summary.healthySites)
                put("prunedSites", summary.prunedSites)
                put("avgHealthScore", summary.avgHealthScore.toInt())
                put(
                    "topSites",
                    summary.reports.take(5).joinToString("; ") { "${it.siteName}(${it.healthScore.toInt()}分,${it.note})" },
                )
            }.toString()
        }
    }

    private fun buildTimelineStatusTool(): TvaTool = object : TvaTool {
        override val name = "get_active_timeline"
        override val displayLabel = "读取当前神圣时间线"
        override val description = "Read the currently active Sacred Timeline snapshot status."
        override val parametersSchema = buildJsonObject { put("type", "object") }

        override suspend fun execute(argumentsJson: String): Result<String> = runCatching {
            val cfg = timelineManager.getActiveConfig()
            buildJsonObject {
                put("hasActiveConfig", cfg != null)
                put("activeSiteCount", cfg?.sites?.size ?: 0)
            }.toString()
        }
    }
}
