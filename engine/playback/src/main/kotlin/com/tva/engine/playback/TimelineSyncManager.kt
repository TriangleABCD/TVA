package com.tva.engine.playback

import com.tva.core.model.SubtitleCue
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Handles Timeline Sync (时间线同步) for seamless source switching and
 * physical spoiler-free subtitle window slicing for Pause & Ask.
 */
@Singleton
class TimelineSyncManager @Inject constructor() {

    /**
     * Strictly cuts subtitle cues so NO dialogue after [positionMs] can ever reach the LLM.
     */
    fun extractSpoilerFreeWindow(
        cues: List<SubtitleCue>,
        positionMs: Long,
        lookbackMs: Long = 180_000L,
    ): List<SubtitleCue> {
        val startBound = (positionMs - lookbackMs).coerceAtLeast(0L)
        return cues.filter { it.endMs <= positionMs && it.endMs >= startBound }
    }

    /**
     * Computes timestamp offset (deltaMs = targetTime - sourceTime) when switching from an old
     * stream to a backup stream whose intro/ad offset differs.
     */
    fun estimateSubtitleOffsetMs(
        sourceCues: List<SubtitleCue>,
        targetCues: List<SubtitleCue>,
        currentPositionMs: Long,
        maxDriftMs: Long = 180_000L,
    ): Long? {
        val anchor = sourceCues
            .filter { it.startMs <= currentPositionMs }
            .maxByOrNull { it.startMs }
            ?: return null

        val anchorNorm = normalize(anchor.text)
        if (anchorNorm.length < 4) return null

        val bestMatch = targetCues
            .filter { abs(it.startMs - anchor.startMs) <= maxDriftMs }
            .map { cue -> cue to diceSimilarity(anchorNorm, normalize(cue.text)) }
            .filter { (_, sim) -> sim >= 0.65 }
            .maxByOrNull { (_, sim) -> sim }
            ?.first
            ?: return null

        return bestMatch.startMs - anchor.startMs
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("""[^\p{L}\p{Nd}]"""), "")

    private fun diceSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val bigramsA = (0 until a.length - 1).map { a.substring(it, it + 2) }.toSet()
        val bigramsB = (0 until b.length - 1).map { b.substring(it, it + 2) }.toSet()
        val intersection = bigramsA.intersect(bigramsB).size
        return (2.0 * intersection) / (bigramsA.size + bigramsB.size)
    }
}
