package com.lectra.app.acquisition

import com.lectra.app.media.MediaOutput
import com.lectra.app.model.Availability
import com.lectra.app.work.AcquisitionState
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobRecordCodec
import com.lectra.app.work.JobQueue
import com.lectra.app.work.JobStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcquisitionRulesTest {
    @Test fun `durations listed by Collaborate are parsed`() {
        assertEquals(9_413_000L, AcquisitionRules.parseDurationMs("02:36:53"))
        assertEquals(2_213_000L, AcquisitionRules.parseDurationMs("36:53"))
        assertEquals(3_600_000L, AcquisitionRules.parseDurationMs("1:00:00"))
        assertNull(AcquisitionRules.parseDurationMs("2h 36m"))
        assertNull(AcquisitionRules.parseDurationMs("00:61:00"))
        assertNull(AcquisitionRules.parseDurationMs(""))
        assertNull(AcquisitionRules.parseDurationMs(null))
    }

    @Test fun `downloaded media must match the listed duration`() {
        val listed = 9_413_000L
        assertTrue(AcquisitionRules.durationMatches(listed, listed + 30_000))
        assertTrue(AcquisitionRules.durationMatches(listed, listed - 150_000))
        assertFalse(AcquisitionRules.durationMatches(listed, 600_000))
        assertTrue(AcquisitionRules.durationMatches(null, 1_000))
        assertFalse(AcquisitionRules.durationMatches(null, 0))
    }

    @Test fun `captions replace Whisper only for a transcript-only job`() {
        val txt = setOf(MediaOutput.TRANSCRIPT_TXT)
        assertEquals(OfferKind.CAPTIONS, AcquisitionRules.kind(txt, Availability.AVAILABLE))
        assertEquals(OfferKind.RECORDING, AcquisitionRules.kind(txt, Availability.UNAVAILABLE))
        assertEquals(OfferKind.RECORDING, AcquisitionRules.kind(txt, Availability.UNKNOWN))
        assertEquals(OfferKind.RECORDING, AcquisitionRules.kind(txt + MediaOutput.VIDEO_MP4, Availability.AVAILABLE))
    }

    @Test fun `acquisition state survives the job codec and old jobs default to none`() {
        val job = JobRecord(
            id = "00000000-0000-0000-0000-000000000001", title = "Synthetic", sourceUri = "file:///data/x/files/imports/a/recording.mp4",
            displayName = "Synthetic.mp4", outputs = setOf(MediaOutput.VIDEO_MP4), durationUs = 1, acquisition = AcquisitionState.PENDING,
        )
        val decoded = JobRecordCodec.decode(JobRecordCodec.encode(job))!!
        assertEquals(AcquisitionState.PENDING, decoded.acquisition)
        assertTrue(decoded.awaitingAcquisition)
        val old = JobRecordCodec.encode(job).apply { remove("acquisition") }
        assertEquals(AcquisitionState.NONE, JobRecordCodec.decode(old)!!.acquisition)
    }

    @Test fun `the acquisition route is part of the job specification`() {
        val job = JobRecord(
            id = "00000000-0000-0000-0000-000000000003", title = "Synthetic", sourceUri = "file:///data/x/files/imports/a/recording.mp4",
            displayName = "Synthetic.mp4", outputs = setOf(MediaOutput.VIDEO_MP4), durationUs = 1, acquisition = AcquisitionState.PENDING,
            acquisitionRoute = DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK,
        )
        assertEquals(DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK, JobRecordCodec.decode(JobRecordCodec.encode(job))!!.acquisitionRoute)
        // Jobs from before Phase 7.6 have no route: they used Collaborate's own download.
        assertNull(JobRecordCodec.decode(JobRecordCodec.encode(job.copy(acquisitionRoute = null)))!!.acquisitionRoute)
    }

    @Test fun `a job stopped by Android during its download resumes when a part exists`() {
        val running = JobRecord(
            id = "00000000-0000-0000-0000-000000000002", title = "Synthetic", sourceUri = "file:///x/recording.mp4",
            displayName = "Synthetic.mp4", outputs = setOf(MediaOutput.VIDEO_MP4), durationUs = 1,
            status = JobStatus.RUNNING, acquisition = AcquisitionState.PENDING,
        )
        assertEquals(JobStatus.INTERRUPTED, JobQueue.recoverAfterRestart(running, hasCheckpoint = true).status)
        assertEquals(JobStatus.FAILED, JobQueue.recoverAfterRestart(running, hasCheckpoint = false).status)
    }

    @Test fun `the download action script refuses rows whose flag is not true`() {
        val script = downloadActionScript("0123456789abcdef0123456789abcdef")
        assertTrue(script.contains("rec.canDownload !== true) return 'denied'"))
        assertTrue(script.contains("download recording"))
        assertFalse(script.contains("canDownload = true"))
        val captions = downloadActionScript("0123456789abcdef0123456789abcdef", OfferKind.CAPTIONS)
        assertTrue(captions.contains("asrSubtitles"))
    }
}
