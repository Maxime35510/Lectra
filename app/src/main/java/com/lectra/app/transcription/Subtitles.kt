package com.lectra.app.transcription

import java.io.BufferedReader
import java.io.File
import java.io.OutputStreamWriter
import java.io.Reader
import java.util.Locale

/**
 * Details about the lecture written at the top of a transcript. Every value is
 * optional and comes from the job (title, Blackboard module, recording date,
 * duration). Values are untrusted text: line breaks are removed and the
 * length is bounded.
 */
data class TranscriptMetadata(
    val title: String? = null,
    val module: String? = null,
    val recorded: String? = null,
    val durationMs: Long? = null,
) {
    /** Header lines ("Title: …"), only for the values that are known. */
    fun lines(): List<String> = listOfNotNull(
        clean(title)?.let { "Title: $it" },
        clean(module)?.let { "Module: $it" },
        clean(recorded)?.let { "Recorded: $it" },
        durationMs?.takeIf { it > 0 }?.let { "Duration: ${duration(it)}" },
    )

    companion object {
        private const val MAX_LENGTH = 200

        fun clean(value: String?): String? =
            value?.replace(Regex("[\\p{Cntrl}]"), " ")?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_LENGTH)?.ifBlank { null }

        fun duration(ms: Long): String {
            val s = ms / 1000
            return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        }
    }
}

enum class SubtitleFormat(val label: String) { WEBVTT("WebVTT"), SRT("SubRip (SRT)") }

/** A subtitle file that cannot be converted; the message is safe to show. */
class SubtitleException(message: String) : Exception(message)

/**
 * Converts WebVTT (.vtt) and SubRip (.srt) caption files into Lectra's
 * timestamped transcript lines. Pure Kotlin and streaming, so it runs on the
 * JVM in tests and never loads a large file into memory.
 *
 * Captions are untrusted input: the number of cues and the length of a line
 * are bounded, markup tags are removed and only text is kept.
 */
object SubtitleConverter {
    /** Caption files of real lectures are far smaller (a 3 h lecture is about 0.5 MB). */
    const val MAX_FILE_BYTES = 20L * 1024 * 1024
    const val MAX_CUES = 200_000
    private const val MAX_LINE = 4_000
    private val BOM = 0xFEFF.toChar().toString()

    /** File name extensions accepted for subtitle import. */
    val EXTENSIONS = setOf("vtt", "srt")

    /** MIME types Android apps commonly use for subtitle files. */
    val MIME_TYPES = setOf("text/vtt", "application/x-subrip", "application/x-srt", "text/srt", "text/x-srt")

