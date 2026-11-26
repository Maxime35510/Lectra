package com.lectra.app.work

import com.lectra.app.catalog.RecordingAccess
import com.lectra.app.media.MediaOutput
import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.util.FileNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase7RulesTest {
    private val outputs = setOf(MediaOutput.TRANSCRIPT_TXT)

    private fun job(
        id: Int,
        status: JobStatus,
        fingerprint: String? = "file:aa",
        results: List<JobOutputRef> = emptyList(),
        recordingId: String? = null,
        accountKey: String? = null,
    ) = JobRecord(
        id = id.toString().padStart(36, '0'), title = "t", sourceUri = "content://x/$id", displayName = "x.mp4",
        outputs = outputs, durationUs = 1, status = status, createdAt = id.toLong(), finishedAt = id.toLong(),
        fingerprint = fingerprint, results = results, recordingId = recordingId, accountKey = accountKey,
    )

    private fun txt(partial: Boolean = false) = JobOutputRef(MediaOutput.TRANSCRIPT_TXT, "x_transcript.txt", 10, "content://out", partial)

    @Test
    fun `a source already waiting or running cannot be added again`() {
        for (status in listOf(JobStatus.QUEUED, JobStatus.RUNNING, JobStatus.INTERRUPTED, JobStatus.UPLOADING, JobStatus.WAITING_FOR_WIFI)) {
            val found = DuplicateCheck.find(listOf(job(1, status)), "file:aa", outputs)
            assertTrue("$status", found is DuplicateCheck.Result.InProgress)
        }
    }

    @Test
    fun `a completed source needs confirmation only when every output exists`() {
        val done = job(2, JobStatus.COMPLETED, results = listOf(txt()))
        assertEquals(DuplicateCheck.Result.AlreadyDone(done), DuplicateCheck.find(listOf(done), "file:aa", outputs))
        // A partial transcript, or a request for another output, is not a duplicate.
        assertEquals(DuplicateCheck.Result.None, DuplicateCheck.find(listOf(job(3, JobStatus.COMPLETED, results = listOf(txt(true)))), "file:aa", outputs))
        assertEquals(DuplicateCheck.Result.None, DuplicateCheck.find(listOf(done), "file:aa", outputs + MediaOutput.AUDIO_M4A))
        // Failed and cancelled jobs, other files and unknown fingerprints never block.
        assertEquals(DuplicateCheck.Result.None, DuplicateCheck.find(listOf(job(4, JobStatus.FAILED), job(5, JobStatus.CANCELLED)), "file:aa", outputs))
        assertEquals(DuplicateCheck.Result.None, DuplicateCheck.find(listOf(done), "file:bb", outputs))
        assertEquals(DuplicateCheck.Result.None, DuplicateCheck.find(listOf(job(6, JobStatus.QUEUED, fingerprint = null)), null, outputs))
    }

    @Test
    fun `fingerprints depend on content and size, not on the name`() {
        val head = ByteArray(1000) { it.toByte() }
        val a = ContentFingerprint.of(5_000_000, head, byteArrayOf(1, 2))
        assertEquals(a, ContentFingerprint.of(5_000_000, head.copyOf(), byteArrayOf(1, 2)))
        assertNotEquals(a, ContentFingerprint.of(5_000_001, head, byteArrayOf(1, 2)))
        assertNotEquals(a, ContentFingerprint.of(5_000_000, head, byteArrayOf(1, 3)))
        assertTrue(a.matches(Regex("file:[0-9a-f]{32}")))
        assertEquals("recording:0123456789abcdef:${"ab".repeat(16)}", DuplicateCheck.recording("0123456789abcdef", "AB".repeat(16)))
    }

    @Test
    fun `new job fields survive the codec and old records get defaults`() {
        val record = job(7, JobStatus.QUEUED).copy(
            sourceKind = SourceKind.SUBTITLES, recordedAt = "11/24/26", privateSource = true, sourceUri = "file:///data/x/imports/a/b.vtt",
        )
        assertEquals(record, JobRecordCodec.decode(JobRecordCodec.encode(record)))
        val old = JobRecordCodec.encode(record).apply {
            remove("sourceKind"); remove("fingerprint"); remove("recordedAt"); remove("privateSource")
        }
        val decoded = JobRecordCodec.decode(old)!!
        assertEquals(SourceKind.MEDIA, decoded.sourceKind)
        assertEquals(null, decoded.fingerprint)
        assertEquals(false, decoded.privateSource)
    }

    @Test
    fun `file extensions are sanitised`() {
        assertEquals("mp4", FileNames.extension("Lecture.MP4"))
        assertEquals("vtt", FileNames.extension("a.b.vtt"))
        assertEquals("", FileNames.extension("noext"))
        assertEquals("", FileNames.extension("x./etc"))
        assertEquals("", FileNames.extension("x.toolongext"))
    }

    private fun rec(n: Int, course: String = "_1_1", download: Availability = Availability.AVAILABLE) = BlackboardRecording(
        id = n.toString(16).padStart(32, '0'), courseId = course, courseName = "Algorithms", title = "Lecture $n",
        date = "", duration = "", captions = Availability.UNAVAILABLE, authorizedDownload = download, sourcePath = "",
    )

    @Test
    fun `automatic transcription only takes new, allowed, unprocessed recordings of opted-in modules`() {
        val key = "0123456789abcdef"
        val recordings = listOf(
            rec(1), // seen before the opt-in
            rec(2), // new and allowed
            rec(3, download = Availability.UNAVAILABLE), // download not allowed
            rec(4, download = Availability.UNKNOWN), // unknown: never assumed
            rec(5), // already has a failed job
            rec(6, course = "_2_1"), // module not opted in
            rec(7), // new, allowed, seen later than 2
        )
        val firstSeen = recordings.associate { it.id to 200L } + (rec(1).id to 50L) + (rec(7).id to 300L)
        val optIns = listOf(AutoTranscribePolicy.ModuleOptIn("_1_1", enabledAt = 100))
        val jobs = listOf(job(1, JobStatus.FAILED, recordingId = rec(5).id, accountKey = key))
        val picked = AutoTranscribePolicy.candidates(recordings, firstSeen, optIns, jobs, key, acquisitionSupported = true)
        assertEquals(listOf(rec(2).id, rec(7).id), picked.map { it.id })
        // Another account's job does not count; an unknown account or missing acquisition takes nothing.
        val otherAccount = listOf(job(1, JobStatus.FAILED, recordingId = rec(5).id, accountKey = "fedcba9876543210"))
        assertEquals(3, AutoTranscribePolicy.candidates(recordings, firstSeen, optIns, otherAccount, key, acquisitionSupported = true).size)
        assertEquals(emptyList<BlackboardRecording>(), AutoTranscribePolicy.candidates(recordings, firstSeen, optIns, jobs, "unknown", acquisitionSupported = true))
        assertEquals(emptyList<BlackboardRecording>(), AutoTranscribePolicy.candidates(recordings, firstSeen, optIns, jobs, key, acquisitionSupported = false))
        // Today Lectra cannot download from Blackboard, so nothing is ever picked by default.
        assertEquals(emptyList<BlackboardRecording>(), AutoTranscribePolicy.candidates(recordings, firstSeen, optIns, jobs, key))
    }

    @Test
    fun `automatic transcription waits for session, Wi-Fi, charger and space`() {
        val ok = AutoTranscribePolicy.Conditions(true, wifiOnly = true, meteredNetwork = false, chargingOnly = false, charging = false, freeBytes = 10, requiredBytes = 5)
        assertEquals(emptyList<AutoTranscribePolicy.Blocker>(), AutoTranscribePolicy.blockers(ok))
        assertEquals(
            listOf(AutoTranscribePolicy.Blocker.SESSION, AutoTranscribePolicy.Blocker.WIFI, AutoTranscribePolicy.Blocker.CHARGER, AutoTranscribePolicy.Blocker.SPACE),
            AutoTranscribePolicy.blockers(ok.copy(sessionActive = false, meteredNetwork = true, chargingOnly = true, freeBytes = 1)),
        )
        assertEquals(emptyList<AutoTranscribePolicy.Blocker>(), AutoTranscribePolicy.blockers(ok.copy(wifiOnly = false, meteredNetwork = true)))
    }

    @Test
    fun `Collaborate flags map to availability without guessing`() {
        assertEquals(Availability.AVAILABLE, RecordingAccess.download(true))
        assertEquals(Availability.UNAVAILABLE, RecordingAccess.download(false))
        assertEquals(Availability.UNKNOWN, RecordingAccess.download(null))
        assertEquals(Availability.AVAILABLE, RecordingAccess.captions(true, listSaysNoCaptions = true))
        assertEquals(Availability.UNAVAILABLE, RecordingAccess.captions(false, listSaysNoCaptions = false))
        assertEquals(Availability.UNAVAILABLE, RecordingAccess.captions(null, listSaysNoCaptions = true))
        assertEquals(Availability.UNKNOWN, RecordingAccess.captions(null, listSaysNoCaptions = false))
        assertTrue(RecordingAccess.explanation(rec(1, download = Availability.UNAVAILABLE)).contains("Allow recording downloads"))
        assertTrue(RecordingAccess.explanation(rec(1, download = Availability.AVAILABLE)).contains("cannot download from Blackboard yet"))
        assertTrue(RecordingAccess.explanation(rec(1, download = Availability.UNKNOWN)).contains("could not confirm"))
    }
}
