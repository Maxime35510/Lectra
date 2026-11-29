package com.lectra.app.work

import com.lectra.app.media.MediaOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueAndEtaTest {
    private fun job(id: String, status: JobStatus = JobStatus.QUEUED, order: Long = 0, created: Long = 0) = JobRecord(
        id = id, title = "Week $id", sourceUri = "content://media/external/audio/media/$id", displayName = "w$id.m4a",
        outputs = setOf(MediaOutput.TRANSCRIPT_TXT), durationUs = 60_000_000, status = status, order = order, createdAt = created,
    )

    @Test
    fun `job record survives encoding with results`() {
        val record = job("1").copy(
            folderUri = "content://com.android.externalstorage.documents/tree/primary%3ALectra",
            institutionId = "i-0123456789abcdef", accountKey = "0123456789abcdef", recordingId = "a".repeat(32), allowModelDownload = true,
            status = JobStatus.COMPLETED, startedAt = 10, finishedAt = 20, message = "Done: \"quoted\" = ok",
            results = listOf(
                JobOutputRef(MediaOutput.TRANSCRIPT_TXT, "w1_transcript.txt", 1234, "content://media/external/downloads/7"),
                JobOutputRef(MediaOutput.AUDIO_M4A, "w1.m4a", 99, "content://media/external/downloads/8", partial = true),
            ),
        )
        assertEquals(record, JobRecordCodec.decode(JobRecordCodec.encode(record)))
        assertNull(JobRecordCodec.decode(java.util.Properties()))
    }

    @Test
    fun `drive fields survive encoding`() {
        val record = job("2").copy(
            destination = com.lectra.app.model.StorageDestination.GOOGLE_DRIVE, processed = true,
            googleAccount = "student@example.com", driveRootId = "root-id", driveRootName = "My Drive/Lectra",
            deleteLocalAfterUpload = true, institutionId = "psb-academy", courseId = "_1_1", courseName = "Example Studies",
            driveFolderId = "folder-id", driveFolderLink = "https://drive.google.com/drive/folders/folder-id",
            status = JobStatus.UPLOAD_INTERRUPTED,
            results = listOf(
                JobOutputRef(MediaOutput.TRANSCRIPT_TXT, "w2_transcript.txt", 10, "content://media/external/downloads/9",
                    driveFileId = "file-id", driveVerified = true, localDeleted = true),
                JobOutputRef(MediaOutput.AUDIO_M4A, "w2.m4a", 100, "content://media/external/downloads/10",
                    uploadSession = "https://www.googleapis.com/upload/drive/v3/files?upload_id=synthetic", uploadedBytes = 50),
            ),
        )
        assertEquals(record, JobRecordCodec.decode(JobRecordCodec.encode(record)))
        assertFalse(record.allUploaded)
        assertTrue(record.usesDrive)
    }

    @Test
    fun `an upload stopped by a restart resumes without processing again`() {
        val uploading = job("3", JobStatus.UPLOADING).copy(processed = true)
        val recovered = JobQueue.recoverAfterRestart(uploading, hasCheckpoint = false)
        assertEquals(JobStatus.UPLOAD_INTERRUPTED, recovered.status)
        assertTrue(recovered.processed)
        assertTrue(JobStatus.UPLOAD_INTERRUPTED.isActive && JobStatus.UPLOAD_INTERRUPTED.uploadRetryable)
        assertTrue(JobStatus.WAITING_FOR_WIFI.isActive && JobStatus.AUTH_REQUIRED.isActive)
        assertFalse(JobStatus.UPLOAD_FAILED.isActive)
        assertTrue(JobStatus.UPLOAD_FAILED.uploadRetryable)
        assertFalse(JobStatus.COMPLETED.uploadRetryable)
    }

    @Test
    fun `queue runs in order and can be reordered`() {
        val jobs = listOf(job("a", order = 3), job("b", order = 1), job("c", JobStatus.COMPLETED, order = 0), job("d", order = 2))
        assertEquals(listOf("b", "d", "a"), JobQueue.queued(jobs).map { it.id })
        assertEquals("b", JobQueue.next(jobs)?.id)
        assertEquals(4, JobQueue.nextOrder(jobs))
        val moved = JobQueue.move(jobs, "a", -1)
        assertEquals(mapOf("a" to 2L, "d" to 3L), moved.associate { it.id to it.order })
        assertTrue(JobQueue.move(jobs, "b", -1).isEmpty()) // already first
        assertTrue(JobQueue.move(jobs, "c", 1).isEmpty()) // not queued
    }

    @Test
    fun `a running job found after a restart becomes interrupted or failed`() {
        assertEquals(JobStatus.INTERRUPTED, JobQueue.recoverAfterRestart(job("1", JobStatus.RUNNING), hasCheckpoint = true).status)
        assertEquals(JobStatus.FAILED, JobQueue.recoverAfterRestart(job("1", JobStatus.RUNNING), hasCheckpoint = false).status)
        assertEquals(JobStatus.QUEUED, JobQueue.recoverAfterRestart(job("1"), hasCheckpoint = false).status)
    }

    @Test
    fun `search matches title or file name`() {
        assertTrue(JobQueue.matches(job("5"), "week 5"))
        assertTrue(JobQueue.matches(job("5"), "W5.M4A"))
        assertTrue(JobQueue.matches(job("5"), "  "))
        assertFalse(JobQueue.matches(job("5"), "cyber"))
    }

    @Test
    fun `stage estimate waits for data then follows the observed speed`() {
        val eta = RateEstimator(tauMs = 30_000.0, minElapsedMs = 8_000, minProgress = 0.005f)
        eta.start(0, 0f)
        eta.update(2_000, 0.01f)
        assertNull(eta.remainingMs(0.01f)) // too early
        eta.update(10_000, 0.05f) // 0.5 % per second
        assertEquals(190_000L, eta.remainingMs(0.05f))
        // Steady speed keeps the estimate consistent.
        eta.update(20_000, 0.10f)
        assertEquals(180_000.0, eta.remainingMs(0.10f)!!.toDouble(), 1.0)
        // A sudden burst moves the estimate only partly (smoothing).
        eta.update(22_000, 0.20f)
        val after = eta.remainingMs(0.20f)!!
        assertTrue(after in 20_000..160_000)
        // Progress going backwards restarts the estimate.
        eta.update(23_000, 0.0f)
        assertNull(eta.remainingMs(0f))
    }

    @Test
    fun `a resumed download is measured from where it resumed`() {
        // Download: 0 first, then the partial file's 58 % at once, then 1 % per second.
        val eta = RateEstimator()
        eta.start(0, 0f)
        eta.update(50, 0.58f)
        assertNull(eta.remainingMs(0.58f)) // "Calculating remaining time", not "Less than 1 min"
        eta.update(5_000, 0.63f)
        assertNull(eta.remainingMs(0.63f)) // still too early
        eta.update(10_000, 0.68f)
        // 1 %/s from 58 %: 32 % left = 32 s.
        assertEquals(32_000.0, eta.remainingMs(0.68f)!!.toDouble(), 500.0)
    }

    @Test
    fun `a resumed transcript is measured from its checkpoint even after a slow start`() {
        // Transcript: 0 while the model loads (5 s), then the 55 % checkpoint, then 0.1 % per second.
        val eta = RateEstimator()
        eta.start(0, 0f)
        eta.update(5_000, 0.55f)
        assertNull(eta.remainingMs(0.55f))
        eta.update(25_000, 0.57f)
        // 0.1 %/s: 43 % left = 430 s, far from "Less than 1 min left".
        assertEquals(430_000.0, eta.remainingMs(0.57f)!!.toDouble(), 1_000.0)
    }

    @Test
    fun `a resumed upload is measured from the confirmed bytes`() {
        val eta = RateEstimator()
        eta.start(0, 0f)
        eta.update(800, 0.40f) // confirmed part of the upload session
        eta.update(1_900, 0.41f)
        assertNull(eta.remainingMs(0.41f))
        eta.update(10_000, 0.48f) // 8 % in 9.2 s since the 40 % point
        assertEquals(0.52 / (0.08 / 9_200), eta.remainingMs(0.48f)!!.toDouble(), 500.0)
    }

    @Test
    fun `global estimate needs a measured speed for every later stage`() {
        val none = SpeedProfile()
        assertNull(EtaPlanner.globalRemainingMs(60_000, listOf(StageKind.TRANSCRIPTION), 3_600_000, none))
        assertEquals(60_000L, EtaPlanner.globalRemainingMs(60_000, emptyList(), 3_600_000, none))
        assertNull(EtaPlanner.globalRemainingMs(null, emptyList(), 3_600_000, none))
        val measured = none.with(StageKind.TRANSCRIPTION, 10.0).with(StageKind.AUDIO_PREPARATION, 20.0)
        // 1 h of audio: 360 s of transcription + 180 s of preparation on top of the current 60 s.
        assertEquals(600_000L, EtaPlanner.globalRemainingMs(60_000, listOf(StageKind.AUDIO_PREPARATION, StageKind.TRANSCRIPTION), 3_600_000, measured))
        assertEquals(15.0, measured.with(StageKind.TRANSCRIPTION, 20.0).transcription!!, 1e-9)
        assertEquals(measured, measured.with(StageKind.TRANSCRIPTION, Double.NaN))
    }

    @Test
    fun `durations are readable`() {
        assertEquals(EtaFormat.CALCULATING, EtaFormat.remaining(null))
        assertEquals("Less than 1 min left", EtaFormat.remaining(30_000))
        assertEquals("About 3 min left", EtaFormat.remaining(125_000))
        assertEquals("About 1 h 05 min left", EtaFormat.remaining(3_870_000))
        assertEquals("45 s", EtaFormat.duration(45_900))
        assertEquals("2 h 12 min", EtaFormat.duration(7_966_000))
    }
}
