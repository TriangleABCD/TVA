package com.tva.engine.agent

import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.CompanionQaAnswer
import com.tva.core.model.LlmConfig
import com.tva.core.model.SubtitleCue
import com.tva.engine.playback.TimelineSyncManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * F2 Spoiler-Free Pause & Ask Companion Workflow.
 * Dual anti-spoiler safeguard:
 * 1. Physical layer: uses TimelineSyncManager.extractSpoilerFreeWindow to strip ALL subtitles after [positionMs].
 * 2. Prompt layer: locks LLM strictly to current episode & timestamp, concise 3-4 line big-screen formatting.
 */
@Singleton
class SpoilerFreeCompanionWorkflow @Inject constructor(
    private val llmClient: OpenAiCompatibleClient,
    private val timelineSyncManager: TimelineSyncManager,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun ask(
        config: com.tva.core.model.LlmConfig,
        mediaTitle: String,
        episodeName: String,
        positionMs: Long,
        loadedSubtitles: List<SubtitleCue>,
        question: String,
    ): Result<CompanionQaAnswer> = runCatching {
        require(config.isConfigured) { "请先通过「手机助手」配置 AI 密钥即可使用防剧透伴看问答" }

        // Physical anti-spoiler cut: strictly NO cue after current playback timestamp!
        val safeSubtitles = timelineSyncManager.extractSpoilerFreeWindow(
            cues = loadedSubtitles,
            positionMs = positionMs,
            lookbackMs = 180_000L,
        )

        val subtitleContext = if (safeSubtitles.isNotEmpty()) {
            "当前进度之前 3 分钟内的台词参考：\n" +
                safeSubtitles.takeLast(18).joinToString("\n") { it.translatedText ?: it.text }
        } else {
            "（当前未挂载外挂字幕，请基于你对该作品截止到当前集数的了解回答，严禁剧透后续集数）"
        }

        val timeText = formatClock(positionMs)

        val systemPrompt = """
            你是 TVA 电视端的「防剧透伴看助手」。
            用户正在客厅大屏观看《$mediaTitle》${if (episodeName.isNotBlank()) "（$episodeName）" else ""}，当前进度：$timeText。
            铁律（必须严格遵守）：
            1. 绝对禁止剧透当前进度之后的任何剧情、反转、结局或人物命运！如果用户问到后续情节，请礼貌回答：“这部分涉及后续剧情，已为您开启防剧透保护”。
            2. 回答适合 3 米外电视阅读：通俗大白话、总字数不超过 120 字，分 2~3 个短句。
            3. 严格只输出如下 JSON 对象：
            {
              "answer": "简洁防剧透回答（不超过120字）",
              "followUpChips": ["延伸追问1（10字内）", "延伸追问2（10字内）"]
            }
        """.trimIndent()

        val userPrompt = """
            $subtitleContext

            用户提问：$question
        """.trimIndent()

        val turn = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, systemPrompt),
                AgentMessage(AgentRole.USER, userPrompt),
            ),
            temperature = 0.25,
        ).getOrThrow()

        val parsed = runCatching {
            val raw = turn.content
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            val jsonStr = if (start >= 0 && end > start) raw.substring(start, end + 1) else raw
            val obj = json.parseToJsonElement(jsonStr).jsonObject
            val answer = obj["answer"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val chips = (obj["followUpChips"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotBlank() } }
                ?.take(2)
                .orEmpty()
            CompanionQaAnswer(
                question = question,
                answer = answer.ifBlank { turn.content.trim().take(160) },
                followUpChips = chips,
                spoilerProtected = true,
            )
        }.getOrElse {
            CompanionQaAnswer(
                question = question,
                answer = turn.content.trim().take(160),
                followUpChips = listOf("还有哪些关键人物？", "前情还有什么伏笔？"),
                spoilerProtected = true,
            )
        }

        parsed
    }

    private fun formatClock(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return "%02d:%02d".format(min, sec)
    }
}
