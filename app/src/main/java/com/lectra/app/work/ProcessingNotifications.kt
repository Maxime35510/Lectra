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
import com.lectra.app.notifications.NotificationCategory
import com.lectra.app.notifications.NotificationKeys
import com.lectra.app.notifications.NotificationRequest
import com.lectra.app.notifications.NotificationSettingsStore
import com.lectra.app.notifications.Notifier
import com.lectra.app.notifications.TargetKind
import com.lectra.app.notifications.tryPublish
import kotlin.math.roundToInt

internal inline fun postResultOnce(claim: () -> Boolean, show: () -> Unit) {
    tryPublish { if (claim()) show() }
}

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
        if (state.stage == JobStage.UPLOADING && state.bytesTotal > 0) {
            add("${MediaFormatting.bytes(state.bytesDone)} of ${MediaFormatting.bytes(state.bytesTotal)} to Google Drive")
        } else if (state.stage == JobStage.DOWNLOADING_RECORDING) {
            add(
                if (state.bytesTotal > 0) "${MediaFormatting.bytes(state.bytesDone)} of ${MediaFormatting.bytes(state.bytesTotal)} downloaded"
                else "${MediaFormatting.bytes(state.bytesDone)} downloaded",
            )
        } else if (state.stage != JobStage.UPLOADING && state.audioTotalMs > 0) {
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
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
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

    /**
     * End of a job: recorded in the Notification Center (completed, or failed
     * and needing the student), then shown by Android when its category is on
     * and notifications are allowed. The same run is never recorded twice.
     */
    suspend fun finished(context: Context, record: JobRecord, state: JobState, sound: Boolean) {
        val request = finishedRequest(record, state)
        postResultOnce(
            claim = {
                if (finishedCategory(state) != null) {
                    Notifier.post(context, request, show = false)
                } else {
                    // Waiting for Wi-Fi and cancellations follow the "Processing completed" switch.
                    NotificationSettingsStore(context).current().isOn(request.category) && Notifier.claim(context, request.key)
                }
            },
            show = { if (Notifier.canNotify(context)) showFinished(context, state, sound) },
        )
    }

    internal fun finishedRequest(record: JobRecord, state: JobState): NotificationRequest {
        val (title, text) = finishedText(state)
        return NotificationRequest(
            key = NotificationKeys.of("job", record.id, state.startedAtMs, state.outcome, state.uploadStatus),
            category = finishedCategory(state) ?: NotificationCategory.PROCESSING_COMPLETED,
            title = title,
            text = text,
            institutionId = record.institutionId,
            account = processingAccount(record),
            target = TargetKind.DOWNLOADS,
            targetRef = record.id,
        )
    }

    internal fun processingAccount(record: JobRecord): String? =
        record.accountKey ?: com.lectra.app.catalog.AccountKey.UNKNOWN.takeIf { record.institutionId != null }

    /** Notification Center category of a finished job, or null for one that needs no entry (cancelled, waiting for Wi-Fi). Unit-tested. */
    fun finishedCategory(state: JobState): com.lectra.app.notifications.NotificationCategory? {
        val upload = state.uploadStatus
        return when {
            state.driveReady -> com.lectra.app.notifications.NotificationCategory.PROCESSING_COMPLETED
            upload == JobStatus.WAITING_FOR_WIFI || upload == JobStatus.CANCELLED -> null
            upload == JobStatus.AUTH_REQUIRED || upload == JobStatus.UPLOAD_INTERRUPTED || upload == JobStatus.UPLOAD_FAILED ->
                com.lectra.app.notifications.NotificationCategory.PROCESSING_FAILED
            state.outcome == JobOutcome.COMPLETED -> com.lectra.app.notifications.NotificationCategory.PROCESSING_COMPLETED
            state.outcome == JobOutcome.CANCELLED -> null
            else -> com.lectra.app.notifications.NotificationCategory.PROCESSING_FAILED
        }
    }

    /** Title and text of the final notification (unit-tested). */
    fun finishedText(state: JobState): Pair<String, String> {
        val transcript = state.results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }
        val title: String
        val text: String
        val upload = state.uploadStatus
        when {
            state.driveReady -> {
                title = "Your lecture is ready"
                text = state.title
            }
            upload == JobStatus.WAITING_FOR_WIFI -> {
                title = "Waiting for Wi-Fi"
                text = "${state.title}: the upload starts on Wi-Fi."
            }
            upload == JobStatus.AUTH_REQUIRED -> {
                title = "Authentication required"
                text = "Open Lectra to reconnect Google Drive. ${state.title} is kept on the phone."
            }
            upload == JobStatus.UPLOAD_INTERRUPTED -> {
                title = "Upload interrupted"
                text = state.message ?: "Open Lectra to continue the upload."
            }
            upload == JobStatus.UPLOAD_FAILED -> {
                title = "Upload failed"
                text = state.message ?: "The files stay on the phone."
            }
            upload == JobStatus.CANCELLED -> {
                title = "Upload cancelled"
                text = "The files stay on the phone."
            }
            else -> when (state.outcome) {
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
        }
        return title to text
    }

    fun showFinished(context: Context, state: JobState, sound: Boolean = false) {
        val transcript = state.results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }
        val (title, text) = finishedText(state)
        val upload = state.uploadStatus
        val builder = NotificationCompat.Builder(context, if (sound) CHANNEL_RESULT_SOUND else CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSilent(!sound)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
        val link = state.driveFolderLink
        if (state.driveReady && link != null) {
            builder.addAction(0, "Open folder", PendingIntent.getActivity(
                context, 6, Intent(Intent.ACTION_VIEW, link.toUri()), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            builder.addAction(0, "Copy link", PendingIntent.getBroadcast(
                context, 7, Intent(context, CopyLinkReceiver::class.java).putExtra(CopyLinkReceiver.EXTRA_LINK, link),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            val localUri = transcript?.contentUri?.toUri()
            val jobId = state.jobId
            when {
                localUri != null -> builder.addAction(0, "Share TXT", shareText(context, localUri, transcript.fileName))
                // Only on Drive: Lectra opens the transcript (downloaded from Drive) and its share sheet.
                state.transcriptOnDrive && jobId != null -> builder.addAction(0, "Share TXT", shareFromLectra(context, jobId))
            }
        } else if (upload == null) {
            transcript?.contentUri?.toUri()?.let { uri ->
                builder.addAction(0, "Open TXT", openText(context, uri))
                builder.addAction(0, "Share", shareText(context, uri, transcript.fileName))
            }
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
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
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

    private fun shareFromLectra(context: Context, jobId: String): PendingIntent = PendingIntent.getActivity(
        context, 8,
        Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SHARE_TRANSCRIPT, jobId)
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

/** "Copy link" action of the final notification. Copies the private Drive folder link; no sharing permission changes. */
class CopyLinkReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val link = intent.getStringExtra(EXTRA_LINK)?.takeIf { it.startsWith("https://drive.google.com/") } ?: return
        context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Google Drive folder", link))
    }

    companion object {
        const val EXTRA_LINK = "com.lectra.app.extra.LINK"
    }
}
