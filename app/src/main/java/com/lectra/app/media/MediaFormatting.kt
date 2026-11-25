package com.lectra.app.media

import java.util.Locale

object MediaFormatting {
    fun duration(us: Long): String {
        val totalSeconds = (us / 1_000_000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d:%02d", totalSeconds / 3600, totalSeconds / 60 % 60, totalSeconds % 60)
    }

    fun bytes(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> String.format(Locale.US, "%.0f KB", bytes / (1L shl 10).toDouble())
        else -> "$bytes B"
    }

    fun track(track: TrackInfo): String {
        val codec = MediaCapabilities.codecLabel(track.mime)
        return when {
            track.isVideo -> listOfNotNull(
                "Video: $codec",
                if (track.width != null && track.height != null) "${track.width}×${track.height}" else null,
            ).joinToString(" · ")
            track.isAudio -> listOfNotNull(
                "Audio: $codec",
                track.sampleRate?.let { String.format(Locale.US, "%.1f kHz", it / 1000.0) },
                track.channels?.let { if (it == 1) "mono" else if (it == 2) "stereo" else "$it channels" },
                track.bitRate?.let { "${it / 1000} kbit/s" },
            ).joinToString(" · ")
            else -> "Other track: ${track.mime.take(40)}"
        }
    }

    fun level(dbfs: Double): String = String.format(Locale.US, "%.1f dBFS", dbfs)
}
