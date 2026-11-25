package com.lectra.app.transcription

import com.lectra.app.media.WavWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TranscriptLogicTest {
    @Test
    fun `catalog is pinned and well formed`() {
        val ids = WhisperModels.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        WhisperModels.all.forEach {
            assertTrue(it.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(it.url.startsWith("https://huggingface.co/ggerganov/whisper.cpp/resolve/${WhisperModel.REVISION}/"))
            assertTrue(it.sizeBytes > 10_000_000)
        }
        assertTrue(WhisperModels.all.any { !it.englishOnly })
        assertEquals("ggml-base.en-q5_1.bin", WhisperModels.byId("base.en-q5_1")?.fileName)
    }

    @Test
    fun `english-only models force english, multilingual accept auto`() {
        val en = WhisperModels.byId("base.en-q5_1")!!
        val multi = WhisperModels.byId("base-q5_1")!!
        assertEquals("en", TranscriptionSpec.languageFor(en, "fr"))
        assertEquals("auto", TranscriptionSpec.languageFor(multi, "auto"))
        assertEquals("fr", TranscriptionSpec.languageFor(multi, "fr"))
        assertEquals("auto", TranscriptionSpec.languageFor(multi, "../x"))
    }

    @Test
    fun `prompt is cleaned and bounded`() {
        assertEquals("Python, Cyber Security", TranscriptionSpec.normalizedPrompt("  Python,\n\tCyber   Security \u0000"))
        assertEquals(TranscriptionSpec.MAX_PROMPT_LENGTH, TranscriptionSpec.normalizedPrompt("x".repeat(1000)).length)
    }

    @Test
    fun `timestamps and lines`() {
        assertEquals("00:00:00.000", TranscriptFormat.timestamp(0))
        assertEquals("02:37:15.371", TranscriptFormat.timestamp(9_435_371))
        assertEquals(
            "[00:01:05.120 --> 00:01:07.900] Python lists are mutable.",
            TranscriptFormat.line(TranscriptSegment(65_120, 67_900, "  Python lists are mutable. ")),
        )
    }

    @Test
    fun `hallucination filter drops tags, silence phrases and repetition loops`() {
        val f = HallucinationFilter()
        assertFalse(f.accept("[BLANK_AUDIO]", 0.1f))
        assertFalse(f.accept("(music)", 0.1f))
        assertFalse(f.accept(" ♪ ♪ ", 0.1f))
        assertFalse(f.accept("...", 0.1f))
        assertFalse(f.accept("Thank you.", 0.9f))
        assertTrue(f.accept("Thank you.", 0.05f)) // spoken thanks are kept
        assertTrue(f.accept("Today we cover Cyber Security.", 0.0f))
        assertTrue(f.accept("Next slide.", 0.0f))
        assertTrue(f.accept("Next slide.", 0.0f))
        assertFalse(f.accept("Next slide.", 0.0f)) // third identical in a row
        assertTrue(f.accept("Python dictionaries map keys to values.", 0.0f))
    }

    @Test
    fun `quietest cut lands in the silent gap`() {
        val rate = 16_000
        val samples = FloatArray(rate * 20) { i -> if (i in rate * 12 until rate * 13) 0f else 0.5f }
        val cut = ChunkPlanner.quietestCut(samples, rate * 5, rate * 20, rate / 2)
        assertTrue(cut in rate * 12..rate * 13)
        assertEquals(0.5, ChunkPlanner.rms(FloatArray(10) { 0.5f }), 1e-9)
        assertEquals(0.0, ChunkPlanner.rms(FloatArray(0)), 0.0)
    }

    @Test
    fun `segments over silence are dropped and late voice moves the start`() {
        val rate = 16_000
        // 10 s room tone (about -50 dBFS), 10 s voice-level signal (about -20 dBFS), 10 s room tone.
        val samples = FloatArray(30 * rate) { i ->
            val tone = if (i % 2 == 0) 0.003f else -0.003f
            if (i in 10 * rate until 20 * rate) (if (i % 40 < 20) 0.1f else -0.1f) else tone
        }
        val activity = SpeechActivity.of(samples, samples.size, rate / 4)
        // Hallucination inside the first silence.
        assertNull(activity.speechStart(2L * rate, 8L * rate))
        // Sentence that Whisper starts 6 s early: moved to the voice.
        assertEquals(10L * rate, activity.speechStart(4L * rate, 15L * rate))
        // Sentence already on the voice: unchanged.
        assertEquals(12L * rate, activity.speechStart(12L * rate, 14L * rate))
        // A quietly recorded lecture (voice at -46 dBFS) is still voice.
        val quiet = FloatArray(10 * rate) { i -> if (i < 5 * rate) 0.0003f else if (i % 40 < 20) 0.005f else -0.005f }
        assertEquals(5L * rate, SpeechActivity.of(quiet, quiet.size, rate / 4).speechStart(0, 10L * rate))
        // Only a part of the buffer is used (reused buffer longer than the chunk).
        assertNull(SpeechActivity.of(FloatArray(4 * rate) { if (it < 2 * rate) 0.0001f else 0.5f }, 2 * rate, rate / 4).speechStart(0, 2L * rate))
    }

    @Test
    fun `wav chunk reader reads exact ranges`() {
        val file = File.createTempFile("lectra", ".wav")
        try {
            WavWriter(file, 16_000).use { w -> w.write(ShortArray(48_000) { (it % 1000).toShort() }, 48_000) }
            WavChunkReader(file).use { r ->
                assertEquals(16_000, r.sampleRate)
                assertEquals(48_000L, r.totalSamples)
                val chunk = r.read(16_999, 3)
                assertEquals(999 / 32768f, chunk[0], 1e-7f)
                assertEquals(0f, chunk[1], 1e-7f)
                assertEquals(1 / 32768f, chunk[2], 1e-7f)
                // Reused buffer, range larger than the internal 64 KB block.
                val buffer = FloatArray(40_000) { 9f }
                r.read(5_000, 39_000, buffer)
                for (i in 0 until 39_000) assertEquals(((5_000 + i) % 1000) / 32768f, buffer[i], 1e-7f)
                assertEquals(9f, buffer[39_000], 0f)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `transcript writer keeps utf8 and counts segments`() {
        val file = File.createTempFile("lectra", ".txt")
        try {
            TranscriptWriter(file, "Lectra transcript\n\n").use { w ->
                w.append(TranscriptSegment(0, 1500, "Café — naïve façade"))
                w.append(TranscriptSegment(1500, 3000, "SHA-256 hashing"))
                assertEquals(2, w.segmentCount)
            }
            val lines = file.readLines(Charsets.UTF_8)
            assertEquals("[00:00:00.000 --> 00:00:01.500] Café — naïve façade", lines[2])
            assertEquals("[00:00:01.500 --> 00:00:03.000] SHA-256 hashing", lines[3])
        } finally {
            file.delete()
        }
    }
}
