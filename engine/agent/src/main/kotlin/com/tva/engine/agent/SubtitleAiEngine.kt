package com.tva.engine.agent

import com.tva.core.database.dao.SubtitleCacheDao
import com.tva.core.database.entity.SubtitleCacheEntity
import com.tva.core.model.AdSkipInterval
import com.tva.core.model.AgentMessage
import com.tva.core.model.AgentRole
import com.tva.core.model.LlmConfig
import com.tva.core.model.SubtitleCue
import com.tva.core.network.executeCancellable
import com.tva.engine.playback.SrtParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * F4 Engine:
 * 1. Context-aware bilingual subtitle polishing/translation with Room caching & playback-priority batching.
 * 2. Mid-roll commercial/sponsored-segment detection from subtitle streams (L1 regex filter + L2 LLM verification).
 */
@Singleton
class SubtitleAiEngine @Inject constructor(
    private val llmClient: OpenAiCompatibleClient,
    private val subtitleCacheDao: SubtitleCacheDao,
    private val okHttpClient: OkHttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val adTriggerKeywords = listOf(
        "扫码", "优惠券", "下单立减", "官方旗舰店", "限时特惠", "小剧场",
        "特约播出", "独家冠名", "本剧由", "领券", "点击下方", "上天猫",
        "上京东", "买一送一", "感冒灵", "999", "酸奶", "益生菌", "唯品会",
    )

    suspend fun fetchSubtitleFromUrl(url: String): Result<List<SubtitleCue>> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = withTimeoutOrNull(10_000L) {
                val req = Request.Builder().url(url.trim()).get().build()
                okHttpClient.executeCancellable(req).use { resp ->
                    if (!resp.isSuccessful) error("字幕下载失败 HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
            } ?: error("字幕下载超时")

            val cues = SrtParser.parse(raw)
            require(cues.isNotEmpty()) { "未解析到有效字幕内容（请确认是 SRT/VTT 格式）" }
            cues
        }
    }

    /**
     * Translates/polishes subtitle cues into natural Chinese bilingual subtitles:
     * - Checks Room cache first (0 Token instant hit).
     * - Prioritizes the batch right at [priorityPositionMs] so viewers see results within seconds.
     * - Passes 5 previous lines as context to keep character names & tone consistent.
     */
    suspend fun translateToBilingual(
        config: LlmConfig,
        mediaKey: String,
        mediaTitle: String,
        sourceCues: List<SubtitleCue>,
        priorityPositionMs: Long = 0L,
        batchSize: Int = 35,
        onProgress: (doneCount: Int, totalCount: Int, updatedCues: List<SubtitleCue>) -> Unit = { _, _, _ -> },
    ): Result<List<SubtitleCue>> = runCatching {
        require(sourceCues.isNotEmpty()) { "字幕为空，无法精翻" }
        val cacheKey = buildCacheKey(mediaKey, sourceCues)

        // 1. Check Room persistent cache first
        subtitleCacheDao.get(cacheKey)?.let { cached ->
            val cachedCues = parseBilingualCachedSrt(cached.translatedSrt, sourceCues)
            if (cachedCues.isNotEmpty()) {
                onProgress(cachedCues.size, cachedCues.size, cachedCues)
                return@runCatching cachedCues
            }
        }

        require(config.isConfigured) { "请先在「手机助手」配置 AI 密钥再开启双语精翻" }

        val mutableResult = sourceCues.toMutableList()
        val batches = sourceCues.indices.chunked(batchSize)

        // Put the batch nearest to current playback position first for instant perceived speed!
        val priorityBatchIdx = batches.indexOfFirst { range ->
            sourceCues[range.last()].endMs >= priorityPositionMs
        }.coerceAtLeast(0)

        val orderedBatchIndices = buildList {
            for (i in priorityBatchIdx until batches.size) add(i)
            for (i in 0 until priorityBatchIdx) add(i)
        }

        var completedCount = 0
        for (batchIdx in orderedBatchIndices) {
            val indexRange = batches[batchIdx]
            val contextStart = (indexRange.first() - 5).coerceAtLeast(0)
            val contextCues = if (contextStart < indexRange.first()) {
                mutableResult.subList(contextStart, indexRange.first())
            } else {
                emptyList()
            }

            val batchCues = indexRange.map { sourceCues[it] }
            val translatedMap = translateBatch(
                config = config,
                mediaTitle = mediaTitle,
                contextCues = contextCues,
                batchCues = batchCues,
            ).getOrDefault(emptyMap())

            for (pos in indexRange) {
                val orig = mutableResult[pos]
                val zh = translatedMap[orig.index]
                if (!zh.isNullOrBlank()) {
                    mutableResult[pos] = orig.copy(translatedText = zh)
                }
            }
            completedCount += indexRange.size
            onProgress(completedCount, sourceCues.size, mutableResult.toList())
        }

        // Persist into Room so rewatching this episode costs 0 tokens forever
        val bilingualSrt = SrtParser.toSrt(mutableResult, bilingual = true)
        subtitleCacheDao.put(
            SubtitleCacheEntity(
                cacheKey = cacheKey,
                mediaKey = mediaKey,
                targetLang = "zh-bilingual",
                translatedSrt = bilingualSrt,
                createdAtEpochMs = System.currentTimeMillis(),
            ),
        )

        mutableResult.toList()
    }

    /**
     * Detects sponsored mid-roll ad segments inside a subtitle track:
     * L1 keyword scan (0 token) -> L2 Fast LLM verification of exact [startMs, endMs].
     */
    suspend fun detectMidRollAds(
        config: LlmConfig,
        cues: List<SubtitleCue>,
    ): List<AdSkipInterval> {
        if (cues.size < 5) return emptyList()

        // L1 fast deterministic pre-filter
        val candidateHitIndices = cues.indices.filter { idx ->
            val text = cues[idx].text
            adTriggerKeywords.any { kw -> text.contains(kw, ignoreCase = true) }
        }
        if (candidateHitIndices.isEmpty()) return emptyList()

        // Cluster nearby hits within 60 seconds into candidate windows
        val windows = mutableListOf<IntRange>()
        var winStart = candidateHitIndices.first()
        var winEnd = winStart
        for (i in 1 until candidateHitIndices.size) {
            val next = candidateHitIndices[i]
            if (cues[next].startMs - cues[winEnd].endMs <= 60_000L) {
                winEnd = next
            } else {
                windows += (winStart - 3).coerceAtLeast(0)..(winEnd + 3).coerceAtMost(cues.lastIndex)
                winStart = next
                winEnd = next
            }
        }
        windows += (winStart - 3).coerceAtLeast(0)..(winEnd + 3).coerceAtMost(cues.lastIndex)

        // If LLM not configured, return conservative heuristic intervals for obvious multi-cue ad clusters
        if (!config.isConfigured) {
            return windows.mapNotNull { range ->
                val startMs = cues[range.first].startMs
                val endMs = cues[range.last].endMs
                val dur = endMs - startMs
                if (dur in 12_000L..120_000L) {
                    AdSkipInterval(startMs = startMs, endMs = endMs, reason = "疑似中插口播广告")
                } else {
                    null
                }
            }
        }

        // L2 Fast LLM verification on candidate windows only (minimal tokens)
        val snippet = buildString {
            windows.take(4).forEachIndexed { wIdx, range ->
                appendLine("=== 候选片段 ${wIdx + 1} ===")
                for (i in range) {
                    val c = cues[i]
                    appendLine("[${c.startMs}-${c.endMs}] ${c.text.replace('\n', ' ')}")
                }
            }
        }

        val prompt = """
            下面是电视剧中疑似“中插创意广告/口播赞助广告”的字幕片段（带毫秒时间戳）。
            请判断哪些区间**确凿无疑是商业中插广告**（注意：不要把正常剧情对话误判为广告）。
            严格只输出 JSON 数组，每个元素格式：{"startMs": 120000, "endMs": 165000, "reason": "某某品牌中插广告"}；如果没有广告返回 []。
            
            $snippet
        """.trimIndent()

        val turn = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, "你是精准的影视字幕中插广告识别器，严格只输出合法 JSON 数组。"),
                AgentMessage(AgentRole.USER, prompt),
            ),
            temperature = 0.0,
        ).getOrNull() ?: return emptyList()

        return parseAdIntervalsJson(turn.content)
    }

    private suspend fun translateBatch(
        config: LlmConfig,
        mediaTitle: String,
        contextCues: List<SubtitleCue>,
        batchCues: List<SubtitleCue>,
    ): Result<Map<Int, String>> = runCatching {
        val contextBlock = if (contextCues.isNotEmpty()) {
            "前文语境参考（无需重复翻译）：\n" + contextCues.joinToString("\n") {
                "${it.index}: ${it.translatedText ?: it.text}"
            } + "\n\n"
        } else {
            ""
        }

        val inputBlock = batchCues.joinToString("\n") { cue ->
            "${cue.index}: ${cue.text.replace('\n', ' ')}"
        }

        val prompt = """
            你正在为影视作品《$mediaTitle》精翻中文字幕。
            要求：信达雅、口语自然、人名和专有名词前后统一、每条尽量精炼适合电视大屏阅读。
            严格只返回一个 JSON 对象，key 为字幕编号字符串，value 为对应的中文翻译，例如：{"1":"你好","2":"我们出发吧"}。
            不要输出任何 Markdown 标记或解释文字。

            ${contextBlock}待翻译字幕：
            $inputBlock
        """.trimIndent()

        val turn = llmClient.chatCompletion(
            config = config,
            messages = listOf(
                AgentMessage(AgentRole.SYSTEM, "你是专业影视双语字幕翻译专家，严格只输出 JSON 对象。"),
                AgentMessage(AgentRole.USER, prompt),
            ),
            temperature = 0.2,
        ).getOrThrow()

        val jsonText = extractJsonBlock(turn.content, '{', '}')
        val obj = json.parseToJsonElement(jsonText).jsonObject
        obj.entries.mapNotNull { (k, v) ->
            val id = k.toIntOrNull() ?: return@mapNotNull null
            val zh = v.jsonPrimitive.contentOrNull?.trim().orEmpty()
            if (zh.isNotBlank()) id to zh else null
        }.toMap()
    }

    private fun parseAdIntervalsJson(raw: String): List<AdSkipInterval> = runCatching {
        val jsonText = extractJsonBlock(raw, '[', ']')
        val arr = json.parseToJsonElement(jsonText).jsonArray
        arr.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val start = obj["startMs"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val end = obj["endMs"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val reason = obj["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "中插广告" }
            if (end > start && (end - start) in 5_000L..180_000L) {
                AdSkipInterval(startMs = start, endMs = end, reason = reason)
            } else {
                null
            }
        }
    }.getOrDefault(emptyList())

    private fun parseBilingualCachedSrt(cachedSrt: String, originalCues: List<SubtitleCue>): List<SubtitleCue> {
        val parsed = SrtParser.parse(cachedSrt)
        if (parsed.size != originalCues.size) return emptyList()
        return originalCues.mapIndexed { idx, orig ->
            val lines = parsed[idx].text.lines()
            val zh = lines.firstOrNull()?.trim().orEmpty()
            orig.copy(translatedText = zh.ifBlank { orig.text })
        }
    }

    private fun buildCacheKey(mediaKey: String, cues: List<SubtitleCue>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(mediaKey.toByteArray())
        cues.take(20).forEach { digest.update(it.text.toByteArray()) }
        digest.update(cues.size.toString().toByteArray())
        return digest.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun extractJsonBlock(raw: String, openChar: Char, closeChar: Char): String {
        val start = raw.indexOf(openChar)
        val end = raw.lastIndexOf(closeChar)
        return if (start >= 0 && end > start) raw.substring(start, end + 1) else raw.trim()
    }
}
