package com.lectra.app.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class AudioDspTest {
    private fun sine(freq: Double, rate: Int, seconds: Double, amp: Float) =
        FloatArray((rate * seconds).toInt()) { (amp * sin(2 * PI * freq * it / rate)).toFloat() }

    private fun resample(input: FloatArray, inRate: Int, outRate: Int, chunk: Int = 4096): FloatArray {
        val r = StreamingResampler(inRate, outRate)
        val out = ArrayList<Float>()
        val sink: (FloatArray, Int) -> Unit = { a, n -> for (i in 0 until n) out.add(a[i]) }
        var i = 0
        while (i < input.size) {
            val n = minOf(chunk, input.size - i)
            r.process(input.copyOfRange(i, i + n), n, sink)
            i += n
        }
        r.flush(sink)
        return out.toFloatArray()
    }

    /** Amplitude of [freq] in [x] (single-bin DFT), ignoring the filter edges. */
    private fun amplitudeAt(x: FloatArray, freq: Double, rate: Int): Double {
        val from = x.size / 10
        val to = x.size - x.size / 10
        var re = 0.0
        var im = 0.0
        for (n in from until to) {
            re += x[n] * cos(2 * PI * freq * n / rate)
            im += x[n] * sin(2 * PI * freq * n / rate)
        }
        return 2 * sqrt(re * re + im * im) / (to - from)
    }

    @Test
    fun `48 kHz to 16 kHz keeps a 440 Hz tone and its level`() {
        val out = resample(sine(440.0, 48_000, 2.0, 0.25f), 48_000, 16_000)
        assertEquals(32_000, out.size)
        assertEquals(0.25, amplitudeAt(out, 440.0, 16_000), 0.005)
    }

    @Test
    fun `44_1 kHz to 16 kHz keeps a 1 kHz tone`() {
        val out = resample(sine(1000.0, 44_100, 2.0, 0.5f), 44_100, 16_000)
        assertEquals(StreamingResampler(44_100, 16_000).outputLength(88_200).toInt(), out.size)
        assertEquals(0.5, amplitudeAt(out, 1000.0, 16_000), 0.01)
    }

    @Test
    fun `tones above the new Nyquist frequency are filtered, not aliased`() {
        // 10 kHz would alias to 6 kHz at 16 kHz without the low-pass filter.
        val out = resample(sine(10_000.0, 48_000, 1.0, 0.5f), 48_000, 16_000)
        assertTrue(amplitudeAt(out, 6_000.0, 16_000) < 0.5 * 0.01) // < -40 dB
    }

    @Test
    fun `upsampling 8 kHz works`() {
        val out = resample(sine(300.0, 8_000, 1.0, 0.5f), 8_000, 16_000)
        assertEquals(16_000, out.size)
        assertEquals(0.5, amplitudeAt(out, 300.0, 16_000), 0.01)
    }

    @Test
    fun `result does not depend on chunk size`() {
        val input = sine(523.0, 44_100, 0.5, 0.3f)
        assertArrayEquals(resample(input, 44_100, 16_000, 4096), resample(input, 44_100, 16_000, 37), 1e-6f)
    }

    @Test
    fun `dc level is preserved`() {
        val out = resample(FloatArray(48_000) { 0.5f }, 48_000, 16_000)
        assertEquals(0.5f, out[out.size / 2], 1e-3f)
    }

    @Test
    fun `downmix averages channels`() {
        val shorts = ShortBuffer.wrap(shortArrayOf(16384, -16384, 32767, 32767))
        val dst = FloatArray(2)
        assertEquals(2, PcmConversions.downmix(shorts, 2, dst))
        assertEquals(0f, dst[0], 1e-6f)
        assertEquals(32767f / 32768f, dst[1], 1e-6f)
        val floats = FloatBuffer.wrap(floatArrayOf(0.2f, 0.4f, 0.6f))
        val mono = FloatArray(3)
        assertEquals(1, PcmConversions.downmix(floats, 3, mono))
        assertEquals(0.4f, mono[0], 1e-6f)
    }

    @Test
    fun `pcm16 conversion clips`() {
        assertEquals(32767.toShort(), PcmConversions.toPcm16(2f))
        assertEquals((-32767).toShort(), PcmConversions.toPcm16(-2f))
        assertEquals(0.toShort(), PcmConversions.toPcm16(0f))
    }

    @Test
    fun `audio stats measure a sine`() {
        val stats = AudioStats()
        val s = sine(440.0, 16_000, 1.0, 0.25f)
        stats.add(s, s.size)
        assertEquals(-12.04, stats.peakDbfs, 0.05)   // 20 log10(0.25)
        assertEquals(-15.05, stats.rmsDbfs, 0.05)    // peak - 3.01 dB
        assertEquals(AudioStats.MIN_DBFS, AudioStats().rmsDbfs, 0.0)
    }

    @Test
    fun `wav writer produces a canonical header with patched sizes`() {
        val file = File.createTempFile("lectra", ".wav")
        try {
            WavWriter(file, 16_000).use { it.write(ShortArray(16_000) { i -> (i % 100).toShort() }, 16_000) }
            val bytes = file.readBytes()
            assertEquals(44 + 32_000, bytes.size)
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals(36 + 32_000, b.getInt(4))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            assertEquals(1, b.getShort(20).toInt())        // PCM
            assertEquals(1, b.getShort(22).toInt())        // mono
            assertEquals(16_000, b.getInt(24))             // sample rate
            assertEquals(32_000, b.getInt(28))             // byte rate
            assertEquals(16, b.getShort(34).toInt())       // bits
            assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
            assertEquals(32_000, b.getInt(40))
            assertEquals(99, b.getShort(44 + 2 * 99).toInt())
        } finally {
            file.delete()
        }
    }

    @Test
    fun `resampler output length matches the duration`() {
        val r = StreamingResampler(48_000, 16_000)
        assertEquals(150_965_931L, r.outputLength(452_897_792L))
        assertTrue(abs(StreamingResampler(44_100, 16_000).outputLength(44_100) - 16_000) <= 1)
    }
}
