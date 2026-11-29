package com.lectra.app.work

import kotlin.math.exp
import kotlin.math.roundToLong

/** The steps of a job whose duration Lectra estimates. */
enum class StageKind { RECORDING_DOWNLOAD, MODEL_DOWNLOAD, VIDEO_COPY, AUDIO_COPY, AUDIO_PREPARATION, TRANSCRIPTION, UPLOAD }

/**
 * Remaining time of the current stage, from the speed actually observed on
 * this phone during this stage. The speed is smoothed with an exponential
 * moving average (time constant [tauMs]) so the estimate does not jump at
 * every update. No estimate is given until the stage has run for
 * [minElapsedMs] and progressed by [minProgress].
 *
 * Resumes: a stage that resumes (a download from its partial file, a
 * transcript from its checkpoint, an upload from its confirmed bytes) often
 * reports 0 first, then jumps to where it stopped. That jump is not work done
 * now; counting it made the first estimate far too short ("Less than 1 min
 * left" at 55 %). Until a first estimate exists, a jump larger than
 * [maxWarmUpJump] that arrives within [quickJumpMs] of the previous update,
 * or any jump larger than [restoredJump], becomes the new starting point, and
 * the stage shows "Calculating remaining time" until real speed is measured.
 */
class RateEstimator(
    private val tauMs: Double = 30_000.0,
    private val minElapsedMs: Long = 8_000,
    private val minProgress: Float = 0.005f,
    private val maxWarmUpJump: Float = 0.02f,
    private val quickJumpMs: Long = 3_000,
    private val restoredJump: Float = 0.10f,
) {
    private var startMs = 0L
    private var startFraction = 0f
    private var lastMs = 0L
    private var lastFraction = 0f
    private var started = false

    /** Smoothed progress per millisecond, or null before enough data. */
    var rate: Double? = null
        private set

    fun start(nowMs: Long, fraction: Float) {
        startMs = nowMs
        lastMs = nowMs
        startFraction = fraction
        lastFraction = fraction
        rate = null
        started = true
    }

    fun update(nowMs: Long, fraction: Float) {
        if (!started || fraction < lastFraction) {
            start(nowMs, fraction)
            return
        }
        val jump = fraction - lastFraction
        if (rate == null && (jump > restoredJump || (jump > maxWarmUpJump && nowMs - lastMs < quickJumpMs))) {
            // Restored progress (resume), not speed: measure from here.
            start(nowMs, fraction)
            return
        }
        val dt = nowMs - lastMs
        if (dt < 1_000) return
        if (nowMs - startMs < minElapsedMs || fraction - startFraction < minProgress) {
            // Warm-up: follow the latest point so a later jump is measured against it.
            lastMs = nowMs
            lastFraction = fraction
            return
        }
        val current = rate
        rate = if (current == null) {
            // First estimate: average speed since the stage started.
            (fraction - startFraction) / (nowMs - startMs).toDouble()
        } else {
            val instant = (fraction - lastFraction) / dt.toDouble()
            current + (1 - exp(-dt / tauMs)) * (instant - current)
        }
        lastMs = nowMs
        lastFraction = fraction
    }

    fun remainingMs(fraction: Float): Long? {
        val r = rate ?: return null
        if (r <= 0.0) return null
        return ((1f - fraction.coerceIn(0f, 1f)) / r).roundToLong()
    }
}

/**
 * Speeds measured on this phone by earlier jobs, in milliseconds of media
 * processed per millisecond of work. Null until a stage has been measured
 * once: Lectra has no built-in figure for any phone.
 */
data class SpeedProfile(
    val videoCopy: Double? = null,
    val audioCopy: Double? = null,
    val audioPreparation: Double? = null,
    val transcription: Double? = null,
) {
    fun of(kind: StageKind): Double? = when (kind) {
        StageKind.RECORDING_DOWNLOAD, StageKind.MODEL_DOWNLOAD, StageKind.UPLOAD -> null
        StageKind.VIDEO_COPY -> videoCopy
        StageKind.AUDIO_COPY -> audioCopy
        StageKind.AUDIO_PREPARATION -> audioPreparation
        StageKind.TRANSCRIPTION -> transcription
    }

    /** Blends a new measurement with the previous one (half each). */
    fun with(kind: StageKind, measured: Double): SpeedProfile {
        if (measured <= 0.0 || measured.isNaN() || measured.isInfinite()) return this
        fun blend(old: Double?) = if (old == null) measured else (old + measured) / 2
        return when (kind) {
            StageKind.RECORDING_DOWNLOAD, StageKind.MODEL_DOWNLOAD, StageKind.UPLOAD -> this
            StageKind.VIDEO_COPY -> copy(videoCopy = blend(videoCopy))
            StageKind.AUDIO_COPY -> copy(audioCopy = blend(audioCopy))
            StageKind.AUDIO_PREPARATION -> copy(audioPreparation = blend(audioPreparation))
            StageKind.TRANSCRIPTION -> copy(transcription = blend(transcription))
        }
    }
}

object EtaPlanner {
    /**
     * Remaining time of the whole job: the current stage's estimate plus the
     * later stages at the speed this phone reached before. Null (shown as
     * "Calculating remaining time") when any part is unknown.
     */
    fun globalRemainingMs(currentStageRemainingMs: Long?, laterStages: List<StageKind>, mediaDurationMs: Long, speeds: SpeedProfile): Long? {
        var total = currentStageRemainingMs ?: return null
        for (stage in laterStages) {
            val speed = speeds.of(stage) ?: return null
            total += (mediaDurationMs / speed).roundToLong()
        }
        return total
    }
}

/** Human-readable durations for the app and the notification. */
object EtaFormat {
    const val CALCULATING = "Calculating remaining time"

    fun remaining(ms: Long?): String = when {
        ms == null -> CALCULATING
        ms < 60_000 -> "Less than 1 min left"
        else -> "About ${duration(roundUpToMinute(ms))} left"
    }

    /** "45 s", "12 min", "1 h 05 min". */
    fun duration(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        return when {
            hours > 0 -> "$hours h ${minutes.toString().padStart(2, '0')} min"
            minutes > 0 -> "$minutes min"
            else -> "$totalSeconds s"
        }
    }

    private fun roundUpToMinute(ms: Long) = ((ms + 59_999) / 60_000) * 60_000
}
