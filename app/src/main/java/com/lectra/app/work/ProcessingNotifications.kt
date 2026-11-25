package com.lectra.app.work

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.lectra.app.MainActivity
import com.lectra.app.R
import com.lectra.app.media.JobCheckpoint
import com.lectra.app.media.MediaFormatting
import com.lectra.app.media.MediaOutput
import kotlin.math.roundToInt

/**
 * Local notifications for background processing. The progress channel and the
 * default results channel use IMPORTANCE_LOW: no sound and no vibration. A
 * second results channel with sound is used only if the user turns on
 * "Sound when a job finishes" in Settings.
 */
object ProcessingNotifications {
    const val PROGRESS_ID = 1001
    private const val RESULT_ID = 1002
    private const val CHANNEL_PROGRESS = "processing"
    private const val CHANNEL_RESULT = "results"
    private const val CHANNEL_RESULT_SOUND = "results_sound"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Processing", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress and remaining time of transcriptions and media processing"
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, "Results", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Transcript ready, processing interrupted or failed"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT_SOUND, "Results with sound", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Used only when \"Sound when a job finishes\" is on in Lectra's settings"
            },
        )
    }

    /** First line: stage, real progress and the stage's remaining time (unit-tested). */
    fun progressText(state: JobState): String = when (state.stage) {
        null, JobStage.STARTING -> "Processing started"
        JobStage.SAVING -> "Saving results"
        else -> "${state.stage.label} · ${percent(state.stageProgress)} · ${EtaFormat.remaining(state.stageRemainingMs)}"
    }

    /** Detail lines: audio processed, elapsed time, total remaining time (unit-tested). */
    fun progressDetails(state: JobState, nowMs: Long): List<String> = buildList {
        if (state.audioTotalMs > 0) {
            add(
                "Audio ${MediaFormatting.duration(state.audioDoneMs * 1000)} of ${MediaFormatting.duration(state.audioTotalMs * 1000)}",
            )
        }
        val elapsed = if (state.startedAtMs > 0) "Elapsed ${EtaFormat.duration(nowMs - state.startedAtMs)}" else null
        val total = when {
            state.stage == null || state.stage == JobStage.STARTING -> null
            state.totalRemainingMs == null -> "Total: ${EtaFormat.CALCULATING.lowercase()}"
            else -> "Total: ${EtaFormat.remaining(state.totalRemainingMs).replaceFirstChar { it.lowercase() }}"
        }
        listOfNotNull(elapsed, total).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(" · ")) }
        if (state.queuedAfter > 0) add("${state.queuedAfter} more in the queue")
    }

    fun percent(fraction: Float): String = "${(fraction.coerceIn(0f, 1f) * 100).roundToInt()}%"

    /** Shared by the notification and the app (unit-tested). */
    fun interruptedText(title: String, transcribed: Float): String =
        if (transcribed < 0.01f) {
            "The phone stopped Lectra while it was processing \"$title\". The work done so far is saved."
        } else {
            "The phone stopped Lectra after ${percent(transcribed)} of \"$title\" was transcribed. The text is saved."
        }

    fun progress(context: Context, state: JobState): Notification {
        val first = progressText(state)
        val details = progressDetails(state, System.currentTimeMillis())
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(state.title.ifBlank { "Lectra" })
            .setContentText(first)
            .setStyle(NotificationCompat.BigTextStyle().bigText((listOf(first) + details).joinToString("\n")))
            .setProgress(1000, (state.overallProgress.coerceIn(0f, 1f) * 1000).toInt(), state.stage == JobStage.STARTING)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context))
            .addAction(0, "Open Lectra", openApp(context))
            .addAction(0, "Cancel", cancelJob(context, state.jobId))
            .build()
    }

    fun showFinished(context: Context, state: JobState, sound: Boolean = false) {
        val transcript = state.results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }
        val title: String
        val text: String
        when (state.outcome) {
            JobOutcome.COMPLETED -> {
                title = if (transcript != null) "Transcript ready" else "Processing complete"
                text = state.title
            }
            JobOutcome.CANCELLED -> {
                title = "Processing cancelled"
                text = if (transcript != null) "The text transcribed so far was saved." else state.title
            }
            JobOutcome.INTERRUPTED -> {
                title = "Processing interrupted"
                text = state.message ?: "Open Lectra to resume where it stopped."
            }
            JobOutcome.FAILED, null -> {
                title = "Processing failed"
                text = listOfNotNull(state.message, transcript?.let { "The text transcribed so far was saved." }).joinToString(" ")
            }
        }
        val builder = NotificationCompat.Builder(context, if (sound) CHANNEL_RESULT_SOUND else CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSilent(!sound)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
        transcript?.contentUri?.toUri()?.let { uri ->
            builder.addAction(0, "Open TXT", openText(context, uri))
            builder.addAction(0, "Share", shareText(context, uri, transcript.fileName))
        }
        notify(context, builder.build())
    }

    /** Posted by [InterruptionReceiver] after the phone killed Lectra during a job. */
    fun showInterrupted(context: Context, checkpoint: JobCheckpoint) {
        val text = interruptedText(checkpoint.title, checkpoint.transcriptProgress) + " Tap to resume."
        notify(
            context,
            NotificationCompat.Builder(context, CHANNEL_RESULT)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Processing interrupted")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setSilent(true)
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build(),
        )
    }

    private fun notify(context: Context, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching { NotificationManagerCompat.from(context).notify(RESULT_ID, notification) }
    }

    fun cancelFinished(context: Context) = NotificationManagerCompat.from(context).cancel(RESULT_ID)

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 1,
        Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_DOWNLOADS, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelJob(context: Context, jobId: String?): PendingIntent = PendingIntent.getService(
        context, 2,
        Intent(context, ProcessingService::class.java).setAction(ProcessingService.ACTION_CANCEL)
            .putExtra(ProcessingService.EXTRA_JOB_ID, jobId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openText(context: Context, uri: Uri): PendingIntent = PendingIntent.getActivity(
        context, 3,
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/plain").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun shareText(context: Context, uri: Uri, name: String): PendingIntent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, name)
            clipData = ClipData.newRawUri(name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return PendingIntent.getActivity(
            context, 4, Intent.createChooser(send, "Share transcript"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
