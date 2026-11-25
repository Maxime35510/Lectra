package com.lectra.app.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteOrder

/**
 * Decodes the audio track (MediaCodec) and writes the format whisper.cpp
 * expects: 16 kHz, mono, 16-bit PCM WAV. Decoding, downmixing, resampling and
 * writing are streamed buffer by buffer. Nothing is played.
 */
object WhisperAudioPreparer {
    private const val TIMEOUT_US = 10_000L
    private const val MAX_IDLE_LOOPS = 3_000

    suspend fun prepare(
        context: Context,
        uri: Uri,
        destination: File,
        durationUs: Long,
        onProgress: (Float) -> Unit,
    ): WavReport {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw MediaException("The file could not be opened.")
        pfd.use {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                extractor.setDataSource(it.fileDescriptor)
                val trackIndex = (0 until extractor.trackCount).firstOrNull { i ->
                    extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: throw MediaException("The file has no audio track.")
                extractor.selectTrack(trackIndex)
                val inputFormat = extractor.getTrackFormat(trackIndex)
                val mime = inputFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                val decoder = try {
                    MediaCodec.createDecoderByType(mime)
                } catch (e: Exception) {
                    throw MediaException("This phone cannot decode ${MediaCapabilities.codecLabel(mime)} audio.", e)
                }
                codec = decoder
                decoder.configure(inputFormat, null, null, 0)
                decoder.start()
                return decode(extractor, decoder, inputFormat, destination, durationUs, onProgress)
            } catch (e: MediaException) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw MediaException("Decoding the audio failed (${e.javaClass.simpleName}).", e)
            } finally {
                codec?.let { c -> runCatching { c.stop() }; c.release() }
                extractor.release()
            }
        }
    }

    private suspend fun decode(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        inputFormat: MediaFormat,
        destination: File,
        durationUs: Long,
        onProgress: (Float) -> Unit,
    ): WavReport {
        var channels = inputFormat.intOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: 1
        var sampleRate = inputFormat.intOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: 0
        var floatPcm = false
        var resampler: StreamingResampler? = null
        val stats = AudioStats()
        var mono = FloatArray(8192)
        val pcmOut = ShortArray(4096)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var idleLoops = 0
        var lastReported = -1f

        WavWriter(destination, StoragePlanner.WAV_SAMPLE_RATE).use { writer ->
            val sink: (FloatArray, Int) -> Unit = { samples, count ->
                stats.add(samples, count)
                var i = 0
                while (i < count) {
                    val n = minOf(count - i, pcmOut.size)
                    for (j in 0 until n) pcmOut[j] = PcmConversions.toPcm16(samples[i + j])
                    writer.write(pcmOut, n)
                    i += n
                }
            }
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = decoder.getInputBuffer(inIndex) ?: throw MediaException("The audio decoder failed.")
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIndex >= 0 -> {
                        idleLoops = 0
                        val buffer = decoder.getOutputBuffer(outIndex)
                        if (buffer != null && info.size > 0) {
                            if (sampleRate <= 0) throw MediaException("The audio sample rate is unknown.")
                            val active = resampler ?: StreamingResampler(sampleRate, StoragePlanner.WAV_SAMPLE_RATE).also { r -> resampler = r }
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val ordered = buffer.slice().order(ByteOrder.nativeOrder())
                            val frames = info.size / (channels * if (floatPcm) 4 else 2)
                            if (mono.size < frames) mono = FloatArray(frames)
                            val written = if (floatPcm) {
                                PcmConversions.downmix(ordered.asFloatBuffer(), channels, mono)
                            } else {
                                PcmConversions.downmix(ordered.asShortBuffer(), channels, mono)
                            }
                            active.process(mono, written, sink)
                            val fraction = (info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f)
                            if (fraction - lastReported >= 0.002f) {
                                lastReported = fraction
                                onProgress(fraction)
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = decoder.outputFormat
                        channels = format.intOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: channels
                        val newRate = format.intOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: sampleRate
                        if (resampler != null && newRate != sampleRate) {
                            throw MediaException("The audio sample rate changed during decoding; this file is not supported yet.")
                        }
                        sampleRate = newRate
                        floatPcm = format.intOrNull(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    else -> if (inputDone && ++idleLoops > MAX_IDLE_LOOPS) {
                        throw MediaException("The audio decoder stopped responding.")
                    }
                }
            }
            resampler?.flush(sink) ?: throw MediaException("No audio could be decoded.")
        }
        onProgress(1f)
        return WavReport(
            sampleRate = StoragePlanner.WAV_SAMPLE_RATE,
            channels = 1,
            sampleCount = stats.sampleCount,
            peakDbfs = stats.peakDbfs,
            rmsDbfs = stats.rmsDbfs,
        )
    }
}
