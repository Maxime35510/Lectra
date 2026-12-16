package com.lectra.app.notifications

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkQuery
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.catalog.CatalogStore
import com.lectra.app.catalog.OffscreenModuleRead
import com.lectra.app.institution.InstitutionManager
import com.lectra.app.web.WebSessions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** One background check of a module for new recordings. */
data class PlannedRecordingCheck(val institutionId: String, val account: String, val courseId: String, val at: Instant) {
    val key get() = NotificationKeys.of("recording-check", institutionId, account, courseId, at.epochSecond)

    fun inputData() = workDataOf("institution" to institutionId, "account" to account, "course" to courseId, "at" to at.toEpochMilli())
}

/**
 * When to look for a new recording (pure, unit-tested): recordings appear on
 * Blackboard after a class, so a module the student linked is read
 * [AFTER_CLASS] after each of its classes ends, once per class. No periodic
 * polling, nothing for modules that are not linked, nothing older than a day.
 */
object RecordingCheckPlanner {
    val AFTER_CLASS: List<Duration> = listOf(Duration.ofMinutes(90), Duration.ofHours(6))
    val MAX_LATENESS: Duration = Duration.ofHours(24)

    fun plan(data: CalendarData, now: Instant, horizon: Duration = Duration.ofHours(48)): List<PlannedRecordingCheck> =
        data.activeEvents.asSequence().mapNotNull { event ->
            // Only a course the student linked themself (a suggestion is never enough for background reads).
            val courseId = data.courseIdFor(event)?.takeIf(::validCourse) ?: return@mapNotNull null
            val end = (event.details.endsAt ?: event.details.startsAt?.plusHours(1))?.toInstant() ?: return@mapNotNull null
            courseId to end
        }.flatMap { (courseId, end) ->
            AFTER_CLASS.asSequence().map { after ->
                PlannedRecordingCheck(data.institutionId, data.owner, courseId, end.plus(after))
            }
        }.filter { !it.at.isBefore(now.minus(MAX_LATENESS)) && it.at.isBefore(now.plus(horizon)) }
            .distinctBy { it.key }.sortedBy { it.at }.toList()

    /** IDs of [observed] recordings that are new for a module already read before ([known] IDs); none for a module never read. */
    fun newIds(observed: List<String>, known: Set<String>, moduleReadBefore: Boolean): List<String> =
        if (!moduleReadBefore) emptyList() else observed.distinct().filter { it !in known }

    fun validCourse(id: String) = id.matches(Regex("_[0-9]{1,12}_1"))

    fun canRun(check: PlannedRecordingCheck, calendar: CalendarData, currentAccount: String?, now: Instant): Boolean =
        check.account == currentAccount && !check.at.isAfter(now) && plan(calendar, now).any { it == check }
}

object RecordingChecks {
    private const val TAG = "recording-check"
    private const val KEY_TAG_PREFIX = "rc:"

    /** Plans the checks of the next 48 hours (called with the reminders' planning). */
    fun reschedule(context: Context, calendars: List<CalendarData>, settings: NotificationSettings) {
        val work = WorkManager.getInstance(context)
        val now = Instant.now()
        val planned = if (settings.isOn(NotificationCategory.NEW_RECORDING)) {
            calendars.filter { it.owner.matches(ACCOUNT) }.flatMap { RecordingCheckPlanner.plan(it, now) }
        } else emptyList()
        val wanted = planned.map { it.key }.toSet()
        val existing = work.getWorkInfos(WorkQuery.fromTags(TAG)).get()
        val claimed = mutableSetOf<String>()
        existing.forEach { info ->
            val key = info.tags.firstOrNull { it.startsWith(KEY_TAG_PREFIX) }?.removePrefix(KEY_TAG_PREFIX) ?: return@forEach
            if (info.state != androidx.work.WorkInfo.State.CANCELLED) claimed.add(key)
            if (key !in wanted && !info.state.isFinished) work.cancelUniqueWork("recording-check-$key")
        }
        planned.filterNot { it.key in claimed }.forEach { c ->
            val request = OneTimeWorkRequestBuilder<RecordingCheckWorker>()
                .setInitialDelay(Duration.between(Instant.now(), c.at).toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS)
                // Battery and data: only on a network and not when the battery is low.
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build())
                .addTag(TAG)
                .addTag(KEY_TAG_PREFIX + c.key)
                .keepResultsForAtLeast(RecordingCheckPlanner.MAX_LATENESS.toHours(), TimeUnit.HOURS)
                .setInputData(c.inputData())
                .build()
            work.enqueueUniqueWork("recording-check-${c.key}", ExistingWorkPolicy.KEEP, request)
        }
    }

    internal val ACCOUNT = Regex("[0-9a-f]{16}")
}

