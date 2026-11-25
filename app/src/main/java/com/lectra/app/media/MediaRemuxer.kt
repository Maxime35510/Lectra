package com.lectra.app.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

/**
 * Copies selected tracks into a new MP4/M4A container without re-encoding
 * (MediaExtractor → MediaMuxer). Lossless and fast; samples are streamed one
 * at a time, so memory use does not depend on the file length.
 */
object MediaRemuxer {
    private const val DEFAULT_BUFFER_BYTES = 2 * 1024 * 1024
    private const val MAX_BUFFER_BYTES = 16 * 1024 * 1024

    suspend fun remux(
        context: Context,
        uri: Uri,
        destination: File,
        durationUs: Long,
        includeTrack: (TrackInfo) -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw MediaException("The file could not be opened.")
        pfd.use {
            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            var started = false
            try {
                extractor.setDataSource(it.fileDescriptor)
                val mux = MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                muxer = mux
                val trackMap = HashMap<Int, Int>()
                var bufferSize = DEFAULT_BUFFER_BYTES
                for (index in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(index)
                    val info = TrackInfo(index, format.getString(MediaFormat.KEY_MIME).orEmpty())
                    if (!includeTrack(info)) continue
                    extractor.selectTrack(index)
                    trackMap[index] = mux.addTrack(format)
                    format.intOrNull(MediaFormat.KEY_MAX_INPUT_SIZE)?.let { max -> bufferSize = maxOf(bufferSize, max) }
                    if (info.isVideo) format.intOrNull(MediaFormat.KEY_ROTATION)?.let(mux::setOrientationHint)
                }
                if (trackMap.isEmpty()) throw MediaException("No track can be copied for this output.")
                val buffer = ByteBuffer.allocateDirect(bufferSize.coerceAtMost(MAX_BUFFER_BYTES))
                val info = MediaCodec.BufferInfo()
                mux.start()
                started = true
                var lastReported = -1f
                // AAC encoders emit a "priming" packet with a negative time
                // (encoder delay). Every track is shifted by the same offset so
                // that this packet is kept (lossless) and A/V sync is unchanged.
                val offsetUs = maxOf(0L, -extractor.sampleTime)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val time = extractor.sampleTime + offsetUs
                    val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    val target = trackMap[extractor.sampleTrackIndex]
                    if (target != null && time >= 0) {
                        info.set(0, size, time, flags)
                        mux.writeSampleData(target, buffer, info)
                    }
                    val fraction = (time.toFloat() / durationUs).coerceIn(0f, 1f)
                    if (fraction - lastReported >= 0.002f) {
                        lastReported = fraction
                        onProgress(fraction)
                    }
                    extractor.advance()
                }
                mux.stop()
                started = false
                onProgress(1f)
            } catch (e: MediaException) {
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw MediaException("Copying the tracks failed (${e.javaClass.simpleName}).", e)
            } finally {
                if (started) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }
                extractor.release()
            }
        }
    }
}
