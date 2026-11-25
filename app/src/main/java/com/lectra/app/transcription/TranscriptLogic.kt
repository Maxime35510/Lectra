package com.lectra.app.transcription

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

/** One transcribed segment, with absolute times in milliseconds. */
data class TranscriptSegment(val startMs: Long, val endMs: Long, val text: String)

/**
 * Reads a 16 kHz mono 16-bit PCM WAV by sample ranges, so a lecture of any
 * length is transcribed piece by piece instead of being loaded into memory.
 */
class WavChunkReader(file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    val sampleRate: Int
    val totalSamples: Long
    private val dataOffset: Long

    init {
        val riff = ByteArray(12)
        raf.readFully(riff)
        require(String(riff, 0, 4, Charsets.US_ASCII) == "RIFF" && String(riff, 8, 4, Charsets.US_ASCII) == "WAVE") { "Not a WAV file" }
        var rate = 0
        var channels = 0
        var bits = 0
        var offset = -1L
        var length = 0L
        val header = ByteArray(8)
        while (raf.filePointer + 8 <= raf.length()) {
            raf.readFully(header)
            val id = String(header, 0, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
            if (id == "fmt ") {
                val fmt = ByteArray(16)
                raf.readFully(fmt)
                val b = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                require(b.getShort(0).toInt() == 1) { "Not PCM" }
                channels = b.getShort(2).toInt()
                rate = b.getInt(4)
                bits = b.getShort(14).toInt()
                raf.seek(raf.filePointer + size - 16 + (size and 1))
            } else if (id == "data") {
                offset = raf.filePointer
                length = minOf(size, raf.length() - offset)
                break
            } else {
                raf.seek(raf.filePointer + size + (size and 1))
            }
        }
        require(offset >= 0 && channels == 1 && bits == 16 && rate > 0) { "Expected 16-bit mono PCM" }
        sampleRate = rate
        dataOffset = offset
        totalSamples = length / 2
    }

    /** Reads samples [from, from + count) as floats in [-1, 1]. */
    fun read(from: Long, count: Int): FloatArray {
        require(from >= 0 && count >= 0 && from + count <= totalSamples)
        val bytes = ByteArray(count * 2)
        raf.seek(dataOffset + from * 2)
        raf.readFully(bytes)
        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(count) { shorts.get(it) / 32768f }
    }

    override fun close() = raf.close()
}

/** Chooses chunk boundaries in the quietest part of the audio near each target. */
object ChunkPlanner {
    /** Returns the index (within [samples]) of the quietest frame centre in [from, to). */
    fun quietestCut(samples: FloatArray, from: Int, to: Int, frame: Int): Int {
        val start = from.coerceIn(0, samples.size)
        val end = to.coerceIn(start, samples.size)
        if (end - start <= frame) return end
        var bestIndex = end
        var bestEnergy = Double.MAX_VALUE
        var i = start
        while (i + frame <= end) {
            var e = 0.0
            for (j in i until i + frame) e += samples[j] * samples[j]
            if (e < bestEnergy) {
                bestEnergy = e
                bestIndex = i + frame / 2
            }
            i += frame / 2
        }
        return bestIndex
    }

    fun rms(samples: FloatArray, count: Int = samples.size): Double {
        if (count == 0) return 0.0
        var s = 0.0
        for (i in 0 until count) s += samples[i] * samples[i]
        return sqrt(s / count)
    }
}

/**
 * Removes typical Whisper hallucinations: non-speech tags, captions-style
 * phrases emitted on silence, and runs of identical repeated segments.
 */
class HallucinationFilter(private val maxRepeats: Int = 2) {
    private var lastKey = ""
    private var repeats = 0

    fun accept(text: String, noSpeechProbability: Float): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (NON_SPEECH_TAG.matches(trimmed)) return false
        if (trimmed.none { it.isLetterOrDigit() }) return false
        val key = trimmed.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]"), "").trim()
        if (noSpeechProbability >= 0.6f && key in SILENCE_PHRASES) return false
        if (key == lastKey) {
            repeats++
            if (repeats >= maxRepeats) return false
        } else {
            lastKey = key
            repeats = 0
        }
        return true
    }

    private companion object {
        val NON_SPEECH_TAG = Regex("^[\\[(*♪].*[\\])*♪]$")
        val SILENCE_PHRASES = setOf(
            "thank you", "thanks for watching", "thank you for watching", "you", "bye",
            "subtitles by the amaraorg community", "please subscribe", "so",
        )
    }
}

object TranscriptFormat {
    fun timestamp(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }

    fun line(segment: TranscriptSegment): String =
        "[${timestamp(segment.startMs)} --> ${timestamp(segment.endMs)}] ${segment.text.trim()}"

    fun header(sourceName: String, model: WhisperModel, language: String, created: String): String = buildString {
        appendLine("Lectra transcript")
        appendLine("Source: ${sourceName.replace(Regex("[\\r\\n]"), " ")}")
        appendLine("Model: whisper.cpp ${model.id} · language: $language")
        appendLine("Created: $created")
        appendLine("Transcribed locally on this phone. Timestamps are hh:mm:ss.mmm from the start of the recording.")
        appendLine()
    }
}

/**
 * Appends transcript lines as UTF-8 and forces them to storage after each
 * chunk, so the text already produced survives a cancellation or crash.
 */
class TranscriptWriter(file: File, header: String) : Closeable {
    private val stream = FileOutputStream(file, false)
    private val writer = OutputStreamWriter(stream, Charsets.UTF_8)
    var segmentCount = 0
        private set

    init {
        writer.write(header)
        checkpoint()
    }

    fun append(segment: TranscriptSegment) {
        writer.write(TranscriptFormat.line(segment))
        writer.write("\n")
        segmentCount++
    }

    fun checkpoint() {
        writer.flush()
        stream.fd.sync()
    }

    override fun close() {
        checkpoint()
        writer.close()
    }
}
