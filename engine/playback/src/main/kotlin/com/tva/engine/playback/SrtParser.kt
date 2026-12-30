package com.tva.engine.playback

import com.tva.core.model.SubtitleCue

/**
 * Clean SRT & WebVTT subtitle parser and bilingual SRT serializer.
 */
object SrtParser {

    private val timeLineRegex = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[,.](\d{3})""",
    )
    private val htmlTagRegex = Regex("""<[^>]+>""")

    fun parse(raw: String): List<SubtitleCue> {
        val cleaned = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val blocks = cleaned.split(Regex("""\n\s*\n"""))
        val cues = mutableListOf<SubtitleCue>()
        var seq = 1

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (lines.first().startsWith("WEBVTT", ignoreCase = true) || lines.first().startsWith("NOTE")) continue

            val timeLineIdx = lines.indexOfFirst { timeLineRegex.containsMatchIn(it) }
            if (timeLineIdx < 0) continue

            val match = timeLineRegex.find(lines[timeLineIdx]) ?: continue
            val startMs = parseTimestampMs(
                hoursStr = match.groupValues[1].trimEnd(':'),
                minStr = match.groupValues[2],
                secStr = match.groupValues[3],
                msStr = match.groupValues[4],
            )
            val endMs = parseTimestampMs(
                hoursStr = match.groupValues[5].trimEnd(':'),
                minStr = match.groupValues[6],
                secStr = match.groupValues[7],
                msStr = match.groupValues[8],
            )
            if (endMs <= startMs) continue

            val textLines = lines.drop(timeLineIdx + 1)
                .map { htmlTagRegex.replace(it, "").trim() }
                .filter { it.isNotEmpty() }
            if (textLines.isEmpty()) continue

            // Support pre-saved bilingual SRT where line 1 is Chinese and line 2 is original
            val text = textLines.joinToString("\n")
            cues += SubtitleCue(
                index = seq++,
                startMs = startMs,
                endMs = endMs,
                text = text,
            )
        }
        return cues
    }

    fun toSrt(cues: List<SubtitleCue>, bilingual: Boolean = true): String {
        val sb = StringBuilder()
        cues.forEachIndexed { idx, cue ->
            sb.append(idx + 1).append('\n')
            sb.append(formatTimestamp(cue.startMs))
                .append(" --> ")
                .append(formatTimestamp(cue.endMs))
                .append('\n')
            val translated = cue.translatedText?.trim().orEmpty()
            if (bilingual && translated.isNotBlank() && translated != cue.text.trim()) {
                sb.append(translated).append('\n')
                sb.append(cue.text.trim()).append('\n')
            } else if (translated.isNotBlank()) {
                sb.append(translated).append('\n')
            } else {
                sb.append(cue.text.trim()).append('\n')
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    fun findActiveCue(cues: List<SubtitleCue>, positionMs: Long): SubtitleCue? {
        if (cues.isEmpty()) return null
        // Binary search by startMs
        var low = 0
        var high = cues.lastIndex
        var candidate = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= positionMs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (candidate < 0) return null
        val cue = cues[candidate]
        return if (positionMs <= cue.endMs) cue else null
    }

    private fun parseTimestampMs(
        hoursStr: String,
        minStr: String,
        secStr: String,
        msStr: String,
    ): Long {
        val h = hoursStr.toLongOrNull() ?: 0L
        val m = minStr.toLongOrNull() ?: 0L
        val s = secStr.toLongOrNull() ?: 0L
        val ms = msStr.toLongOrNull() ?: 0L
        return ((h * 3600L) + (m * 60L) + s) * 1000L + ms
    }

    private fun formatTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe % 3_600_000L) / 60_000L
        val seconds = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return "%02d:%02d:%02d,%03d".format(hours, minutes, seconds, millis)
    }
}
