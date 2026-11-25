package com.lectra.app.media

import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns

/** Reads container and track metadata without decoding (MediaExtractor). */
object MediaProbe {
    private const val MAX_NAME_LENGTH = 200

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

    private fun nameAndSize(resolver: ContentResolver, uri: Uri): Pair<String, Long?> {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0) c.getString(nameIndex) else null
                val size = if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else null
                return (name ?: "media").take(MAX_NAME_LENGTH) to size?.takeIf { it >= 0 }
            }
        }
        return "media" to null
    }
}

internal fun MediaFormat.intOrNull(key: String): Int? = if (containsKey(key)) getInteger(key) else null
internal fun MediaFormat.longOrNull(key: String): Long? = if (containsKey(key)) getLong(key) else null
