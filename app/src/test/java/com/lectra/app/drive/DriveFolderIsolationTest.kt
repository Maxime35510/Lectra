package com.lectra.app.drive

import com.lectra.app.media.MediaOutput
import com.lectra.app.model.StorageDestination
import com.lectra.app.work.JobRecord
import com.lectra.app.work.JobRecordCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Phase 7.3: one destination folder per Google account, changed independently. Synthetic accounts only. */
class DriveFolderIsolationTest {
    private val start = DriveAccounts(
        accounts = listOf(
            DriveAccount("one@example.com", "One", "f1", "Lectra 1", "root1"),
            DriveAccount("two@example.org", "Two", "f2", "Lectra 2", "root2"),
            DriveAccount("three@example.net", "Three"),
        ),
        active = "one@example.com",
    )

    @Test fun `choosing a folder changes only that account and never the default account`() {
        val next = DriveAccountsOps.setFolder(start, "two@example.org", "f9", "Revision")
        assertEquals(DriveAccount("two@example.org", "Two", "f9", "Revision", "root2"), next.find("two@example.org"))
        assertEquals(start.find("one@example.com"), next.find("one@example.com"))
        assertEquals(start.find("three@example.net"), next.find("three@example.net"))
        assertEquals("one@example.com", next.active)
    }

    @Test fun `email matching is case-insensitive and an unknown account changes nothing`() {
        val next = DriveAccountsOps.setFolder(start, "TWO@EXAMPLE.ORG", "f9", "Revision")
        assertEquals("f9", next.find("two@example.org")?.folderId)
        assertEquals(start, DriveAccountsOps.setFolder(start, "nobody@example.com", "x", "X"))
    }

    @Test fun `back to My Drive Lectra for one account keeps the others`() {
        val next = DriveAccountsOps.setFolder(start, "one@example.com", null, null)
        assertNull(next.find("one@example.com")?.folderId)
        assertEquals("root1", next.find("one@example.com")?.defaultFolderId)
        assertEquals("f2", next.find("two@example.org")?.folderId)
    }

    @Test fun `per-account folders survive storage`() {
        val (decoded, active) = DriveAccountsCodec.decode(DriveAccountsCodec.encode(start.accounts, start.active))
        assertEquals(start.accounts, decoded)
        assertEquals(start.active, active)
    }

    @Test fun `an existing job keeps its account and folder when the account's folder changes`() {
        val job = JobRecord(
            id = "00000000-0000-0000-0000-0000000000aa", title = "Synthetic", sourceUri = "content://x/1", displayName = "x.mp4",
            outputs = setOf(MediaOutput.TRANSCRIPT_TXT), durationUs = 1, destination = StorageDestination.GOOGLE_DRIVE,
            googleAccount = "two@example.org", driveRootId = "f2", driveRootName = "Lectra 2",
        )
        DriveAccountsOps.setFolder(start, "two@example.org", "f9", "Revision")
        val stored = JobRecordCodec.decode(JobRecordCodec.encode(job))!!
        assertEquals("two@example.org", stored.googleAccount)
        assertEquals("f2", stored.driveRootId)
        assertEquals("Lectra 2", stored.driveRootName)
    }
}
