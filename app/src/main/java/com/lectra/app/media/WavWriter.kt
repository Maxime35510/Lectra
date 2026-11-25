package com.lectra.app.media

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Streams 16-bit PCM to a canonical RIFF/WAVE file and patches the sizes on
 * [close]. Only a small buffer is held in memory, whatever the duration.
 */
class WavWriter(
    private val file: File,
    private val sampleRate: Int,
    private val channels: Int = 1,
) : Closeable {
    private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    private val scratch = ByteArray(8192)
    private var dataBytes = 0L
    private var closed = false

    init {
        out.write(header(sampleRate, channels, dataBytes = 0))
    }

    fun write(samples: ShortArray, count: Int) {
        var i = 0
        while (i < count) {
            val n = minOf(count - i, scratch.size / 2)
            for (j in 0 until n) {
                val v = samples[i + j].toInt()
                scratch[2 * j] = (v and 0xFF).toByte()
                scratch[2 * j + 1] = ((v shr 8) and 0xFF).toByte()
            }
            out.write(scratch, 0, n * 2)
            dataBytes += n * 2
            if (dataBytes > MAX_DATA_BYTES) throw MediaException("The transcription audio would exceed the WAV size limit (4 GB).")
            i += n
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        out.close()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header(sampleRate, channels, dataBytes))
        }
    }

    companion object {
        const val BITS_PER_SAMPLE = 16
        private const val MAX_DATA_BYTES = 0xFFFF_FFFFL - 36

        fun header(sampleRate: Int, channels: Int, dataBytes: Long): ByteArray {
            val blockAlign = channels * BITS_PER_SAMPLE / 8
            return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt((36 + dataBytes).toInt())
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16)
                putShort(1) // PCM
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(sampleRate * blockAlign)
                putShort(blockAlign.toShort())
                putShort(BITS_PER_SAMPLE.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataBytes.toInt())
            }.array()
        }
    }
}
