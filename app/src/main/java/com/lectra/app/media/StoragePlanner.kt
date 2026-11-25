package com.lectra.app.media

/** Estimates the disk space a job needs before it starts. */
object StoragePlanner {
    const val WAV_SAMPLE_RATE = 16_000
    const val WAV_HEADER_BYTES = 44L
    /** Kept free for the system and for estimation errors. */
    const val SAFETY_MARGIN_BYTES = 64L * 1024 * 1024
    /** Used when an AAC track does not declare its bit rate (generous for speech). */
    private const val FALLBACK_AUDIO_BITS_PER_SECOND = 256_000L

    fun wavBytes(durationUs: Long): Long {
        val samples = (durationUs * WAV_SAMPLE_RATE + 999_999) / 1_000_000
        return WAV_HEADER_BYTES + samples * 2
    }

    /** Size of one output file. */
    fun estimate(probe: MediaProbeResult, output: MediaOutput): Long {
        val seconds = probe.durationUs / 1_000_000.0
        return when (output) {
            // A remux copies every sample: the output is about the input size.
            MediaOutput.VIDEO_MP4 -> probe.sizeBytes ?: estimateFromBitRates(probe, seconds)
            MediaOutput.AUDIO_M4A -> {
                val bits = probe.audioTrack?.bitRate?.toLong()?.takeIf { it > 0 } ?: FALLBACK_AUDIO_BITS_PER_SECOND
                val audioBytes = (bits * seconds / 8 * 1.05).toLong()
                probe.sizeBytes?.let { minOf(it, audioBytes) } ?: audioBytes
            }
            MediaOutput.WHISPER_WAV -> wavBytes(probe.durationUs)
            // The temporary WAV plus the text (generously 40 bytes per second).
            MediaOutput.TRANSCRIPT_TXT -> wavBytes(probe.durationUs) + (seconds * 40).toLong()
        }
    }

    /** Total size of the selected outputs. */
    fun estimate(probe: MediaProbeResult, outputs: Set<MediaOutput>): Long = outputs.sumOf { estimate(probe, it) }

    /**
     * Peak space during a job: every output exists privately, and the one being
     * published to Downloads exists twice until its private copy is deleted.
     */
    fun peakEstimate(probe: MediaProbeResult, outputs: Set<MediaOutput>): Long =
        estimate(probe, outputs) + (outputs.maxOfOrNull { estimate(probe, it) } ?: 0L)

    fun hasEnoughSpace(requiredBytes: Long, freeBytes: Long): Boolean =
        freeBytes >= requiredBytes + SAFETY_MARGIN_BYTES

    private fun estimateFromBitRates(probe: MediaProbeResult, seconds: Double): Long {
        val bits = probe.tracks.sumOf { it.bitRate?.toLong() ?: 0L }.takeIf { it > 0 } ?: 4_000_000L
        return (bits * seconds / 8 * 1.05).toLong()
    }
}
