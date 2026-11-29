package com.lectra.app.acquisition

import com.lectra.app.media.MediaOutput
import com.lectra.app.model.Availability
import kotlin.math.abs

/** Pure acquisition rules (unit-tested). */
object AcquisitionRules {
    const val RECORDING_FILE = "recording.mp4"
    const val CAPTIONS_FILE = "captions.vtt"
    const val MAX_CAPTION_BYTES = 20L * 1024 * 1024

    /**
     * Officially offered captions replace Whisper only when the transcript is
     * the sole output: video or audio need the recording anyway, and then the
     * transcript comes from Whisper (captions + recording in one job is planned).
     */
    fun kind(outputs: Set<MediaOutput>, captions: Availability): OfferKind =
        if (outputs == setOf(MediaOutput.TRANSCRIPT_TXT) && captions == Availability.AVAILABLE) OfferKind.CAPTIONS else OfferKind.RECORDING

    /** Collaborate's list shows durations like `02:36:53` or `36:53`. Returns null when unreadable. */
    fun parseDurationMs(text: String?): Long? {
        val parts = text?.trim()?.split(':') ?: return null
        if (parts.size !in 2..3 || parts.any { it.isEmpty() || it.length > 3 || !it.all(Char::isDigit) }) return null
        val numbers = parts.map { it.toLong() }
        val (h, m, s) = if (numbers.size == 3) numbers else listOf(0L) + numbers
        if (m >= 60 || s >= 60) return null
        return ((h * 60 + m) * 60 + s) * 1000
    }

    /**
     * The downloaded media must match the recording the student chose: its
     * duration within 2 % (and at least 60 s) of the duration Collaborate
     * listed. Unknown expected duration: nothing to compare.
     */
    fun durationMatches(expectedMs: Long?, actualMs: Long): Boolean {
        if (expectedMs == null || expectedMs <= 0) return actualMs > 0
        val tolerance = maxOf(60_000L, expectedMs / 50)
        return actualMs > 0 && abs(actualMs - expectedMs) <= tolerance
    }
}
