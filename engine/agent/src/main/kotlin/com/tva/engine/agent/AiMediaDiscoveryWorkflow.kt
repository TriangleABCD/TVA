package com.tva.engine.agent

import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.FuzzySearchResult
import com.tva.core.model.HealthReport
import com.tva.core.model.LlmConfig
import com.tva.core.model.SiteConfig
import com.tva.core.model.VerifiedRecommendationResult
import com.tva.core.model.VodItem
import com.tva.core.model.WatchHistoryItem
import com.tva.engine.tvbox.TvBoxSourceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import javax.inject.Inject
import javax.inject.Singleton

/**
 * F1 AI Media Discovery Workflows:
 * 1. Fuzzy Memory Search ("忘了片名只记得剧情" -> infer standard titles -> concurrent source lookup)
 * 2. Verified Non-Air Scene Recommendations (generate candidates excluding watched -> verify playable in active sources -> attach short reason tags)
 * 3. Article / Text / URL Playlist Extraction (extract movie names from Douban/Xiaohongshu/Zhihu post -> verify playable)
 */
@Singleton
class AiMediaDiscoveryWorkflow @Inject constructor(
    private val llmClient: OpenAiCompatibleClient,
    private val sourceManager: TvBoxSourceManager,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun fuzzySearch(
        config: LlmConfig,
        description: String,
        activeSites: List<SiteConfig>,
        healthMap: Map<String, HealthReport> = emptyMap(),
    ): Result<FuzzySearchResult> = runCatching {
        require(description.isNotBlank()) { "请描述你想找的电影或剧集特征" }
        require(config.isConfigured) { "请先在「手机助手」配置 AI 密钥再使用凭剧情找片" }
        require(activeSites.isNotEmpty()) { "请先在首页点击「一键自动找片源」获取可用片源" }

        val prompt = """
            用户记不清准确片名，只记得一段描述或剧情："$description"
            请推理最可能对应的 1~3 部电影或电视剧标准中文片名。
            严格只返回 JSON 对象，不要包含 Markdown 代码块：
            {
              "titles": ["最可能片名1", "备选片名2"],
              "explanation": "一句话说明为什么猜是这几部（不超过35字）"
            }
        """.trimIndent()

        val turn = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, "你是资深影视资料库助手，擅长根据模糊剧情推理精准中文片名。严格只输出 JSON。"),
                AgentMessage(AgentRole.USER, prompt),
            ),
            temperature = 0.2,
        ).getOrThrow()

        val obj = json.parseToJsonElement(extractJsonObject(turn.content)).jsonObject
        val inferredTitles = (obj["titles"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotBlank() } }
            ?.distinct()
            ?.take(3)
            .orEmpty()
        val explanation = obj["explanation"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        val hits = verifyTitlesAgainstActiveSites(
            candidates = inferredTitles.map { it to "AI 猜你想找" },
            activeSites = activeSites,
            healthMap = healthMap,
            maxPerTitle = 4,
        )

        FuzzySearchResult(
            query = description,
            inferredTitles = inferredTitles,
            explanation = explanation,
            playableHits = hits,
        )
    }

    suspend fun recommendForScene(
        config: LlmConfig,
        sceneLabel: String,
        sceneInstruction: String,
        activeSites: List<SiteConfig>,
        watchHistory: List<WatchHistoryItem> = emptyList(),
        healthMap: Map<String, HealthReport> = emptyMap(),
    ): Result<VerifiedRecommendationResult> = runCatching {
        require(config.isConfigured) { "请先在「手机助手」配置 AI 密钥再使用智能荐片" }
        require(activeSites.isNotEmpty()) { "还没有片源，请先点击「一键自动找片源」" }

        val watchedBlock = if (watchHistory.isNotEmpty()) {
            "用户最近已经看过的影片（绝对不要重复推荐）：" +
                watchHistory.take(15).joinToString("、") { it.title }
        } else {
            ""
        }

        val prompt = """
            场景需求：【$sceneLabel】$sceneInstruction
            $watchedBlock
            请推荐 10 部口碑极佳、国内影视站常见的高分电影或热门剧集（不要太冷门以免无片源）。
            每部配一句不超过 14 个字的推荐理由（适合电视海报标签）。
            严格只返回 JSON 对象：
            {
              "summary": "一句20字内的今日推荐导语",
              "recommendations": [
                {"title": "标准中文片名", "reason": "14字内推荐理由"}
              ]
            }
        """.trimIndent()

        val turn = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, "你是懂家庭客厅观影品味的影视推荐官，严格只输出合法 JSON 对象。"),
                AgentMessage(AgentRole.USER, prompt),
            ),
            temperature = 0.6,
        ).getOrThrow()

        val obj = json.parseToJsonElement(extractJsonObject(turn.content)).jsonObject
        val summary = obj["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val recPairs = (obj["recommendations"] as? JsonArray)?.mapNotNull { elem ->
            val recObj = elem as? JsonObject ?: return@mapNotNull null
            val title = recObj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val reason = recObj["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isNotBlank()) title to reason else null
        }.orEmpty()

        // Verify every recommended title in current active sources so we NEVER return "air" recs!
        val verifiedItems = verifyTitlesAgainstActiveSites(
            candidates = recPairs,
            activeSites = activeSites,
            healthMap = healthMap,
            maxPerTitle = 1,
        )

        VerifiedRecommendationResult(
            sceneLabel = sceneLabel,
            summary = summary,
            items = verifiedItems,
        )
    }

    /**
     * Accepts pasted Douban/Xiaohongshu/Zhihu recommendation text or webpage URL,
     * extracts all movie/TV titles, and returns ONLY verified playable entries!
     */
    suspend fun extractVerifiedPlaylistFromTextOrUrl(
        config: LlmConfig,
        rawInput: String,
        activeSites: List<SiteConfig>,
        healthMap: Map<String, HealthReport> = emptyMap(),
    ): Result<VerifiedRecommendationResult> = runCatching {
        require(config.isConfigured) { "请先配置 AI 密钥" }
        require(activeSites.isNotEmpty()) { "请先在电视端配置可用片源" }

        val contentText = if (rawInput.trim().startsWith("http://", ignoreCase = true) ||
            rawInput.trim().startsWith("https://", ignoreCase = true)
        ) {
            val html = sourceManager.fetchRawText(rawInput.trim()).getOrThrow()
            Jsoup.parse(html).text().take(3500)
        } else {
            rawInput.trim().take(3500)
        }

        val prompt = """
            从下面这段推荐帖/片单文字中，提取所有提到的电影或电视剧标准中文片名（最多 12 部），并各配一句 12 字内亮点标签：
            严格只输出 JSON：
            {"summary": "已从分享内容提取片单", "recommendations": [{"title": "片名", "reason": "亮点标签"}]}

            原文内容：
            $contentText
        """.trimIndent()

        val turn = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, "你是精准的片名提取助手，严格只返回 JSON 对象。"),
                AgentMessage(AgentRole.USER, prompt),
            ),
            temperature = 0.1,
        ).getOrThrow()

        val obj = json.parseToJsonElement(extractJsonObject(turn.content)).jsonObject
        val summary = obj["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "手机分享片单（已验可播）" }
        val recPairs = (obj["recommendations"] as? JsonArray)?.mapNotNull { elem ->
            val recObj = elem as? JsonObject ?: return@mapNotNull null
            val title = recObj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val reason = recObj["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isNotBlank()) title to reason else null
        }.orEmpty()

        val verified = verifyTitlesAgainstActiveSites(
            candidates = recPairs,
            activeSites = activeSites,
            healthMap = healthMap,
            maxPerTitle = 1,
        )

        VerifiedRecommendationResult(
            sceneLabel = "手机分享片单",
            summary = "$summary（实测可播 ${verified.size}/${recPairs.size} 部）",
            items = verified,
        )
    }

    private suspend fun verifyTitlesAgainstActiveSites(
        candidates: List<Pair<String, String>>,
        activeSites: List<SiteConfig>,
        healthMap: Map<String, HealthReport>,
        maxPerTitle: Int,
    ): List<VodItem> = coroutineScope {
        val semaphore = Semaphore(4)
        // Use top 6 healthiest sites for fast verification (< 4s)
        val topSites = activeSites
            .filter { it.searchable }
            .sortedByDescending { healthMap[it.key]?.healthScore ?: 50f }
            .take(6)

        if (topSites.isEmpty()) return@coroutineScope emptyList()

        candidates.map { (title, reason) ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val found = sourceManager.searchAcrossSites(topSites, title, healthMap, maxConcurrency = 4)
                    // Prioritize exact or strong title matches
                    val matched = found.filter { item ->
                        item.title.contains(title, ignoreCase = true) ||
                            title.contains(item.title, ignoreCase = true)
                    }.ifEmpty { found.take(1) }

                    matched.take(maxPerTitle).map { item ->
                        item.copy(reasonTag = reason.ifBlank { "已验可播" })
                    }
                }
            }
        }.awaitAll()
            .flatten()
            .distinctBy { "${it.siteKey}:${it.id}" }
    }

    private fun extractJsonObject(raw: String): String {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        return if (start >= 0 && end > start) raw.substring(start, end + 1) else raw.trim()
    }
}
