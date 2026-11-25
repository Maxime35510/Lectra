package com.lectra.app.media

import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** PCM conversions. Pure Kotlin so they run on the JVM in unit tests. */
object PcmConversions {
    /** Averages interleaved 16-bit frames to mono floats in [-1, 1]. Returns frames written. */
    fun downmix(src: ShortBuffer, channels: Int, dst: FloatArray): Int {
        require(channels > 0)
        val frames = min(src.remaining() / channels, dst.size)
        for (f in 0 until frames) {
            var sum = 0
            repeat(channels) { sum += src.get().toInt() }
            dst[f] = sum / (channels * 32768f)
        }
        return frames
    }

    /** Averages interleaved float frames to mono floats. Returns frames written. */
    fun downmix(src: FloatBuffer, channels: Int, dst: FloatArray): Int {
        require(channels > 0)
        val frames = min(src.remaining() / channels, dst.size)
        for (f in 0 until frames) {
            var sum = 0f
            repeat(channels) { sum += src.get() }
            dst[f] = sum / channels
        }
        return frames
    }

    fun toPcm16(sample: Float): Short = (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
}

/**
 * Streaming band-limited resampler (windowed-sinc, Blackman window, polyphase
 * table). Downsampling applies an anti-aliasing low-pass below the output
 * Nyquist frequency. Memory use is constant: only the filter history is kept,
 * so lectures of any length are processed chunk by chunk.
 */
class StreamingResampler(
    private val inRate: Int,
    private val outRate: Int,
    lobes: Int = 12,
) {
    private val inStep: Long
    private val phases: Int
    private val halfWidth: Int
    private val table: Array<FloatArray>

    private var buffer = FloatArray(8192)
    private var bufferStart = 0L
    private var bufferLength = 0
    private var totalIn = 0L
    private var nextOut = 0L
    private val outChunk = FloatArray(4096)
    private var outCount = 0

    init {
        require(inRate > 0 && outRate > 0)
        val g = gcd(inRate, outRate)
        inStep = (inRate / g).toLong()
        phases = outRate / g
        val cutoff = min(1.0, outRate.toDouble() / inRate) * 0.92
        halfWidth = ceil(lobes / cutoff).toInt()
        table = Array(phases) { phase ->
            val frac = phase.toDouble() / phases
            val row = FloatArray(2 * halfWidth)
            var sum = 0.0
            for (i in row.indices) {
                val d = frac - (i - halfWidth + 1)
                val v = kernel(d, cutoff, halfWidth.toDouble())
                row[i] = v.toFloat()
                sum += v
            }
            for (i in row.indices) row[i] = (row[i] / sum).toFloat()
            row
        }
    }

    /** Number of output samples for [inputSamples] input samples. */
    fun outputLength(inputSamples: Long): Long = (inputSamples * phases + inStep - 1) / inStep

    fun process(input: FloatArray, count: Int, sink: (FloatArray, Int) -> Unit) {
        append(input, count)
        totalIn += count
        produce(sink, flushing = false)
        compact()
    }

    fun flush(sink: (FloatArray, Int) -> Unit) {
        produce(sink, flushing = true)
        if (outCount > 0) {
            sink(outChunk, outCount)
            outCount = 0
        }
    }

    private fun produce(sink: (FloatArray, Int) -> Unit, flushing: Boolean) {
        val end = if (flushing) outputLength(totalIn) else Long.MAX_VALUE
        while (nextOut < end) {
            val position = nextOut * inStep
            val center = position / phases
            if (!flushing && center + halfWidth >= bufferStart + bufferLength) break
            val row = table[(position % phases).toInt()]
            var acc = 0f
            var k = center - halfWidth + 1
            for (i in row.indices) {
                if (k >= 0 && k < totalIn) acc += row[i] * buffer[(k - bufferStart).toInt()]
                k++
            }
            outChunk[outCount++] = acc
            if (outCount == outChunk.size) {
                sink(outChunk, outCount)
                outCount = 0
            }
            nextOut++
        }
        if (!flushing && outCount > 0) {
            sink(outChunk, outCount)
            outCount = 0
        }
    }

    private fun append(input: FloatArray, count: Int) {
        if (bufferLength + count > buffer.size) {
            buffer = buffer.copyOf(max(buffer.size * 2, bufferLength + count))
        }
        System.arraycopy(input, 0, buffer, bufferLength, count)
        bufferLength += count
    }

    /** Drops input samples that no future output sample can reach. */
    private fun compact() {
        val keepFrom = max(0L, nextOut * inStep / phases - halfWidth + 1)
        val drop = (keepFrom - bufferStart).toInt().coerceIn(0, bufferLength)
        if (drop > 0) {
            System.arraycopy(buffer, drop, buffer, 0, bufferLength - drop)
            bufferLength -= drop
            bufferStart += drop
        }
    }

    private companion object {
        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        fun kernel(d: Double, cutoff: Double, width: Double): Double {
            if (abs(d) >= width) return 0.0
            val x = PI * cutoff * d
            val sinc = if (abs(x) < 1e-12) 1.0 else sin(x) / x
            val window = 0.42 + 0.5 * cos(PI * d / width) + 0.08 * cos(2 * PI * d / width)
            return cutoff * sinc * window
        }
    }
}

/** Running peak and RMS level, used to verify audio without listening to it. */
class AudioStats {
    var sampleCount = 0L
        private set
    private var sumSquares = 0.0
    private var peak = 0f

    fun add(samples: FloatArray, count: Int) {
        for (i in 0 until count) {
            val s = samples[i]
            sumSquares += s * s
            val a = abs(s)
            if (a > peak) peak = a
        }
        sampleCount += count
    }

    val peakDbfs: Double get() = dbfs(peak.toDouble())
    val rmsDbfs: Double get() = if (sampleCount == 0L) MIN_DBFS else dbfs(sqrt(sumSquares / sampleCount))

    companion object {
        const val MIN_DBFS = -120.0
        fun dbfs(amplitude: Double): Double = if (amplitude <= 0.0) MIN_DBFS else max(MIN_DBFS, 20 * log10(amplitude))
    }
}
