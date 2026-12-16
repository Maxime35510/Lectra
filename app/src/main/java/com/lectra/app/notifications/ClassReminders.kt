package com.lectra.app.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.store.CalendarStore
import com.lectra.app.catalog.CatalogStore
import com.lectra.app.institution.InstitutionManager
import com.lectra.app.liveclass.JoinTarget
import com.lectra.app.liveclass.LiveClasses
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

private val reminderPlanningLock = Mutex()

internal suspend fun <T> serializeReminderPlanning(planAndApply: suspend () -> T): T =
    reminderPlanningLock.withLock { planAndApply() }

/**
 * Class reminders (the role prepared as `ClassReminderScheduler` in Calendar
 * milestone 1).
 *
 * Delivery: one alarm per reminder of the next 48 hours, delivered while the
 * phone is locked and dozing. With the student's "Alarms & reminders" access
 * (`SCHEDULE_EXACT_ALARM`, asked in Settings › Notifications, revocable) it is
 * exact (`setExactAndAllowWhileIdle`); without it, an inexact
 * `setAndAllowWhileIdle` alarm, which Android may deliver up to an hour late.
 * Measured on the owner's phone (docs/PHASE_V1.md §6): a WorkManager job was
 * never run in deep Doze, and an inexact alarm gets a one-hour window. The
 * alarm carries IDs and times only.
 *
 * Planning: at start, at every calendar or settings change, after a reboot
 * or a clock change ([ReminderRescheduleReceiver]) and by a WorkManager job
 * every 12 hours. Reminders that no longer apply (class moved or removed,
 * delay changed, category off) are cancelled; a delivered reminder is never
 * planned again; a reminder that would arrive after the class started is
 * dropped.
 */
object ClassReminders {
    /** Tag of the WorkManager jobs of the first version (cancelled at the next planning). */
    private const val LEGACY_TAG = "class-reminder"
    private const val PLANNING = "class-reminder-planning"
    const val ACTION = "com.lectra.app.action.CLASS_REMINDER"

    /** Plans the reminders again. Cheap: local files only, no network. */
    suspend fun reschedule(context: Context) = withContext(Dispatchers.IO) {
        serializeReminderPlanning {
            val app = context.applicationContext
            val settings = NotificationSettingsStore(app).current()
            val calendars = calendars(app)
            val planned = if (settings.isOn(NotificationCategory.UPCOMING_CLASS)) {
                val log = Notifier.load(app)
                val now = Instant.now()
                calendars.flatMap { ReminderPlanner.plan(it, settings.reminderDelays, now) }
                    .filterNot { ReminderPlanner.wasDelivered(log, it) }
            } else {
                emptyList()
            }
            ReminderAlarms.replace(app, planned)
            // A recording check failure must not prevent class alarms from being applied.
            val work = WorkManager.getInstance(app)
            work.cancelAllWorkByTag(LEGACY_TAG)
            work.enqueueUniquePeriodicWork(
                PLANNING, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ReminderPlanningWorker>(12, TimeUnit.HOURS).build(),
            )
            RecordingChecks.reschedule(app, calendars, settings)
            planned.size
        }
    }

    /** Shows one class reminder, after checking that the class still exists at the same time. */
    suspend fun deliver(context: Context, ref: PlannedReminderRef) {
        val app = context.applicationContext
        val institution = InstitutionManager.load(app).find(ref.institutionId) ?: return
        val currentOwner = owner(app, ref.institutionId)
        if (currentOwner != ref.owner) return
        val data = store(app, ref.institutionId).load(ref.institutionId, currentOwner)
        val event = data.activeEvents.firstOrNull { it.id == ref.eventId } ?: return
        val now = Instant.now()
        val settings = NotificationSettingsStore(app).current()
        if (!ReminderPlanner.stillValid(ref, event, now, currentOwner, settings)) return
        val details = event.details
        // "Join class" only when there is something real to join: a class link or the linked Blackboard course.
        val joinable = details.delivery == Delivery.ONLINE &&
            LiveClasses.joinTarget(event, data, institution) != JoinTarget.None
        Notifier.post(
            app,
            NotificationRequest(
                key = ref.key,
                category = NotificationCategory.UPCOMING_CLASS,
                title = ReminderPlanner.title(details),
                text = ReminderPlanner.text(details, now),
                institutionId = ref.institutionId,
                account = ref.owner,
                target = TargetKind.CALENDAR_EVENT,
                targetRef = event.id,
                joinAction = joinable,
            ),
        )
    }

