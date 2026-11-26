package com.lectra.app.transcription

/** One line of a Lectra transcript as shown by the transcript viewer. */
data class TranscriptLine(val timestamp: String?, val text: String)

/** Reads the TXT format written by [TranscriptWriter]; pure, so it runs on the JVM. */
object TranscriptReader {
    private val LINE = Regex("^\\[(\\d{2}:\\d{2}:\\d{2})\\.\\d{3} --> [^\\]]*]\\s*(.*)$")

    /** Timestamped lines; header lines are dropped, other text is kept without a timestamp. */
    fun parse(text: String): List<TranscriptLine> {
        val lines = text.lineSequence().map { it.trimEnd() }.toList()
        val firstSegment = lines.indexOfFirst { LINE.matches(it) }
        val body = if (firstSegment >= 0) lines.drop(firstSegment) else lines
        return body.filter { it.isNotBlank() }.map { line ->
            LINE.matchEntire(line)?.let { TranscriptLine(it.groupValues[1], it.groupValues[2]) } ?: TranscriptLine(null, line)
        }
    }

    /** Indices of the lines containing [query] (case-insensitive). */
    fun search(lines: List<TranscriptLine>, query: String): List<Int> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return lines.indices.filter { lines[it].text.contains(q, ignoreCase = true) }
    }

    /** Start offsets of [query] in [text] for highlighting. */
    fun matchRanges(text: String, query: String): List<IntRange> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val i = text.indexOf(q, from, ignoreCase = true)
            if (i < 0) break
            ranges += i until i + q.length
            from = i + q.length
        }
        return ranges
    }
}
