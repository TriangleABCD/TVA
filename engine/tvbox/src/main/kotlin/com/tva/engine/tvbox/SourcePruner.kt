package com.tva.engine.tvbox

import com.tva.core.model.StreamCandidate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TVA Pruner (剪枝引擎) — L1 deterministic rule-based filtering & ranking
 * to prune CAM/TS/gambling-watermark streams with zero LLM token cost.
 */
@Singleton
class SourcePruner @Inject constructor() {

    private val lowQualityPatterns = listOf(
        Regex("""\b(TC|TS|CAM|HDTC|HDTS|HDCAM)\b""", RegexOption.IGNORE_CASE),
        Regex("""(枪版|抢先版|尝鲜版|偷拍|清晰版TC)"""),
    )

    private val adNoisePatterns = listOf(
        Regex("""(澳门|葡京|赌博|博彩|棋牌|威尼斯人|太阳城)"""),
    )

    private val blockedHosts = setOf(
        "ad.doubleclick.net",
        "example-casino-ad.invalid",
    )

    fun evaluateAndSort(candidates: List<StreamCandidate>): List<StreamCandidate> {
        return candidates.map { evaluate(it) }
            .sortedWith(
                compareBy<StreamCandidate> { it.pruned }
                    .thenByDescending { it.healthScore }
                    .thenBy { if (it.ttffMs > 0) it.ttffMs else Long.MAX_VALUE },
            )
    }

    fun evaluate(candidate: StreamCandidate): StreamCandidate {
        val inspectText = "${candidate.siteName} ${candidate.label} ${candidate.resolutionTag}"

        if (adNoisePatterns.any { it.containsMatchIn(inspectText) }) {
            return candidate.copy(
                pruned = true,
                pruneReason = "疑似含广告/赌博水印源",
                healthScore = 0f,
            )
        }

        if (blockedHosts.any { candidate.url.contains(it, ignoreCase = true) }) {
            return candidate.copy(
                pruned = true,
                pruneReason = "命中黑名单广告域名",
                healthScore = 0f,
            )
        }

        if (lowQualityPatterns.any { it.containsMatchIn(inspectText) }) {
            return candidate.copy(
                pruned = true,
                pruneReason = "低画质枪版/抢先版",
                healthScore = (candidate.healthScore * 0.25f).coerceAtMost(20f),
            )
        }

        val resBonus = when {
            inspectText.contains("4K", ignoreCase = true) || inspectText.contains("2160") -> 25f
            inspectText.contains("1080", ignoreCase = true) || inspectText.contains("蓝光") -> 18f
            inspectText.contains("720", ignoreCase = true) -> 10f
            else -> 5f
        }

        val speedBonus = when {
            candidate.ttffMs in 1..600 -> 25f
            candidate.ttffMs in 601..1500 -> 18f
            candidate.ttffMs in 1501..3000 -> 10f
            candidate.ttffMs > 3000 -> 3f
            else -> 10f
        }

        val base = if (candidate.healthScore > 0f) candidate.healthScore else 50f
        val computed = (base * 0.5f + resBonus + speedBonus).coerceIn(0f, 100f)
        return candidate.copy(healthScore = computed, pruned = false, pruneReason = "")
    }
}
