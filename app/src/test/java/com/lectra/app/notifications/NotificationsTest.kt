package com.lectra.app.notifications

import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventDetails
import com.lectra.app.calendar.model.EventKind
import com.lectra.app.calendar.model.EventStatus
import com.lectra.app.work.JobOutcome
import com.lectra.app.work.JobState
import com.lectra.app.work.JobStatus
import com.lectra.app.work.ProcessingNotifications
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Notification Center, deduplication, reminder planning and processing categories. Fictitious data only. */
class NotificationsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val sg = ZoneId.of("Asia/Singapore")

    private fun entry(id: String, at: Long, institution: String? = "psb-academy", category: NotificationCategory = NotificationCategory.UPCOMING_CLASS) =
        NotificationEntry(NotificationKeys.of(id), category, "Title $id", "Text", at, institutionId = institution)

    // --- Center and deduplication -----------------------------------------------------------

    @Test
    fun theSameKeyIsNeverAddedTwiceEvenAfterClearing() {
        val now = 1_000_000L
        val log = NotificationLog().add(entry("a", now), now)!!
        assertNull("duplicate", log.add(entry("a", now + 5), now + 5))
        val cleared = log.clear("psb-academy")
        assertTrue(cleared.entries.isEmpty())
        assertNull("cleared, still delivered", cleared.add(entry("a", now + 10), now + 10))
        assertTrue(cleared.wasDelivered(NotificationKeys.of("a")))
    }

    @Test
    fun unreadCountsFollowTheInstitutionAndReadMarks() {
        val now = 1_000_000L
        var log = NotificationLog()
        log = log.add(entry("a", now), now)!!
        log = log.add(entry("b", now + 1, institution = "i-0000000000000001"), now + 1)!!
        log = log.add(entry("c", now + 2, institution = null, category = NotificationCategory.PROCESSING_COMPLETED), now + 2)!!
        assertEquals(2, log.unreadCount("psb-academy"))
        assertEquals(listOf("Title c", "Title a"), log.visible("psb-academy").map { it.title })
        log = log.markRead(NotificationKeys.of("a"))
        assertEquals(1, log.unreadCount("psb-academy"))
        log = log.markAllRead("psb-academy")
        assertEquals(0, log.unreadCount("psb-academy"))
        assertEquals("another institution is untouched", 1, log.unreadCount("i-0000000000000001"))
        assertEquals(1, log.forgetInstitution("i-0000000000000001").entries.count { it.institutionId == null })
    }

    @Test
    fun entriesAreIsolatedByInstitutionAndAccount() {
        val now = 1_000_000L
        var log = NotificationLog()
        log = log.add(entry("mine", now).copy(account = "aaaa1111"), now)!!
        log = log.add(entry("other", now + 1).copy(account = "bbbb2222"), now + 1)!!
        log = log.add(entry("institution", now + 2), now + 2)!!
        log = log.add(entry("elsewhere", now + 3, institution = "i-0000000000000001").copy(account = "aaaa1111"), now + 3)!!
        assertEquals(listOf("Title institution", "Title mine"), log.visible("psb-academy", "aaaa1111").map { it.title })
        assertEquals(listOf("Title institution", "Title other"), log.visible("psb-academy", "bbbb2222").map { it.title })
        assertEquals(2, log.unreadCount("psb-academy", "aaaa1111"))
        // Clearing and marking as read touch the current account only.
        val cleared = log.clear("psb-academy", "aaaa1111")
        assertEquals(listOf("Title other"), cleared.visible("psb-academy", "bbbb2222").map { it.title })
        assertEquals(1, log.markAllRead("psb-academy", "aaaa1111").unreadCount("psb-academy", "bbbb2222"))
        // The account survives storage; a malformed one is refused.
        val json = NotificationCodec.encode(log)
        assertEquals(log, NotificationCodec.decode(JSONObject(json.toString())))
        json.getJSONArray("entries").getJSONObject(0).put("account", "../x")
        assertEquals(3, NotificationCodec.decode(json).entries.size)
        // The same recording seen by two accounts gives two keys.
        assertNotEquals(NewRecordingNotices.key("psb-academy", "aaaa1111", "r1"), NewRecordingNotices.key("psb-academy", "bbbb2222", "r1"))
    }

    @Test
    fun oldEntriesAndKeysArePrunedAndTheListIsBounded() {
        var log = NotificationLog()
        val day = 24L * 60 * 60 * 1000
        log = log.add(entry("old", 0), 0)!!
        val now = 61 * day
        log = log.add(entry("new", now), now)!!
        assertEquals(listOf("Title new"), log.entries.map { it.title })
        assertFalse(log.wasDelivered(NotificationKeys.of("old")))
        repeat(250) { log = log.add(entry("n$it", now + it), now + it)!! }
        assertEquals(NotificationLog.MAX_ENTRIES, log.entries.size)
    }

    @Test
    fun codecRoundTripAndTamperedFiles() {
        val now = 5_000L
        val log = NotificationLog().add(entry("a", now).copy(target = TargetKind.CALENDAR_EVENT, targetRef = "ev-0123"), now)!!
        assertEquals(log, NotificationCodec.decode(JSONObject(NotificationCodec.encode(log).toString())))
        val bad = NotificationCodec.encode(log)
        bad.getJSONArray("entries").getJSONObject(0).put("targetRef", "https://evil.example/x")
        assertNull("a URL is never a target", NotificationCodec.decode(bad).entries.single().targetRef)
        bad.getJSONArray("entries").getJSONObject(0).put("id", "not-a-key")
        assertTrue(NotificationCodec.decode(bad).entries.isEmpty())
        assertTrue(NotificationCodec.decode(JSONObject("{\"schema\":9}")).entries.isEmpty())
    }

    @Test
    fun concurrentPostsOfTheSameKeyProduceOneEntry() {
        val file = NotificationCenterFile(File(folder.root, "notifications/center.json"))
        val pool = Executors.newFixedThreadPool(8)
        val added = java.util.concurrent.atomic.AtomicInteger()
        repeat(64) { i ->
            pool.execute {
                val key = if (i % 2 == 0) "same" else "other$i"
                if (file.update { it.add(entry(key, i.toLong()), i.toLong()) } != null) added.incrementAndGet()
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertEquals(33, added.get())
        assertEquals(33, file.load().entries.size)
    }

    @Test
    fun keysAreStableOpaqueAndAndroidIdsAvoidProcessingIds() {
        val k = NotificationKeys.of("reminder", "psb-academy", "ev-1", 123L, 15)
        assertEquals(k, NotificationKeys.of("reminder", "psb-academy", "ev-1", 123L, 15))
        assertNotEquals(k, NotificationKeys.of("reminder", "psb-academy", "ev-1", 124L, 15))
        assertTrue(k.matches(Regex("[0-9a-f]{24}")))
        repeat(1000) { assertTrue(NotificationKeys.androidId(NotificationKeys.of(it)) >= 10_000) }
    }

    // --- Reminder planning --------------------------------------------------------------------

    private fun event(id: String, date: String, start: String?, status: EventStatus = EventStatus.ACTIVE) = CalendarEvent(
        id = id, key = id, series = "s",
        source = EventDetails(LocalDate.parse(date), start?.let(LocalTime::parse), start?.let { LocalTime.parse(it).plusHours(3) }, sg, "Example $id", EventKind.LECTURE, delivery = Delivery.ONLINE, location = "Room 1"),
        status = status, firstRevision = "r1", lastChangedRevision = "r1",
    )

    private fun at(date: String, time: String) = ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), sg).toInstant()

    private val data = CalendarData(
        "psb-academy", "local",
        events = listOf(
            event("a", "2026-12-01", "09:00"),
            event("b", "2026-12-01", "15:30"),
            event("c", "2026-12-01", null),
            event("d", "2026-12-02", "09:00", EventStatus.REMOVED),
            event("e", "2026-12-05", "09:00"),
        ),
    )

    @Test
    fun plansTheNext48HoursOnly() {
        val plan = ReminderPlanner.plan(data, setOf(15, 60), at("2026-12-01", "06:00"))
        assertEquals(listOf("a" to 60, "a" to 15, "b" to 60, "b" to 15), plan.map { it.eventId to it.delayMinutes })
        assertEquals(at("2026-12-01", "08:00"), plan.first().fireAt)
        assertTrue(ReminderPlanner.plan(data, emptySet(), at("2026-12-01", "06:00")).isEmpty())
    }

    @Test
    fun anOverdueReminderIsKeptOnceWhileTheClassHasNotStarted() {
        // 8:50: both reminders of class a are overdue; only the latest (15 min) is kept, shown at once.
        val plan = ReminderPlanner.plan(data, setOf(15, 60), at("2026-12-01", "08:50"))
        assertEquals(listOf("a" to 15, "b" to 60, "b" to 15), plan.map { it.eventId to it.delayMinutes })
        // After the start, nothing for a.
        assertTrue(ReminderPlanner.plan(data, setOf(15), at("2026-12-01", "09:00")).none { it.eventId == "a" })
    }

    @Test
    fun aMovedClassGetsANewKeyAndAnOldJobIsDropped() {
        val before = ReminderPlanner.plan(data, setOf(15), at("2026-12-01", "06:00")).first { it.eventId == "b" }
        val moved = data.copy(events = data.events.map { if (it.id == "b") event("b", "2026-12-01", "16:00") else it })
        val after = ReminderPlanner.plan(moved, setOf(15), at("2026-12-01", "06:00")).first { it.eventId == "b" }
        assertNotEquals(before.key, after.key)
        val ref = PlannedReminderRef(before.key, "psb-academy", "local", "b", before.startsAt.epochSecond)
        assertFalse("the class moved", ReminderPlanner.stillValid(ref, moved.events.first { it.id == "b" }, at("2026-12-01", "15:20")))
        assertTrue(ReminderPlanner.stillValid(ref, data.events.first { it.id == "b" }, at("2026-12-01", "15:20")))
        assertFalse("late job after the start", ReminderPlanner.stillValid(ref, data.events.first { it.id == "b" }, at("2026-12-01", "15:31")))
        assertFalse("removed class", ReminderPlanner.stillValid(ref, null, at("2026-12-01", "15:20")))
    }

    @Test
    fun reminderTextUsesTheClassZone() {
        val b = data.events.first { it.id == "b" }.details
        assertEquals("Starts at 3:30 PM (in 15 min) · Online", ReminderPlanner.text(b, at("2026-12-01", "15:15"), phoneZone = sg))
        assertEquals("Starts at 3:30 PM Asia/Singapore (in 1 h) · Online", ReminderPlanner.text(b, at("2026-12-01", "14:30"), phoneZone = ZoneId.of("Europe/Paris")))
        assertEquals("Starts at 3:30 PM (in 1 h 5 min) · Online", ReminderPlanner.text(b, at("2026-12-01", "14:25"), phoneZone = sg))
    }

    @Test
    fun reminderDelaysAreBounded() {
        assertEquals(setOf(5, 10, 15), ReminderDelays.valid(setOf(15, 10, 5, 60, 7, -1)))
        assertEquals("1 h", ReminderDelays.label(60))
        assertEquals("30 min", ReminderDelays.label(30))
    }

    // --- Processing results ------------------------------------------------------------------

    @Test
    fun processingResultsAreCompletedOrFailed() {
        val base = JobState(jobId = "j", title = "Lecture", startedAtMs = 1)
        assertEquals(NotificationCategory.PROCESSING_COMPLETED, ProcessingNotifications.finishedCategory(base.copy(outcome = JobOutcome.COMPLETED)))
        assertEquals(NotificationCategory.PROCESSING_COMPLETED, ProcessingNotifications.finishedCategory(base.copy(driveReady = true)))
        assertEquals(NotificationCategory.PROCESSING_FAILED, ProcessingNotifications.finishedCategory(base.copy(outcome = JobOutcome.FAILED)))
        assertEquals(NotificationCategory.PROCESSING_FAILED, ProcessingNotifications.finishedCategory(base.copy(outcome = JobOutcome.INTERRUPTED)))
        assertEquals(NotificationCategory.PROCESSING_FAILED, ProcessingNotifications.finishedCategory(base.copy(outcome = JobOutcome.COMPLETED, uploadStatus = JobStatus.AUTH_REQUIRED)))
        assertNull(ProcessingNotifications.finishedCategory(base.copy(outcome = JobOutcome.CANCELLED)))
        assertNull(ProcessingNotifications.finishedCategory(base.copy(outcome = JobOutcome.COMPLETED, uploadStatus = JobStatus.WAITING_FOR_WIFI)))
        assertEquals("Processing failed" to "Disk full", ProcessingNotifications.finishedText(base.copy(outcome = JobOutcome.FAILED, message = "Disk full")))
    }

    @Test
    fun categoriesAreSwitchedIndependently() {
        val s = NotificationSettings(disabled = setOf(NotificationCategory.NEW_RECORDING))
        assertFalse(s.isOn(NotificationCategory.NEW_RECORDING))
        assertTrue(s.isOn(NotificationCategory.UPCOMING_CLASS))
        NotificationCategory.entries.forEach { assertEquals(it, NotificationCategory.byName(it.name)) }
        // Every category except processing results (existing channels) has its own channel.
        assertEquals(3, NotificationCategory.entries.mapNotNull { it.channelId }.toSet().size)
        assertFalse(Notifier.REMINDER_ALERT_CHANNEL in NotificationCategory.entries.mapNotNull { it.channelId })
        // Categories without a reliable source are not offered at all (no "Coming soon").
        assertNull(NotificationCategory.byName("CLASS_AVAILABLE"))
        assertNull(NotificationCategory.byName("NEW_ANNOUNCEMENT"))
    }

    // --- Background checks for new recordings ------------------------------------------------

    @Test
    fun recordingChecksFollowLinkedClassesOnly() {
        val linked = data.withModuleLink(com.lectra.app.calendar.model.ModuleLink("M1", courseId = "_101_1"))
            .let { d -> d.copy(events = d.events.map { if (it.id == "b") it.copy(source = it.source.copy(moduleCode = "M1")) else it }) }
        val plan = RecordingCheckPlanner.plan(linked, at("2026-12-01", "06:00"))
        // Class b ends at 18:30: checks at 20:00 and 00:30; class a has no linked module.
        assertEquals(listOf(at("2026-12-01", "20:00"), at("2026-12-02", "00:30")), plan.map { it.at })
        assertTrue(plan.all { it.courseId == "_101_1" })
        assertTrue("nothing without a link", RecordingCheckPlanner.plan(data, at("2026-12-01", "06:00")).isEmpty())
        // Past checks are not planned again.
        assertEquals(1, RecordingCheckPlanner.plan(linked, at("2026-12-01", "21:00")).size)
    }

    @Test
    fun onlyUnknownRecordingsOfAModuleReadBeforeAreNew() {
        assertEquals(listOf("c"), RecordingCheckPlanner.newIds(listOf("a", "b", "c", "c"), setOf("a", "b"), moduleReadBefore = true))
        assertTrue("first read only learns", RecordingCheckPlanner.newIds(listOf("a", "b"), emptySet(), moduleReadBefore = false).isEmpty())
    }
}