    fun isSubtitleName(name: String?): Boolean = name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) in EXTENSIONS

    fun isSubtitleMime(mime: String?): Boolean = mime?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim() in MIME_TYPES

    // hh:mm:ss.mmm or mm:ss.mmm (WebVTT) and hh:mm:ss,mmm (SRT); hours may have more digits.
    private val TIME = "(?:(\\d{1,3}):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})"
    private val TIMING = Regex("^\\s*$TIME\\s*-->\\s*$TIME(?:\\s.*)?$")
    private val TAG = Regex("<[^>]*>")
    private val ENTITY = Regex("&(amp|lt|gt|quot|apos|nbsp|lrm|rlm|#\\d{1,6}|#x[0-9a-fA-F]{1,6});")

    data class Result(val format: SubtitleFormat, val segments: List<TranscriptSegment>)

    fun parse(reader: Reader): Result {
        val lines = BufferedReader(reader)
        var first = lines.readLine() ?: throw SubtitleException("The captions file is empty.")
        first = first.removePrefix(BOM)
        val format = if (first.trim().startsWith("WEBVTT")) SubtitleFormat.WEBVTT else SubtitleFormat.SRT
        val segments = ArrayList<TranscriptSegment>()
        var pendingTiming: Pair<Long, Long>? = null
        val text = StringBuilder()
        var skipBlock = false
        var sawTiming = false

        fun flush() {
            val timing = pendingTiming
            if (timing != null) {
                val cleaned = cleanText(text.toString())
                if (cleaned.isNotEmpty()) {
                    if (segments.size >= MAX_CUES) throw SubtitleException("The captions file has too many lines.")
                    segments += TranscriptSegment(timing.first, maxOf(timing.first, timing.second), cleaned)
                }
            }
            pendingTiming = null
            text.setLength(0)
        }

        var line: String? = if (format == SubtitleFormat.SRT) first else lines.readLine()
        while (line != null) {
            val current = if (line.length > MAX_LINE) line.substring(0, MAX_LINE) else line
            val trimmed = current.trim()
            when {
                trimmed.isEmpty() -> {
                    flush()
                    skipBlock = false
                }
                skipBlock -> Unit
                pendingTiming == null && format == SubtitleFormat.WEBVTT &&
                    (trimmed.startsWith("NOTE") || trimmed == "STYLE" || trimmed == "REGION") -> skipBlock = true
                else -> {
                    val match = TIMING.matchEntire(current)
                    if (match != null) {
                        // A new timing line inside a block starts a new cue.
                        flush()
                        val g = match.groupValues
                        pendingTiming = millis(g[1], g[2], g[3], g[4]) to millis(g[5], g[6], g[7], g[8])
                        sawTiming = true
                    } else if (pendingTiming != null) {
                        if (text.isNotEmpty()) text.append(' ')
                        text.append(trimmed)
                    }
                    // Text before a timing line is a cue identifier or a header: ignored.
                }
            }
            line = lines.readLine()
        }
        flush()
        if (!sawTiming) throw SubtitleException("This file is not a WebVTT or SRT captions file.")
        if (segments.isEmpty()) throw SubtitleException("The captions file contains no text.")
        return Result(format, mergeRepeats(segments.sortedBy { it.startMs }))
    }

    /** Writes a Lectra transcript (same format as Whisper's) from parsed captions. */
    fun writeTranscript(result: Result, output: File, sourceName: String, metadata: TranscriptMetadata, created: String) {
        OutputStreamWriter(output.outputStream(), Charsets.UTF_8).use { w ->
            w.write(header(sourceName, result.format, metadata, created))
            for (segment in result.segments) {
                w.write(TranscriptFormat.line(segment))
                w.write("\n")
            }
        }
    }

    fun header(sourceName: String, format: SubtitleFormat, metadata: TranscriptMetadata, created: String): String = buildString {
        appendLine("Lectra transcript")
        appendLine("Source: ${TranscriptMetadata.clean(sourceName) ?: "captions"}")
        metadata.lines().forEach(::appendLine)
        appendLine("From: ${format.label} captions file (converted, not transcribed by Lectra)")
        appendLine("Created: $created")
        appendLine("Timestamps are hh:mm:ss.mmm from the start of the recording.")
        appendLine()
    }

    private fun millis(h: String, m: String, s: String, frac: String): Long {
        val ms = frac.padEnd(3, '0').take(3).toLong()
        return ((h.ifEmpty { "0" }.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + ms
    }

    fun cleanText(raw: String): String {
        val noTags = TAG.replace(raw, "")
        val decoded = ENTITY.replace(noTags) { m ->
            when (val name = m.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                "nbsp" -> " "
                "lrm", "rlm" -> ""
                else -> {
                    val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                    code?.takeIf { it in 0x20..0x10FFFF && it !in 0xD800..0xDFFF }?.let { String(Character.toChars(it)) } ?: ""
                }
            }
        }
        return decoded.replace(Regex("[\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Live captions often repeat the same text in consecutive cues. Identical
     * neighbours are merged into one line covering both times.
     */
    private fun mergeRepeats(segments: List<TranscriptSegment>): List<TranscriptSegment> {
        val out = ArrayList<TranscriptSegment>(segments.size)
        for (s in segments) {
            val last = out.lastOrNull()
            if (last != null && last.text.equals(s.text, ignoreCase = true) && s.startMs <= last.endMs + 1000) {
                out[out.size - 1] = last.copy(endMs = maxOf(last.endMs, s.endMs))
            } else {
                out += s
            }
        }
        return out
    }
}
