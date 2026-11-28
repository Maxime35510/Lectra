package com.lectra.app.catalog

import com.lectra.app.media.MediaOutput
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogStateTest {
    private fun rec(n: Int, course: String = "_1_1", download: Availability = Availability.UNKNOWN) = BlackboardRecording(
        id = n.toString(16).padStart(32, '0'), courseId = course, courseName = "Python", title = "Lecture $n",
        date = "1 Jan", duration = "01:00:00", captions = Availability.UNAVAILABLE, authorizedDownload = download,
        sourcePath = "/ultra/courses/$course/outline/collab/launchRecordings",
    )

    @Test
    fun `first scan learns recordings, later scans mark new ones`() {
        var s = NewRecordings.applyCourses(CatalogSnapshot(), listOf(BlackboardCourse("_1_1", "Python"), BlackboardCourse("_1_1", "dup")), 100)
        assertEquals(1, s.courses.size)
        assertNull(s.recordingCount("_1_1"))
        s = NewRecordings.applyScan(s, "_1_1", listOf(rec(1), rec(2), rec(2)), 200)
        assertEquals(2, s.recordingCount("_1_1")) // duplicates removed
        assertTrue(s.newIds.isEmpty()) // nothing is NEW on the first scan
        s = NewRecordings.applyScan(s, "_1_1", listOf(rec(1), rec(2), rec(3)), 300)
        assertEquals(setOf(rec(3).id), s.newIds)
        assertEquals(1, s.newCount("_1_1"))
        assertEquals(300L, s.known[rec(3).id])
        assertEquals(200L, s.known[rec(1).id])
        assertEquals(300L, s.lastRefreshedAt)
        // Still NEW until seen, even after another scan.
        s = NewRecordings.applyScan(s, "_1_1", listOf(rec(1), rec(2), rec(3)), 400)
        assertEquals(setOf(rec(3).id), s.newIds)
        s = NewRecordings.markSeen(s, listOf(rec(3).id))
        assertTrue(s.newIds.isEmpty())
    }

    @Test
    fun `an empty read never erases recordings nor makes them NEW`() {
        var s = NewRecordings.applyScan(CatalogSnapshot(), "_1_1", emptyList(), 100)
        assertEquals(0, s.recordingCount("_1_1"))
        assertFalse(s.scannedAt.containsKey("_1_1"))
        s = NewRecordings.applyScan(s, "_1_1", listOf(rec(1), rec(2)), 200)
        assertTrue(s.newIds.isEmpty()) // still treated as the first real scan
        val before = s
        s = NewRecordings.applyScan(s, "_1_1", emptyList(), 300)
        assertEquals(before, s)
    }

    @Test
    fun `statuses come from jobs, then from what the provider offers`() {
        val r = rec(1)
        fun job(status: JobStatus, created: Long) = JobRecord(
            id = "id$created", title = "t", sourceUri = "content://x/$created", displayName = "x.mp4",
            outputs = setOf(MediaOutput.TRANSCRIPT_TXT), durationUs = 1, recordingId = r.id, status = status, createdAt = created,
            accountKey = "0123456789abcdef",
        )
        val key = "0123456789abcdef"
        assertEquals(RecordingStatus.DOWNLOAD_UNAVAILABLE, RecordingStatuses.of(r, emptyList(), key))
        assertFalse(RecordingStatuses.canQueue(r, emptyList(), key))
        val offered = rec(1, download = Availability.AVAILABLE)
        assertEquals(RecordingStatus.NOT_PROCESSED, RecordingStatuses.of(offered, emptyList(), key))
        assertTrue(RecordingStatuses.canQueue(offered, emptyList(), key))
        assertEquals(RecordingStatus.DOWNLOAD_NOT_ALLOWED, RecordingStatuses.of(rec(1, download = Availability.UNAVAILABLE), emptyList(), key))
        // Once acquisition exists, an allowed recording becomes "Not processed".
        assertEquals(RecordingStatus.NOT_PROCESSED, RecordingStatuses.of(offered, emptyList(), key, acquisitionSupported = true))
        assertTrue(RecordingStatuses.canQueue(offered, emptyList(), key, acquisitionSupported = true))
        assertEquals(RecordingStatus.QUEUED, RecordingStatuses.of(r, listOf(job(JobStatus.QUEUED, 1)), key))
        assertEquals(RecordingStatus.PROCESSING, RecordingStatuses.of(r, listOf(job(JobStatus.RUNNING, 1)), key))
        // The latest job wins.
        assertEquals(RecordingStatus.COMPLETED, RecordingStatuses.of(r, listOf(job(JobStatus.FAILED, 1), job(JobStatus.COMPLETED, 2)), key))
        assertEquals(RecordingStatus.FAILED, RecordingStatuses.of(offered, listOf(job(JobStatus.FAILED, 3)), key))
        assertTrue(RecordingStatuses.canQueue(offered, listOf(job(JobStatus.FAILED, 3)), key, acquisitionSupported = true))
        // Completed: may be processed again (New lecture asks first); in progress: never twice; not allowed: never.
        assertTrue(RecordingStatuses.canQueue(offered, listOf(job(JobStatus.COMPLETED, 5)), key))
        assertFalse(RecordingStatuses.canQueue(offered, listOf(job(JobStatus.RUNNING, 5)), key))
        assertFalse(RecordingStatuses.canQueue(rec(1, download = Availability.UNAVAILABLE), listOf(job(JobStatus.COMPLETED, 5)), key))
        // Another account's jobs never count, and an unidentified account cannot queue.
        assertEquals(RecordingStatus.DOWNLOAD_UNAVAILABLE, RecordingStatuses.of(r, listOf(job(JobStatus.COMPLETED, 4)), "fedcba9876543210"))
        assertEquals(RecordingStatus.DOWNLOAD_UNAVAILABLE, RecordingStatuses.of(r, listOf(job(JobStatus.COMPLETED, 4)), AccountKey.UNKNOWN))
        assertFalse(RecordingStatuses.canQueue(offered, emptyList(), AccountKey.UNKNOWN, acquisitionSupported = true))
    }

    @Test
    fun `an unidentified account never inherits or shares a cache`() {
        val a = NewRecordings.applyScan(CatalogSnapshot(), "_1_1", listOf(rec(1)), 1)
        var loads = 0
        val stored = { loads++; a }
        // Same account: keep what is in memory.
        assertEquals(a, AccountKey.baseSnapshot("0123456789abcdef", a, "0123456789abcdef", stored))
        // Known account, then unknown identity: start empty, never that account's cache.
        assertEquals(CatalogSnapshot(), AccountKey.baseSnapshot("0123456789abcdef", a, AccountKey.UNKNOWN, stored))
        // Unknown, then a known account: load that account's own cache.
        assertEquals(a, AccountKey.baseSnapshot(AccountKey.UNKNOWN, CatalogSnapshot(), "0123456789abcdef", stored))
        assertEquals(1, loads)
        assertFalse(AccountKey.isKnown(null))
        assertFalse(AccountKey.isKnown(AccountKey.UNKNOWN))
        assertTrue(AccountKey.isKnown("0123456789abcdef"))
    }

    @Test
    fun `accounts are separated by a hashed key`() {
        val a = AccountKey.of("Student One")
        assertEquals(16, a.length)
        assertEquals(a, AccountKey.of("  student one "))
        assertNotEquals(a, AccountKey.of("Student Two"))
        assertFalse(a.contains("student"))
        assertEquals(AccountKey.UNKNOWN, AccountKey.of(null))
        assertEquals(AccountKey.UNKNOWN, AccountKey.of(" "))
    }

    @Test
    fun `snapshot survives encoding`() {
        var s = NewRecordings.applyCourses(CatalogSnapshot(), listOf(BlackboardCourse("_1_1", "Python = \"fun\""), BlackboardCourse("_2_1", "Cyber")), 5)
        s = NewRecordings.applyScan(s, "_1_1", listOf(rec(1), rec(2, download = Availability.UNAVAILABLE)), 6)
        s = NewRecordings.applyScan(s, "_1_1", listOf(rec(1), rec(2), rec(3)), 7)
        assertEquals(s, CatalogCodec.decode(CatalogCodec.encode(s)))
        assertNull(CatalogCodec.decode(java.util.Properties()))
    }

    @Test
    fun `institution route queues only with its policy, and shows its own statuses`() {
        val key = "a".repeat(16)
        val off = rec(1, download = Availability.UNAVAILABLE)
        assertEquals(RecordingStatus.DOWNLOAD_NOT_ALLOWED, RecordingStatuses.of(off, emptyList(), key))
        assertFalse(RecordingStatuses.canQueue(off, emptyList(), key))
        val psb = com.lectra.app.acquisition.InstitutionPolicies.PSB_ACADEMY
        val unconfirmed = com.lectra.app.acquisition.InstitutionAccess(psb)
        assertEquals(RecordingStatus.CONFIRM_PERMISSION, RecordingStatuses.of(off, emptyList(), key, access = unconfirmed))
        // Confirmable in New lecture, so it may be selected and opened there.
        assertTrue(RecordingStatuses.canQueue(off, emptyList(), key, access = unconfirmed))
        val confirmed = com.lectra.app.acquisition.InstitutionAccess(psb, setOf("_1_1"), conditionsAccepted = true)
        assertEquals(RecordingStatus.REVISION_ALLOWED, RecordingStatuses.of(off, emptyList(), key, access = confirmed))
        assertTrue(RecordingStatuses.canQueue(off, emptyList(), key, access = confirmed))
        val restricted = off.copy(title = "Lecture (do not download)")
        assertEquals(RecordingStatus.RESTRICTED, RecordingStatuses.of(restricted, emptyList(), key, access = confirmed))
        assertFalse(RecordingStatuses.canQueue(restricted, emptyList(), key, access = confirmed))
        // Unknown flag: nothing assumed, even with the policy.
        assertFalse(RecordingStatuses.canQueue(rec(2), emptyList(), key, access = confirmed))
    }
}
