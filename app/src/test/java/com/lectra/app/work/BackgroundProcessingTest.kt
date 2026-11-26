package com.lectra.app.work

import com.lectra.app.media.JobCheckpoint
import com.lectra.app.media.MediaOutput
import com.lectra.app.transcription.DevicePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackgroundProcessingTest {
    @Test
    fun `threads follow fast cores on different phones`() {
        // Snapdragon 8 Elite (owner's phone, real sysfs values): 6 x 792 + 2 x 1024 -> 6 (cap)
        assertEquals(6, DevicePolicy.threads(List(6) { 792L } + List(2) { 1024L }, List(6) { 3_532_800L } + List(2) { 4_320_000L }, 8))
        // 1 prime + 3 big + 4 efficiency cores -> 4
        assertEquals(4, DevicePolicy.threads(listOf(1024L) + List(3) { 870L } + List(4) { 260L }, emptyList(), 8))
        // Budget phone: 2 x Cortex-A76 + 6 x Cortex-A55 with close clocks -> 2
        assertEquals(2, DevicePolicy.threads(List(2) { 1024L } + List(6) { 410L }, List(2) { 2_200_000L } + List(6) { 1_800_000L }, 8))
        // No capacities: fall back to frequencies (1 prime, 3 big, 4 little) -> 4
        assertEquals(4, DevicePolicy.threads(emptyList(), listOf(3_000_000L) + List(3) { 2_500_000L } + List(4) { 1_800_000L }, 8))
        // 4 identical cores (old or low-end) -> 4
        assertEquals(4, DevicePolicy.threads(List(4) { 1024L }, emptyList(), 4))
        // Nothing readable -> half the cores, within limits
        assertEquals(4, DevicePolicy.threads(emptyList(), emptyList(), 8))
        assertEquals(2, DevicePolicy.threads(emptyList(), emptyList(), 2))
        assertEquals(1, DevicePolicy.threads(emptyList(), emptyList(), 1))
    }

    @Test
    fun `memory check uses a fixed minimum`() {
        assertTrue(DevicePolicy.hasEnoughMemory(2L * 1024 * 1024 * 1024))
        assertFalse(DevicePolicy.hasEnoughMemory(200L * 1024 * 1024))
    }

    @Test
    fun `checkpoint survives a save and load`() {
        val dir = createTempDir()
        try {
            val file = File(dir, JobCheckpoint.FILE_NAME)
            val cp = JobCheckpoint(
                jobId = "0f8fad5b-d9cb-469f-a165-70867728950e", title = "Week 5 lecture",
                sourceUri = "content://media/external/audio/media/42", displayName = "week5.m4a",
                outputs = setOf(MediaOutput.AUDIO_M4A, MediaOutput.TRANSCRIPT_TXT), durationUs = 7_966_697_000,
                modelId = "base.en-q5_1", completed = setOf(MediaOutput.AUDIO_M4A, MediaOutput.WHISPER_WAV),
                transcriptNextSample = 16_000L * 3600, transcriptSegments = 812,
            )
            cp.save(file)
            assertEquals(cp, JobCheckpoint.load(file))
            assertEquals(3600f / 7966.697f, cp.transcriptProgress, 1e-4f)
            assertFalse(File(dir, JobCheckpoint.FILE_NAME + ".tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `missing or corrupt checkpoint is ignored`() {
        val dir = createTempDir()
        try {
            val file = File(dir, JobCheckpoint.FILE_NAME)
            assertNull(JobCheckpoint.load(file))
            file.writeText("version=1\njobId=x\n")
            assertNull(JobCheckpoint.load(file))
            file.writeText("version=9\n")
            assertNull(JobCheckpoint.load(file))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `notification texts show stage, progress, remaining and elapsed time`() {
        assertEquals("Processing started", ProcessingNotifications.progressText(JobState(stage = JobStage.STARTING)))
        assertEquals(
            "Downloading speech model · 45% · Calculating remaining time",
            ProcessingNotifications.progressText(JobState(stage = JobStage.DOWNLOADING_MODEL, stageProgress = 0.449f)),
        )
        val transcribing = JobState(
            stage = JobStage.TRANSCRIBING, stageProgress = 0.42f, audioDoneMs = 3_346_000, audioTotalMs = 7_966_697,
            startedAtMs = 1_000_000, stageRemainingMs = 530_000, totalRemainingMs = 560_000, queuedAfter = 2,
        )
        assertEquals("Transcribing · 42% · About 9 min left", ProcessingNotifications.progressText(transcribing))
        assertEquals(
            listOf("Audio 00:55:46 of 02:12:46", "Elapsed 6 min · Total: about 10 min left", "2 more in the queue"),
            ProcessingNotifications.progressDetails(transcribing, nowMs = 1_000_000 + 6 * 60_000 + 5_000),
        )
        assertEquals(
            "Elapsed 6 min · Total: calculating remaining time",
            ProcessingNotifications.progressDetails(transcribing.copy(totalRemainingMs = null, audioTotalMs = 0, queuedAfter = 0), 1_000_000 + 6 * 60_000)
                .single(),
        )
        // Uploads show bytes sent to Drive, never the audio position of the finished processing.
        val uploading = transcribing.copy(stage = JobStage.UPLOADING, queuedAfter = 0, totalRemainingMs = null)
        assertEquals(
            "Elapsed 6 min · Total: calculating remaining time",
            ProcessingNotifications.progressDetails(uploading, 1_000_000 + 6 * 60_000).single(),
        )
        assertEquals(
            "2.0 MB of 4.0 MB to Google Drive",
            ProcessingNotifications.progressDetails(uploading.copy(bytesDone = 2_097_152, bytesTotal = 4_194_304), 1_000_000 + 6 * 60_000).first(),
        )
        assertEquals("100%", ProcessingNotifications.percent(1.4f))
        assertEquals(
            "The phone stopped Lectra after 55% of \"Week 5\" was transcribed. The text is saved.",
            ProcessingNotifications.interruptedText("Week 5", 0.547f),
        )
        assertEquals(
            "The phone stopped Lectra while it was processing \"Week 5\". The work done so far is saved.",
            ProcessingNotifications.interruptedText("Week 5", 0f),
        )
    }

    private fun createTempDir(): File = java.nio.file.Files.createTempDirectory("lectra").toFile()
}
