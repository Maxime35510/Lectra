package com.lectra.app.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.lectra.app.media.MediaPipeline
import com.lectra.app.notifications.tryPublish

/**
 * Tells the user when the phone killed Lectra in the middle of a job.
 *
 * A killed process cannot post anything, and its foreground notification
 * disappears with it (measured on the owner's HONOR phone: the memory manager
 * killed Lectra's foreground service twice during a 2-hour transcription).
 * While a job runs, the service keeps pushing back an inexact alarm. If the
 * process dies, the alarm is no longer pushed back and fires a few minutes
 * later in a new process. The receiver then finds the saved checkpoint and
 * posts "Processing interrupted · tap to resume". It never restarts the work
 * by itself: resuming always comes from the user.
 *
 * No permission is needed: the alarm is inexact (`setAndAllowWhileIdle`).
 */
object InterruptionWatchdog {
    const val DELAY_MS = 3 * 60 * 1000L
    const val HEARTBEAT_MS = 60 * 1000L

    fun arm(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + DELAY_MS, intent(context))
        }
    }

    fun disarm(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(intent(context))
    }

    private fun intent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 5,
        Intent(context, InterruptionReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class InterruptionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // A job still running in this process keeps re-arming the alarm itself.
        if (ProcessingJobs.state.value.running) return
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                val checkpoint = runCatching { MediaPipeline(app).resumableJobs().firstOrNull() }.getOrNull()
                if (checkpoint != null) {
                    // Recorded in the Notification Center once per job and checkpoint, shown when allowed.
                    kotlinx.coroutines.runBlocking {
                        val record = tryPublish { JobRepository.get(app).get(checkpoint.jobId) } ?: return@runBlocking
                        postResultOnce(
                            claim = {
                                com.lectra.app.notifications.Notifier.post(
                                    app,
                                    com.lectra.app.notifications.NotificationRequest(
                                        key = com.lectra.app.notifications.NotificationKeys.of("interrupted", checkpoint.jobId, checkpoint.transcriptNextSample, checkpoint.completed),
                                        category = com.lectra.app.notifications.NotificationCategory.PROCESSING_FAILED,
                                        title = "Processing interrupted",
                                        text = ProcessingNotifications.interruptedText(checkpoint.title, checkpoint.transcriptProgress),
                                        institutionId = record.institutionId,
                                        account = ProcessingNotifications.processingAccount(record),
                                        target = com.lectra.app.notifications.TargetKind.DOWNLOADS,
                                        targetRef = record.id,
                                    ),
                                    show = false,
                                )
                            },
                            show = {
                                if (ProcessingService.canNotify(app)) {
                                    ProcessingNotifications.createChannels(app)
                                    ProcessingNotifications.showInterrupted(app, checkpoint)
                                }
                            },
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}
