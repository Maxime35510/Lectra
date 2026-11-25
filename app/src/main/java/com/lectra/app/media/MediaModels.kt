package com.lectra.app.media

/** Files Lectra can produce from an authorized media file. */
enum class MediaOutput(val fileSuffix: String, val label: String, val mimeType: String) {
    VIDEO_MP4(".mp4", "Video (MP4)", "video/mp4"),
    AUDIO_M4A(".m4a", "Audio (M4A)", "audio/mp4"),
    WHISPER_WAV("_16k_mono.wav", "Transcription audio (WAV 16 kHz mono)", "audio/x-wav"),
    TRANSCRIPT_TXT("_transcript.txt", "Transcript (TXT)", "text/plain"),
}

data class TrackInfo(
    val index: Int,
    val mime: String,
    val durationUs: Long? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bitRate: Int? = null,
) {
    val isAudio: Boolean get() = mime.startsWith("audio/")
    val isVideo: Boolean get() = mime.startsWith("video/")
}

data class MediaProbeResult(
    val displayName: String,
    val sizeBytes: Long?,
    val durationUs: Long,
    val tracks: List<TrackInfo>,
) {
    val audioTrack: TrackInfo? get() = tracks.firstOrNull { it.isAudio }
    val videoTrack: TrackInfo? get() = tracks.firstOrNull { it.isVideo }
}

sealed interface OutputAvailability {
    data object Available : OutputAvailability
    data class Unavailable(val reason: String) : OutputAvailability
}

/**
 * Which outputs can be produced *without re-encoding* (remux) or, for the
 * transcription audio, by decoding. Pure rules, unit-tested on the JVM.
 */
object MediaCapabilities {
    const val MIME_AAC = "audio/mp4a-latm"

    /** Video codecs that Android's MediaMuxer can store in an MP4 container. */
    private val mp4VideoCodecs = setOf("video/avc", "video/hevc", "video/mp4v-es", "video/3gpp")

    fun availability(probe: MediaProbeResult, output: MediaOutput): OutputAvailability {
        val audio = probe.audioTrack
        val video = probe.videoTrack
        return when (output) {
            MediaOutput.VIDEO_MP4 -> when {
                video == null -> OutputAvailability.Unavailable("The file has no video track.")
                video.mime !in mp4VideoCodecs ->
                    OutputAvailability.Unavailable("Video codec ${codecLabel(video.mime)} cannot be stored in MP4 without re-encoding.")
                audio != null && audio.mime != MIME_AAC ->
                    OutputAvailability.Unavailable("Audio codec ${codecLabel(audio.mime)} cannot be stored in MP4 without re-encoding.")
                else -> OutputAvailability.Available
            }
            MediaOutput.AUDIO_M4A -> when {
                audio == null -> OutputAvailability.Unavailable("The file has no audio track.")
                audio.mime != MIME_AAC ->
                    OutputAvailability.Unavailable("Audio codec ${codecLabel(audio.mime)} cannot be stored in M4A without re-encoding.")
                else -> OutputAvailability.Available
            }
            MediaOutput.WHISPER_WAV, MediaOutput.TRANSCRIPT_TXT ->
                if (audio == null) OutputAvailability.Unavailable("The file has no audio track.")
                else OutputAvailability.Available
        }
    }

    fun codecLabel(mime: String): String = when (mime) {
        "video/avc" -> "H.264"
        "video/hevc" -> "H.265"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/av01" -> "AV1"
        "video/mp4v-es" -> "MPEG-4"
        MIME_AAC -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/raw" -> "PCM"
        else -> mime.substringAfter('/').take(24)
    }
}

/** Immutable description of one processing job, keyed by [id]. */
data class MediaJobSpec(
    val id: String,
    val sourceUri: String,
    val displayName: String,
    val outputs: Set<MediaOutput>,
    /** Required when [outputs] contains [MediaOutput.TRANSCRIPT_TXT]. */
    val transcription: com.lectra.app.transcription.TranscriptionSpec? = null,
)

data class MediaProgress(
    val output: MediaOutput,
    val stepIndex: Int,
    val stepCount: Int,
    val fraction: Float,
) {
    val overall: Float get() = ((stepIndex + fraction.coerceIn(0f, 1f)) / stepCount).coerceIn(0f, 1f)
}

/** Silent verification data for the transcription audio. */
data class WavReport(
    val sampleRate: Int,
    val channels: Int,
    val sampleCount: Long,
    val peakDbfs: Double,
    val rmsDbfs: Double,
) {
    val durationUs: Long get() = sampleCount * 1_000_000L / sampleRate
}

data class MediaOutputFile(
    val output: MediaOutput,
    val fileName: String,
    val sizeBytes: Long,
    val wavReport: WavReport? = null,
    /** Wall-clock processing time of this output, for performance reporting. */
    val elapsedMs: Long = 0,
    val transcript: com.lectra.app.transcription.TranscriptReport? = null,
    /** True for a transcript saved after a cancellation or an error. */
    val partial: Boolean = false,
    /** MediaStore entry in Downloads/Lectra/, set once the file is published. */
    val contentUri: String? = null,
)

/** A failure with a message that is safe to show (no paths, URLs or tokens). */
class MediaException(message: String, cause: Throwable? = null) : Exception(message, cause)