    /** The calendar shown for each institution: its last identified Blackboard account, else the local one. */
    internal fun calendars(context: Context): List<CalendarData> {
        val registry = InstitutionManager.load(context)
        return registry.institutions.mapNotNull { institution ->
            runCatching {
                val owner = owner(context, institution.id)
                store(context, institution.id).load(institution.id, owner)
            }.getOrNull()
        }
    }

    internal fun store(context: Context, institutionId: String) =
        CalendarStore(File(InstitutionManager.institutionDir(context, institutionId), "calendar"))

    private fun owner(context: Context, institutionId: String) =
        CatalogStore(context, institutionId).lastAccount() ?: CalendarStore.LOCAL_OWNER
}

/** The reminder alarms Lectra set, remembered so that the ones no longer planned can be cancelled. */
object ReminderAlarms {
    private val LOCK = Any()

    private fun file(context: Context) = File(context.filesDir, "notifications/alarms.txt")

    fun replace(context: Context, planned: List<PlannedReminder>) = synchronized(LOCK) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return@synchronized
        val previous = runCatching { file(context).readLines() }.getOrDefault(emptyList()).mapNotNull(::decode)
        val wanted = planned.map { it.key }.toSet()
        previous.filter { it.key !in wanted }.forEach { alarms.cancel(intent(context, it)) }
        planned.forEach { r ->
            val ref = r.ref()
            // Overdue but before the class: shown at once (the planner keeps only the latest such reminder).
            val at = maxOf(r.fireAt.toEpochMilli(), System.currentTimeMillis())
            if (exactAllowed(alarms)) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(context, ref))
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(context, ref))
            }
        }
        file(context).parentFile?.mkdirs()
        file(context).writeText(planned.joinToString("\n") { encode(it.ref()) })
    }

    /** Whether Android lets Lectra set exact alarms (Android 12+: the student's "Alarms & reminders" access). */
    fun exactAllowed(alarms: AlarmManager): Boolean = android.os.Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    private fun intent(context: Context, ref: PlannedReminderRef): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ClassReminderReceiver::class.java)
            .setAction(ClassReminders.ACTION)
            // One alarm per reminder: the key in the data makes each intent distinct (IDs only, no content).
            .setData("lectra-reminder:${ref.key}".toUri())
            .putExtra("institution", ref.institutionId)
            .putExtra("owner", ref.owner)
            .putExtra("event", ref.eventId)
            .putExtra("start", ref.startEpochSecond)
            .putExtra("delay", ref.delayMinutes),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun encode(r: PlannedReminderRef) = listOf(r.key, r.institutionId, r.owner, r.eventId, r.startEpochSecond, r.delayMinutes).joinToString("|")

    private fun decode(line: String): PlannedReminderRef? {
        val p = line.split('|')
        if (p.size !in 5..6 || !p[0].matches(Regex("[0-9a-f]{24}"))) return null
        // Legacy rows are read so their alarms can still be cancelled.
        return PlannedReminderRef(p[0], p[1], p[2], p[3], p[4].toLongOrNull() ?: return null, p.getOrNull(5)?.toIntOrNull() ?: 0)
    }
}

/** Receives a reminder alarm (not exported: only Lectra's own PendingIntents reach it). */
class ClassReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ClassReminders.ACTION) return
        val key = intent.data?.schemeSpecificPart?.takeIf { it.matches(Regex("[0-9a-f]{24}")) } ?: return
        val ref = PlannedReminderRef(
            key = key,
            institutionId = intent.getStringExtra("institution") ?: return,
            owner = intent.getStringExtra("owner") ?: return,
            eventId = intent.getStringExtra("event") ?: return,
            startEpochSecond = intent.getLongExtra("start", 0),
            delayMinutes = intent.getIntExtra("delay", 0),
        )
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                tryPublish { ClassReminders.deliver(context, ref) }
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Plans the reminders again after a reboot (alarms do not survive it), an
 * update of Lectra, or a change of the clock or time zone. These are
 * system broadcasts that only Android can send.
 */
class ReminderRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { ClassReminders.reschedule(context) }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            // The student granted or withdrew "Alarms & reminders": exact or inexact from now on.
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}

/** Plans the next 48 hours of reminders again (twice a day), so they follow the calendar and the clock. */
class ReminderPlanningWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ClassReminders.reschedule(applicationContext)
        return Result.success()
    }
}
