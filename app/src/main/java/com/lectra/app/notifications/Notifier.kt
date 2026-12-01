package com.lectra.app.notifications

import android.Manifest
import android.content.ComponentName
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.lectra.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** One thing to notify. [key] identifies it for good: the same key is never notified twice. */
data class NotificationRequest(
    val key: String,
    val category: NotificationCategory,
    val title: String,
    val text: String,
    val institutionId: String? = null,
    /** Blackboard account key the notification belongs to (null: the whole institution, or not identified). */
    val account: String? = null,
    val target: TargetKind = TargetKind.HOME,
    val targetRef: String? = null,
    /** Adds a "Join class" action opening the class from Lectra. */
    val joinAction: Boolean = false,
)

/**
 * The single way Lectra posts its notifications (apart from processing
 * progress): every notification goes to the Notification Center first, is
 * deduplicated by its key, then shown by Android if the student kept its
 * category on and allowed notifications. Channels: one per category.
 */
object Notifier {
    private val _log = MutableStateFlow(NotificationLog())
    private val logLock = Mutex()

    /** The Notification Center, for the screens (updated by every change in this process). */
    val log: StateFlow<NotificationLog> = _log.asStateFlow()

    private fun file(context: Context) = NotificationCenterFile(File(context.applicationContext.filesDir, "notifications/center.json"))

    /** Blocking: the center as stored. */
    fun load(context: Context): NotificationLog = file(context).load()

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        logLock.withLock { _log.value = file(context).load().pruned(System.currentTimeMillis()) }
    }

    /**
     * Records [request] in the center and shows it, unless its key was
     * delivered before. [show] = false records it in the center only (the
     * student is already looking at Lectra, or the event needs no alert).
     * Returns true when it was new.
     */
    suspend fun post(context: Context, request: NotificationRequest, show: Boolean = true): Boolean = tryPublish {
        postChecked(context, request, show)
    } ?: false

    private suspend fun postChecked(context: Context, request: NotificationRequest, show: Boolean): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val settings = NotificationSettingsStore(app).current()
        if (!settings.isOn(request.category)) return@withContext false
        val now = System.currentTimeMillis()
        val entry = NotificationEntry(
            id = request.key,
            category = request.category,
            title = request.title.take(200),
            text = request.text.take(1000),
            createdAt = now,
            institutionId = request.institutionId,
            account = request.account,
            target = request.target,
            targetRef = request.targetRef,
            joinAction = request.joinAction,
            opensFromAndroid = show && request.category.channelId != null,
            scopeRecorded = true,
        )
        change(app) { it.add(entry, now) } ?: return@withContext false
        if (entry.opensFromAndroid) tryPublish { showAndroid(app, request, settings) }
        true
    }

    suspend fun markRead(context: Context, id: String) = tryPublish { change(context) { it.markRead(id) } }

    suspend fun claim(context: Context, id: String): Boolean = tryPublish {
        change(context) { it.claim(id, System.currentTimeMillis()) } != null
    } ?: false

    suspend fun markAllRead(context: Context, institutionId: String?, account: String?) = change(context) { it.markAllRead(institutionId, account) }

    suspend fun clear(context: Context, institutionId: String?, account: String?) = change(context) { it.clear(institutionId, account) }

    suspend fun forgetInstitution(context: Context, institutionId: String) = change(context) { it.forgetInstitution(institutionId) }

    private suspend fun change(context: Context, block: (NotificationLog) -> NotificationLog?) = withContext(Dispatchers.IO) {
        logLock.withLock { file(context).update(block)?.also { _log.value = it } }
    }

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        NotificationCategory.entries.forEach { c ->
            val id = c.channelId ?: return@forEach
            // Default importance so a reminder appears in the status bar; the sound is off unless the
            // student turns it on in Lectra (notifications are posted silent otherwise).
            manager.createNotificationChannel(
                NotificationChannel(id, c.channelName, NotificationManager.IMPORTANCE_DEFAULT).apply { description = c.label },
            )
        }
        // Used only when "Sound and vibration for class reminders" is on: sound, vibration, heads-up.
        manager.createNotificationChannel(
            NotificationChannel(REMINDER_ALERT_CHANNEL, "Class reminders with sound", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Used only when \"Sound and vibration for class reminders\" is on in Lectra's settings"
                enableVibration(true)
            },
        )
    }

    /** Channel of class reminders with sound and vibration (the silent ones keep [NotificationCategory.channelId]). */
    const val REMINDER_ALERT_CHANNEL = "class_reminders_alert"

    fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun showAndroid(context: Context, request: NotificationRequest, settings: NotificationSettings) {
        if (!canNotify(context)) return
        createChannels(context)
        val sound = request.category == NotificationCategory.UPCOMING_CLASS && settings.reminderSound
        val builder = NotificationCompat.Builder(context, if (sound) REMINDER_ALERT_CHANNEL else request.category.channelId!!)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(request.title)
            .setContentText(request.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(request.text))
            .setSilent(!sound)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setCategory(if (request.category == NotificationCategory.UPCOMING_CLASS) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openIntent(context, NotificationTap(request.key, join = false)))
        if (request.joinAction) builder.addAction(0, "Join class", openIntent(context, NotificationTap(request.key, join = true)))
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        NotificationManagerCompat.from(context).notify(request.key, 0, builder.build())
    }

    private fun openIntent(context: Context, tap: NotificationTap): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent().setComponent(ComponentName(context.packageName, NotificationTap.COMPONENT))
            .setData(tap.data().toUri())
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )
}

/** A notification failure must not change the operation that triggered it. */
internal inline fun <T> tryPublish(block: () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
