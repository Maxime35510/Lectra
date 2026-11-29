package com.lectra.app.media

import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.lectra.app.storage.SharedImports

/** Reads container and track metadata without decoding (MediaExtractor). */
object MediaProbe {
    fun probe(context: Context, uri: Uri): MediaProbeResult {
        val (name, size) = nameAndSize(context.contentResolver, uri)
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw MediaException("The file could not be opened.")
        pfd.use {
            val extractor = MediaExtractor()
            try {
                try {
                    extractor.setDataSource(it.fileDescriptor)
                } catch (e: Exception) {
                    throw MediaException("This file is not a supported audio or video file.", e)
                }
                val tracks = (0 until extractor.trackCount).map { index -> trackInfo(index, extractor.getTrackFormat(index)) }
                if (tracks.none { t -> t.isAudio || t.isVideo }) throw MediaException("The file contains no audio or video track.")
                val duration = tracks.mapNotNull { t -> t.durationUs }.maxOrNull()?.takeIf { d -> d > 0 }
                    ?: throw MediaException("The file does not declare its duration.")
                return MediaProbeResult(name, size, duration, tracks)
            } finally {
                extractor.release()
            }
        }
    }

    private fun trackInfo(index: Int, format: MediaFormat) = TrackInfo(
        index = index,
        mime = format.getString(MediaFormat.KEY_MIME).orEmpty(),
        durationUs = format.longOrNull(MediaFormat.KEY_DURATION),
        sampleRate = format.intOrNull(MediaFormat.KEY_SAMPLE_RATE),
        channels = format.intOrNull(MediaFormat.KEY_CHANNEL_COUNT),
        width = format.intOrNull(MediaFormat.KEY_WIDTH),
        height = format.intOrNull(MediaFormat.KEY_HEIGHT),
        bitRate = format.intOrNull(MediaFormat.KEY_BIT_RATE),
    )

    private fun nameAndSize(resolver: ContentResolver, uri: Uri): Pair<String, Long?> = SharedImports.nameAndSize(resolver, uri)
}

internal fun MediaFormat.intOrNull(key: String): Int? = if (containsKey(key)) getInteger(key) else null
internal fun MediaFormat.longOrNull(key: String): Long? = if (containsKey(key)) getLong(key) else null
