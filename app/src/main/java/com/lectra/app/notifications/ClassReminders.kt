package com.lectra.app.notifications

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.store.CalendarStore
import com.lectra.app.catalog.CatalogStore
import com.lectra.app.institution.InstitutionManager
import com.lectra.app.liveclass.JoinTarget
import com.lectra.app.liveclass.LiveClasses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Class reminders with WorkManager (the role prepared as `ClassReminderScheduler` in Calendar milestone 1).
 * One unique one-time job per reminder of the next 48 hours, with IDs and
 * times only in its data; a daily planning job (and every calendar or
 * settings change) plans again and cancels reminders that no longer apply.
 * WorkManager keeps the jobs across reboots. No exact alarm: Android may run
 * a reminder a few minutes late when the phone is idle (measured, see
 * docs/PHASE_V1.md), and a reminder that would arrive after the class
 * started is dropped.
 */
object ClassReminders {
    private const val TAG = "class-reminder"
    private const val KEY_TAG_PREFIX = "rk:"
    private const val PLANNING = "class-reminder-planning"

    /** Plans the reminders again. Cheap: local files only, no network. */
    suspend fun reschedule(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val work = WorkManager.getInstance(app)
        val settings = NotificationSettingsStore(app).current()
        val calendars = calendars(app)
        // Checks for new recordings after each linked class are planned with the reminders.
        RecordingChecks.reschedule(app, calendars, settings)
        val planned = if (settings.isOn(NotificationCategory.UPCOMING_CLASS)) {
            val log = Notifier.load(app)
            // A reminder already delivered is never planned again.
            calendars.flatMap { ReminderPlanner.plan(it, settings.reminderDelays, Instant.now()) }.filterNot { log.wasDelivered(it.key) }
        } else {
            emptyList()
        }
        val wanted = planned.associateBy { it.key }
        // Cancel what is no longer planned (class moved or removed, delay changed, category off).
        work.getWorkInfos(WorkQuery.fromTags(TAG)).get().forEach { info ->
            val key = info.tags.firstOrNull { it.startsWith(KEY_TAG_PREFIX) }?.removePrefix(KEY_TAG_PREFIX) ?: return@forEach
            if (key !in wanted && !info.state.isFinished) work.cancelUniqueWork(uniqueName(key))
        }
        planned.forEach { r ->
            val delay = Duration.between(Instant.now(), r.fireAt).toMillis().coerceAtLeast(0)
            val request = OneTimeWorkRequestBuilder<ClassReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .addTag(TAG)
                .addTag(KEY_TAG_PREFIX + r.key)
                .setInputData(
                    workDataOf(
                        "key" to r.key, "institution" to r.institutionId, "owner" to r.owner,
                        "event" to r.eventId, "start" to r.startsAt.epochSecond,
                    ),
                )
                .build()
            // KEEP: a pending reminder is left as it is; a delivered one is never shown again (Notification Center keys).
            work.enqueueUniqueWork(uniqueName(r.key), ExistingWorkPolicy.KEEP, request)
        }
        work.enqueueUniquePeriodicWork(
            PLANNING, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderPlanningWorker>(12, TimeUnit.HOURS).build(),
        )
        planned.size
    }

    private fun uniqueName(key: String) = "reminder-$key"

    /** The calendar shown for each institution: its last identified Blackboard account, else the local one. */
    internal fun calendars(context: Context): List<CalendarData> {
        val registry = InstitutionManager.load(context)
        return registry.institutions.mapNotNull { institution ->
            runCatching {
                val owner = CatalogStore(context, institution.id).lastAccount() ?: CalendarStore.LOCAL_OWNER
                store(context, institution.id).load(institution.id, owner)
            }.getOrNull()
        }
    }

    internal fun store(context: Context, institutionId: String) =
        CalendarStore(File(InstitutionManager.institutionDir(context, institutionId), "calendar"))
}

/** Shows one class reminder, after checking that the class still exists at the same time. */
class ClassReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ref = PlannedReminderRef(
            key = inputData.getString("key") ?: return Result.success(),
            institutionId = inputData.getString("institution") ?: return Result.success(),
            owner = inputData.getString("owner") ?: return Result.success(),
            eventId = inputData.getString("event") ?: return Result.success(),
            startEpochSecond = inputData.getLong("start", 0),
        )
        val app = applicationContext
        val (data, event) = withContext(Dispatchers.IO) {
            val registry = InstitutionManager.load(app)
            if (registry.find(ref.institutionId) == null) return@withContext null to null
            val data = runCatching { ClassReminders.store(app, ref.institutionId).load(ref.institutionId, ref.owner) }.getOrNull()
            data to data?.activeEvents?.firstOrNull { it.id == ref.eventId }
        }
        val now = Instant.now()
        if (data == null || !ReminderPlanner.stillValid(ref, event, now)) return Result.success()
        val details = event!!.details
        val institution = InstitutionManager.load(app).find(ref.institutionId)
        // "Join class" only when there is something real to join: a class link or the linked Blackboard course.
        val joinable = details.delivery == Delivery.ONLINE && institution != null &&
            LiveClasses.joinTarget(event, data, institution) != JoinTarget.None
        Notifier.post(
            app,
            NotificationRequest(
                key = ref.key,
                category = NotificationCategory.UPCOMING_CLASS,
                title = ReminderPlanner.title(details),
                text = ReminderPlanner.text(details, now),
                institutionId = ref.institutionId,
                target = TargetKind.CALENDAR_EVENT,
                targetRef = event.id,
                joinAction = joinable,
            ),
        )
        return Result.success()
    }
}

/** Plans the next 48 hours of reminders again (twice a day), so they follow the calendar and the clock. */
class ReminderPlanningWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ClassReminders.reschedule(applicationContext)
        return Result.success()
    }
}
