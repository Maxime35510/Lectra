package com.lectra.app.drive

import com.lectra.app.media.MediaOutput
import org.junit.Assert.assertEquals
import org.junit.Test

class DriveLogicTest {
    @Test
    fun `accounts survive encoding and the active one is kept`() {
        val accounts = listOf(
            DriveAccount("student@example.com", "Student", "folder1", "Lectra", "folder1"),
            DriveAccount("other@example.org", "Other"),
        )
        val (decoded, active) = DriveAccountsCodec.decode(DriveAccountsCodec.encode(accounts, "other@example.org"))
        assertEquals(accounts, decoded)
        assertEquals("other@example.org", active)
        // Unknown active account falls back to the first one.
        assertEquals("student@example.com", DriveAccountsCodec.decode(DriveAccountsCodec.encode(accounts, "gone@example.com")).second)
        assertEquals(emptyList<DriveAccount>() to null, DriveAccountsCodec.decode(java.util.Properties()))
    }

    @Test
    fun `folders use stable keys so equal titles never share a folder`() {
        val a = DriveNames.folderPlan("_1_1", "XY T100 Example Studies", "a".repeat(32), "job-1", "Week 1")
        val b = DriveNames.folderPlan("_1_1", "XY T100 Example Studies", "b".repeat(32), "job-2", "Week 1")
        assertEquals(a[0], b[0])
        assertEquals(a[1].name, b[1].name)
        assertEquals("recording:" + "a".repeat(32), a[1].key)
        assertEquals(listOf(FolderLevel("local-imports", "Local imports"), FolderLevel("job:job-9", "lecture 5")),
            DriveNames.folderPlan(null, null, null, "job-9", "lecture/5"))
    }

    @Test
    fun `names are clean and never overwrite`() {
        assertEquals("a b c", DriveNames.clean(" a/b\\\nc "))
        assertEquals("Untitled", DriveNames.clean("   "))
        assertEquals(120, DriveNames.clean("x".repeat(300)).length)
        assertEquals("Transcript.txt", DriveNames.uniqueName("Transcript.txt", listOf("Audio.m4a")))
        assertEquals("Transcript (2).txt", DriveNames.uniqueName("Transcript.txt", listOf("transcript.txt")))
        assertEquals("Transcript (3).txt", DriveNames.uniqueName("Transcript.txt", listOf("Transcript.txt", "Transcript (2).txt")))
        assertEquals("Notes (2)", DriveNames.uniqueName("Notes", listOf("Notes")))
        assertEquals("Transcript (partial).txt", DriveNames.fileName(MediaOutput.TRANSCRIPT_TXT, partial = true))
        assertEquals("it\\'s", DriveNames.queryValue("it's"))
    }

    @Test
    fun `transcript is uploaded first`() {
        assertEquals(
            listOf(MediaOutput.TRANSCRIPT_TXT, MediaOutput.AUDIO_M4A, MediaOutput.VIDEO_MP4),
            DriveNames.uploadOrder(listOf(MediaOutput.VIDEO_MP4, MediaOutput.TRANSCRIPT_TXT, MediaOutput.AUDIO_M4A)),
        )
    }

    @Test
    fun `resumable ranges follow the protocol`() {
        assertEquals(0L, ResumableUpload.nextOffset(null))
        assertEquals(8_388_608L, ResumableUpload.nextOffset("bytes=0-8388607"))
        assertEquals("bytes 0-9/100", ResumableUpload.contentRange(0, 10, 100))
        assertEquals("bytes 90-99/100", ResumableUpload.contentRange(90, 10, 100))
        assertEquals("bytes */100", ResumableUpload.contentRange(0, 0, 100))
    }

    @Test
    fun `drive errors map to the right recovery`() {
        assertEquals(DriveFailure.AUTH, DriveErrors.classify(401, null))
        assertEquals(DriveFailure.QUOTA, DriveErrors.classify(403, """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}"""))
        assertEquals(DriveFailure.RETRY, DriveErrors.classify(403, """{"reason":"userRateLimitExceeded"}"""))
        assertEquals(DriveFailure.RETRY, DriveErrors.classify(503, null))
        assertEquals(DriveFailure.SESSION_LOST, DriveErrors.classify(404, null, uploadSession = true))
        assertEquals(DriveFailure.NOT_FOUND, DriveErrors.classify(404, null))
        assertEquals(DriveFailure.FATAL, DriveErrors.classify(400, null))
        assertEquals(2_000L, DriveErrors.backoffMs(0))
        assertEquals(64_000L, DriveErrors.backoffMs(9))
    }
}
