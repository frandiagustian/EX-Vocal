package com.exvocal.karaoke.lyrics

data class LyricLine(
    val timeMs: Long,
    val text: String
)

object LrcParser {
    private val TIME_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

    fun parse(rawLrc: String?): List<LyricLine> {
        if (rawLrc.isNullOrBlank()) return emptyList()

        val result = mutableListOf<LyricLine>()
        for (rawLine in rawLrc.lines()) {
            val matches = TIME_REGEX.findAll(rawLine).toList()
            if (matches.isEmpty()) continue

            val text = rawLine.replace(TIME_REGEX, "").trim()
            if (text.isEmpty()) continue

            for (match in matches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: 0L
                val seconds = match.groupValues[2].toLongOrNull() ?: 0L
                val millisPart = match.groupValues[3]
                val millis = when (millisPart.length) {
                    0 -> 0L
                    1 -> (millisPart.toLongOrNull() ?: 0L) * 100L
                    2 -> (millisPart.toLongOrNull() ?: 0L) * 10L
                    else -> millisPart.take(3).toLongOrNull() ?: 0L
                }
                val totalMs = minutes * 60_000L + seconds * 1_000L + millis
                result.add(LyricLine(totalMs, text))
            }
        }
        return result.sortedBy { it.timeMs }
    }

    fun findActiveIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var active = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs) {
                active = i
            } else {
                break
            }
        }
        return active
    }
}