/**
 * Reads one linked module off-screen, in the student's session, and notifies
 * the recordings Lectra has never seen in it. The catalog itself is not
 * written (Courses marks them NEW at its next read); a recording is never
 * notified twice. An expired session is reported once a day in the
 * Notification Center, never retried in a loop.
 */
class RecordingCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val institutionId = inputData.getString("institution") ?: return debugSkip("no institution")
        val courseId = inputData.getString("course")?.takeIf(RecordingCheckPlanner::validCourse) ?: return debugSkip("no course")
        val account = inputData.getString("account")?.takeIf(RecordingChecks.ACCOUNT::matches) ?: return debugSkip("no identified account")
        val scheduled = inputData.getLong("at", Long.MIN_VALUE)
        val debugManual = com.lectra.app.BuildConfig.DEBUG && inputData.getBoolean("debugManual", false)
        val check = PlannedRecordingCheck(institutionId, account, courseId, Instant.ofEpochMilli(scheduled))
        if (!NotificationSettingsStore(app).current().isOn(NotificationCategory.NEW_RECORDING)) return debugSkip("category off")
        val institution = InstitutionManager.load(app).find(institutionId) ?: return debugSkip("institution removed")
        suspend fun stillCurrent(): Boolean = withContext(Dispatchers.IO) {
            val store = CatalogStore(app, institutionId)
            val current = store.lastAccount()
            current == account && InstitutionManager.load(app).find(institutionId)?.learnHost == institution.learnHost &&
                (debugManual || RecordingCheckPlanner.canRun(check, ClassReminders.store(app, institutionId).load(institutionId, account), current, Instant.now()))
        }
        if (!stillCurrent()) return debugSkip("outdated check")
        val snapshot = withContext(Dispatchers.IO) { CatalogStore(app, institutionId).load(account) }
        // Signed out (no session cookie in the institution's profile): nothing to read, nothing to report.
        val stored = withContext(Dispatchers.Main) { WebSessions.hasStoredSession(institution, InstitutionManager.load(app).sharedSessionOwner) }
        if (!stored) return debugSkip("no stored session")
        val courseName = snapshot.courses.firstOrNull { it.id == courseId }?.name ?: return debugSkip("course not in catalog")
        val result = OffscreenModuleRead.read(app, institution, courseId, courseName, account)
        if (!stillCurrent()) return debugSkip("outdated result")
        if (com.lectra.app.BuildConfig.DEBUG) {
            // Debug builds only: the result's kind and counts, never IDs, titles or addresses.
            val counts = (result as? OffscreenModuleRead.Result.Recordings)?.let { r ->
                " recordings=${r.recordings.size} new=${RecordingCheckPlanner.newIds(r.recordings.map { it.id }, snapshot.known.keys, snapshot.scannedAt.containsKey(courseId)).size}"
            }.orEmpty()
            debugNote(app, "recording check: ${result.javaClass.simpleName}$counts")
            if (debugManual && inputData.getBoolean("debugReportOnly", false)) return Result.success()
        }
        when (result) {
            is OffscreenModuleRead.Result.Recordings -> {
                val fresh = RecordingCheckPlanner.newIds(result.recordings.map { it.id }, snapshot.known.keys, snapshot.scannedAt.containsKey(courseId))
                result.recordings.filter { it.id in fresh }.forEach { NewRecordingNotices.post(app, institutionId, account, it, show = true) }
            }
            OffscreenModuleRead.Result.SignedOut -> Notifier.post(
                app,
                NotificationRequest(
                    key = NotificationKeys.of("signed-out", institutionId, account, LocalDate.now()),
                    category = NotificationCategory.NEW_RECORDING,
                    title = "Blackboard session expired",
                    text = "Sign in to Blackboard in Lectra so it can look for new recordings. Blackboard ends a session after about 3 hours without activity.",
                    institutionId = institutionId,
                    account = account,
                    target = TargetKind.SIGN_IN,
                ),
                show = false,
            )
            // No answer (slow page, network): not retried; the next class plans another check.
            OffscreenModuleRead.Result.NoAnswer, OffscreenModuleRead.Result.AccountMismatch, OffscreenModuleRead.Result.AccountVerified -> Unit
        }
        return Result.success()
    }

    /** Debug builds only: why a check did nothing (no content). */
    private fun debugSkip(reason: String): Result {
        if (com.lectra.app.BuildConfig.DEBUG) debugNote(applicationContext, "recording check skipped: $reason")
        return Result.success()
    }

    /** Debug builds only: logcat, and the app's private `files/debug_recording_check_result` (some phones filter app logs). */
    private fun debugNote(context: Context, line: String) {
        android.util.Log.i("LectraCheck", line)
        runCatching { java.io.File(context.filesDir, "debug_recording_check_result").appendText("${java.time.Instant.now()} $line" + System.lineSeparator()) }
    }
}
