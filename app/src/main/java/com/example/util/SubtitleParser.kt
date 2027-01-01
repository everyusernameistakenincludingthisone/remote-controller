package com.example.util

/**
 * Lightweight parser for SRT, WebVTT (.vtt), and ASS/SSA (.ass/.ssa) subtitle files.
 * Strips inline formatting tags safely for plain Compose Text rendering (no HTML injection).
 */
data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

object SubtitleParser {

    private val SRT_VTT_TIME_REGEX = Regex(
        "(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(?:(\\d{1,2}):)?(\\d{2}):(\\d{2})[,.](\\d{3})",
    )
    private val BLANK_LINE_SPLIT_REGEX = Regex("\n\\s*\n")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val ASS_INLINE_TAG_REGEX = Regex("\\{\\\\[^}]*\\}")
    private val ASS_BRACE_TAG_REGEX = Regex("\\{[^}]*\\}")
    private val ASS_TIME_REGEX = Regex("(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2})")

    fun parse(rawContent: String): List<SubtitleCue> {
        val clean = rawContent.removePrefix("\uFEFF")
        val trimmed = clean.trimStart()
        return when {
            trimmed.startsWith("[Script Info]", ignoreCase = true) ||
                clean.contains("\nDialogue:", ignoreCase = true) -> parseAss(clean)
            else -> parseSrtOrVtt(clean)
        }.sortedBy { it.startMs }
    }

    fun cueAt(cues: List<SubtitleCue>, positionMs: Long, delayMs: Long = 0L): String? {
        if (cues.isEmpty()) return null
        val t = positionMs - delayMs
        return cues.firstOrNull { t in it.startMs..it.endMs }?.text
    }

    private fun parseSrtOrVtt(content: String): List<SubtitleCue> {
        val out = mutableListOf<SubtitleCue>()
        val blocks = content.replace("\r\n", "\n").replace("\r", "\n").split(BLANK_LINE_SPLIT_REGEX)
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty() || lines[0].startsWith("WEBVTT", ignoreCase = true) || lines[0].startsWith("NOTE")) {
                continue
            }
            val timeIdx = lines.indexOfFirst { SRT_VTT_TIME_REGEX.containsMatchIn(it) }
            if (timeIdx < 0) continue
            val m = SRT_VTT_TIME_REGEX.find(lines[timeIdx]) ?: continue
            val start = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val end = toMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            if (end <= start) continue
            val text = lines.drop(timeIdx + 1)
                .joinToString("\n")
                .replace(HTML_TAG_REGEX, "")
                .replace(ASS_INLINE_TAG_REGEX, "")
                .trim()
            if (text.isNotBlank()) out.add(SubtitleCue(start, end, text))
        }
        return out
    }

    private fun parseAss(content: String): List<SubtitleCue> {
        val out = mutableListOf<SubtitleCue>()
        content.replace("\r\n", "\n").replace("\r", "\n").lineSequence().forEach { line ->
            if (!line.startsWith("Dialogue:", ignoreCase = true)) return@forEach
            val body = line.substringAfter(':')
            val parts = body.split(',', limit = 10)
            if (parts.size < 10) return@forEach
            val start = parseAssTime(parts[1].trim()) ?: return@forEach
            val end = parseAssTime(parts[2].trim()) ?: return@forEach
            if (end <= start) return@forEach
            val text = parts[9]
                .replace("\\N", "\n")
                .replace("\\n", "\n")
                .replace("\\h", " ")
                .replace(ASS_BRACE_TAG_REGEX, "")
                .trim()
            if (text.isNotBlank()) out.add(SubtitleCue(start, end, text))
        }
        return out
    }

    private fun toMs(h: String, m: String, s: String, ms: String): Long {
        val hours = h.toLongOrNull() ?: 0L
        val mins = m.toLongOrNull() ?: 0L
        val secs = s.toLongOrNull() ?: 0L
        val millis = ms.toLongOrNull() ?: 0L
        return ((hours * 3600L) + (mins * 60L) + secs) * 1000L + millis
    }

    private fun parseAssTime(raw: String): Long? {
        val m = ASS_TIME_REGEX.matchEntire(raw) ?: return null
        val h = m.groupValues[1].toLongOrNull() ?: return null
        val min = m.groupValues[2].toLongOrNull() ?: return null
        val sec = m.groupValues[3].toLongOrNull() ?: return null
        val cs = m.groupValues[4].toLongOrNull() ?: return null
        return ((h * 3600L) + (min * 60L) + sec) * 1000L + (cs * 10L)
    }
}
