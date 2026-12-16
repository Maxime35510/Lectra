package com.lectra.app.drive

import com.lectra.app.media.MediaOutput
import com.lectra.app.model.StorageDestination
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobRecord
import com.lectra.app.work.LocalCopyPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/**
 * Phase 6 against a simulated Google Drive (FakeDriveServer, debug/test code
 * only). No network, no real Google account: fictitious @example.test users.
 */
class DriveIntegrationTest {
    private lateinit var dir: File
    private lateinit var server: FakeDriveServer
    private val one = "student.one@example.test"
    private val two = "student.two@example.test"
    private val chunk = 256 * 1024

    private class Tokens(private val server: FakeDriveServer) : DriveTokens {
        var invalidated = 0
        var stale: String? = null
        var needsUser = false
        override suspend fun token(email: String): String {
            if (needsUser) throw AuthRequired()
            stale?.let { stale = null; return it }
            return server.issueToken(email)
        }
        override suspend fun invalidate(token: String) {
            invalidated++
        }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("lectra-drive").toFile()
        server = FakeDriveServer()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun file(name: String, size: Int): JobOutputRef {
        val f = File(dir, name)
        f.writeBytes(Random(name.hashCode()).nextBytes(size))
        val output = when {
            name.endsWith(".txt") -> MediaOutput.TRANSCRIPT_TXT
            name.endsWith(".m4a") -> MediaOutput.AUDIO_M4A
            else -> MediaOutput.VIDEO_MP4
        }
        return JobOutputRef(output, name, size.toLong(), f.absolutePath)
    }

    private fun job(vararg refs: JobOutputRef, id: String = "0f8fad5b-d9cb-469f-a165-70867728950e", root: String? = null) = JobRecord(
        id = id, title = "Week 5 lecture", sourceUri = "content://media/external/audio/media/1", displayName = "week5.m4a",
        outputs = refs.map { it.output }.toSet(), destination = StorageDestination.GOOGLE_DRIVE, durationUs = 1,
        processed = true, googleAccount = one, driveRootId = root, results = refs.toList(),
    )

    private val saved = mutableListOf<JobRecord>()
    private val progress = mutableListOf<Pair<Long, Long>>()
    private var defaultRoots = mutableMapOf<String, String>()

    private fun uploader(
        tokens: DriveTokens = Tokens(server),
        account: DriveAccount = DriveAccount(one),
        wifiOnly: Boolean = false,
        metered: Boolean = false,
        onChunk: (Long) -> Unit = {},
    ) = DriveUploader(
        account = account, tokens = tokens, files = { ref -> File(ref.contentUri).inputStream() }, transport = server,
        wifiOnly = wifiOnly, isMetered = { metered }, saveDefaultRoot = { email, id -> defaultRoots[email] = id },
        persist = { it.also { j -> saved += j } },
        onProgress = { sent, total -> progress += sent to total; onChunk(sent) },
        chunkSize = chunk, sleep = {},
    )

    private fun lectraFiles() = server.files.values.filter { it.mime != FOLDER_MIME && !it.trashed }

    @Test
    fun `connecting reads the account from about without creating anything`() = runBlocking {
        val first = DriveUploader.identify(DriveApi(server.issueToken(one), server))
        assertEquals(one, first.email)
        assertEquals("Student One", first.displayName)
        assertNull(first.defaultFolderId)
        assertEquals(two, DriveUploader.identify(DriveApi(server.issueToken(two), server)).email)
        assertTrue(server.files.isEmpty())
        // One "Lectra" folder per account, created once, at the first upload.
        val save: suspend (String, String) -> Unit = { _, _ -> }
        val root = DriveUploader.ensureDefaultRoot(DriveApi(server.issueToken(one), server), first, save)
        assertEquals(root, DriveUploader.ensureDefaultRoot(DriveApi(server.issueToken(one), server), first, save))
        DriveUploader.ensureDefaultRoot(DriveApi(server.issueToken(two), server), DriveAccount(two), save)
        assertEquals(2, server.byName("Lectra").size)
    }

    @Test
    fun `a hidden email falls back to the owner of the Lectra folder`() = runBlocking {
        server.hideAboutEmail = true
        val account = DriveUploader.identify(DriveApi(server.issueToken(one), server))
        assertEquals(one, account.email)
        assertNotNull(account.defaultFolderId)
        assertEquals(1, server.byName("Lectra").size)
    }

    @Test
    fun `several accounts, active switch, folder per account, disconnect`() {
        var s = DriveAccounts()
        s = DriveAccountsOps.upsert(s, DriveAccount(one, "One", defaultFolderId = "r1"), makeActive = true)
        s = DriveAccountsOps.upsert(s, DriveAccount(two, "Two", defaultFolderId = "r2"), makeActive = true)
        assertEquals(two, s.active)
        s = DriveAccountsOps.setActive(s, one)
        assertEquals(one, s.active)
        assertEquals(2, s.accounts.size) // switching never removes the other account
        s = DriveAccountsOps.setFolder(s, two, "picked", "Course folder")
        assertEquals("picked", s.find(two)?.folderId)
        assertNull(s.find(one)?.folderId) // folders are per account
        s = DriveAccountsOps.upsert(s, DriveAccount(one), makeActive = false) // reconnect keeps data
        assertEquals("r1", s.find(one)?.defaultFolderId)
        s = DriveAccountsOps.remove(s, one)
        assertEquals(two, s.active)
        assertEquals(listOf(two), s.accounts.map { it.email })
        assertEquals(s, DriveAccountsOps.setActive(s, "unknown@example.test"))
    }

    @Test
    fun `uploads TXT, M4A and MP4 into Lectra, Local imports, title, transcript first`() = runBlocking {
        val result = uploader().upload(job(file("v.mp4", 700_000), file("t.txt", 3_000), file("a.m4a", 300_000)))
        assertTrue(result.allUploaded)
        val root = server.byName("Lectra").single()
        val imports = server.childrenOf(root.id).single()
        assertEquals("Local imports", imports.name)
        val folder = server.childrenOf(imports.id).single()
        assertEquals("Week 5 lecture", folder.name)
        assertEquals(DriveNames.folderLink(folder.id), result.driveFolderLink)
        assertEquals(listOf("Transcript.txt", "Audio.m4a", "Video.mp4"), server.childrenOf(folder.id).map { it.name })
        // Drive content equals the local files.
        result.results.forEach { ref -> assertTrue(File(ref.contentUri).readBytes().contentEquals(server.files.getValue(ref.driveFileId!!).content)) }
        assertEquals(root.id, defaultRoots[one])
        // Real progress: never decreasing, ends at the total.
        assertEquals(progress.map { it.first }, progress.map { it.first }.sorted())
        assertEquals(1_003_000L, progress.last().first)
        assertEquals(1_003_000L, progress.last().second)
    }

    @Test
    fun `an interrupted upload resumes from the confirmed offset without duplicates`() = runBlocking {
        val m4a = file("a.m4a", 1_100_000)
        server.chunkFailures.addLast(FakeDriveServer.ChunkFailure.DROP_AFTER_STORE) // stored, answer lost: retried safely
        repeat(5) { server.chunkFailures.addLast(FakeDriveServer.ChunkFailure.DROP_BEFORE_STORE) }
        server.chunkFailures.addFirst(FakeDriveServer.ChunkFailure.DROP_BEFORE_STORE)
        val first = runCatching { uploader().upload(job(m4a)) }
        assertTrue(first.exceptionOrNull() is UploadInterrupted)
        val stopped = saved.last()
        val ref = stopped.results.single()
        assertNotNull(ref.uploadSession)
        assertFalse(ref.driveVerified)
        progress.clear()
        val done = uploader().upload(stopped)
        assertTrue(done.allUploaded)
        assertEquals(1, lectraFiles().size)
        assertTrue(File(m4a.contentUri).readBytes().contentEquals(lectraFiles().single().content))
        // Resumed from the 256 KiB Drive confirmed (stored before the answer was lost), not from zero.
        assertEquals(listOf(0L, chunk.toLong()), progress.take(2).map { it.first })
        assertTrue(saved.any { it.results.single().uploadedBytes > 0 && !it.results.single().driveVerified })
    }

    @Test
    fun `a lost connection is retried and the upload completes`() = runBlocking {
        repeat(3) { server.chunkFailures.addLast(FakeDriveServer.ChunkFailure.DROP_BEFORE_STORE) }
        server.statusFailures.addLast(503)
        server.statusFailures.addLast(429)
        val done = uploader().upload(job(file("t.txt", 600_000)))
        assertTrue(done.allUploaded)
        assertEquals(1, lectraFiles().size)
    }

    @Test
    fun `an expired token is renewed once, otherwise authentication is required`() = runBlocking {
        val tokens = Tokens(server).apply { stale = "expired-token" }
        assertTrue(uploader(tokens).upload(job(file("t.txt", 1_000))).allUploaded)
        assertEquals(1, tokens.invalidated)

        val needsUser = Tokens(server).apply { needsUser = true }
        assertTrue(runCatching { uploader(needsUser).upload(job(file("t2.txt", 1_000), id = "1f8fad5b-d9cb-469f-a165-70867728950e")) }.exceptionOrNull() is AuthRequired)

        val alwaysExpired = object : DriveTokens {
            override suspend fun token(email: String) = "never-valid"
            override suspend fun invalidate(token: String) = Unit
        }
        assertTrue(runCatching { uploader(alwaysExpired).upload(job(file("t3.txt", 1_000))) }.exceptionOrNull() is AuthRequired)
    }

    @Test
    fun `a full Drive stops with a clear message and nothing is uploaded`() = runBlocking {
        server.quotaBytes = 10_000
        val error = runCatching { uploader().upload(job(file("v.mp4", 50_000))) }.exceptionOrNull()
        assertTrue(error is DriveFull)
        assertTrue(lectraFiles().isEmpty())
    }

    @Test
    fun `a retry after a lost record never uploads twice, and names are never overwritten`() = runBlocking {
        val txt = file("t.txt", 2_000)
        val done = uploader().upload(job(txt))
        val folder = done.driveFolderId!!
        // The phone lost the record: Lectra finds the file by job and output.
        val again = uploader().upload(done.copy(results = listOf(txt), driveFolderId = null))
        assertEquals(done.results.single().driveFileId, again.results.single().driveFileId)
        assertEquals(1, lectraFiles().size)
        // Another job's file already named Transcript.txt in the same folder: no overwrite.
        val other = job(file("other.txt", 1_500), id = "2f8fad5b-d9cb-469f-a165-70867728950e").copy(driveFolderId = folder)
        uploader().upload(other)
        assertEquals(listOf("Transcript.txt", "Transcript (2).txt"), server.childrenOf(folder).map { it.name })
    }

    @Test
    fun `two recordings with the same title get two folders`() = runBlocking {
        uploader().upload(job(file("a.txt", 100), id = "3f8fad5b-d9cb-469f-a165-70867728950e"))
        uploader().upload(job(file("b.txt", 100), id = "4f8fad5b-d9cb-469f-a165-70867728950e"))
        val imports = server.byName("Local imports").single()
        assertEquals(listOf("Week 5 lecture", "Week 5 lecture (2)"), server.childrenOf(imports.id).map { it.name })
    }

    @Test
    fun `cancelling keeps the session and the next run resumes`() = runBlocking {
        val m4a = file("a.m4a", 1_200_000)
        var cancel: (() -> Unit)? = null
        val running = async { uploader(onChunk = { sent -> if (sent >= chunk * 2L) cancel?.invoke() }).upload(job(m4a)) }
        cancel = { running.cancel() }
        try {
            running.await()
            fail("expected cancellation")
        } catch (e: CancellationException) {
            // expected
        }
        val stopped = saved.last()
        assertNotNull(stopped.results.single().uploadSession)
        assertTrue(uploader().upload(stopped).allUploaded)
        assertEquals(1, lectraFiles().size)
    }

    @Test
    fun `a lost session restarts the file without leaving a partial copy`() = runBlocking {
        server.chunkFailures.addLast(FakeDriveServer.ChunkFailure.LOSE_SESSION)
        val first = runCatching { uploader().upload(job(file("a.m4a", 600_000))) }
        assertTrue(first.exceptionOrNull() is UploadInterrupted)
        val stopped = saved.last()
        assertNull(stopped.results.single().uploadSession)
        assertTrue(uploader().upload(stopped).allUploaded)
        assertEquals(1, lectraFiles().size)
    }

    @Test
    fun `an integrity mismatch keeps the file as not uploaded`() = runBlocking {
        server.corruptNextUpload = true
        val error = runCatching { uploader().upload(job(file("t.txt", 4_000))) }.exceptionOrNull()
        assertTrue(error is UploadFailed)
        assertFalse(saved.last().results.single().driveVerified)
    }

    @Test
    fun `an absent checksum blocks upload verification and local deletion`() = runBlocking {
        val uploader = uploader()
        val pending = job(file("t.txt", 800)).copy(deleteLocalAfterUpload = true)
        server.omitChecksums = true
        assertTrue(runCatching { uploader.upload(pending) }.exceptionOrNull() is UploadFailed)
        assertFalse(saved.last().results.single().driveVerified)

        server.omitChecksums = false
        val done = uploader.upload(saved.last())
        val ref = done.results.single()
        assertTrue(uploader.stillOnDrive(ref))
        server.omitChecksums = true
        assertFalse(uploader.stillOnDrive(ref))
    }

    @Test
    fun `a chosen folder is used, and a deleted one is reported`() = runBlocking {
        val picked = server.createUserFolder(one, "Course folder")
        val done = uploader().upload(job(file("t.txt", 500), root = picked.id))
        assertEquals("Local imports", server.childrenOf(picked.id).single().name)
        assertTrue(done.allUploaded)
        picked.trashed = true
        val error = runCatching { uploader().upload(job(file("t2.txt", 500), id = "5f8fad5b-d9cb-469f-a165-70867728950e", root = picked.id)) }.exceptionOrNull()
        assertTrue(error is FolderUnavailable)
    }

    @Test
    fun `Wi-Fi only waits on a metered network before sending anything`() = runBlocking {
        val error = runCatching { uploader(wifiOnly = true, metered = true).upload(job(file("t.txt", 500))) }.exceptionOrNull()
        assertTrue(error is WaitingForWifi)
        assertTrue(server.files.isEmpty())
    }

    @Test
    fun `local copies are deleted only for Drive-only jobs after a verified upload`() = runBlocking {
        val up = uploader()
        val done = up.upload(job(file("t.txt", 800)).copy(deleteLocalAfterUpload = true))
        val ref = done.results.single()
        assertTrue(LocalCopyPolicy.mayDelete(done, ref))
        assertTrue(up.stillOnDrive(ref))
        assertFalse(LocalCopyPolicy.mayDelete(done.copy(deleteLocalAfterUpload = false), ref))
        assertFalse(LocalCopyPolicy.mayDelete(done.copy(destination = StorageDestination.PHONE_AND_DRIVE), ref)) // Both keeps it
        assertFalse(LocalCopyPolicy.mayDelete(done, ref.copy(driveVerified = false)))
        server.files.getValue(ref.driveFileId!!).trashed = true
        assertFalse(up.stillOnDrive(ref)) // any doubt keeps the phone copy
    }

    @Test
    fun `a transcript kept only on Drive can be read back`() = runBlocking {
        val txt = file("t.txt", 0).let { ref ->
            File(ref.contentUri).writeText("[00:00:00.000 --> 00:00:02.000] Hello Drive\n")
            ref.copy(sizeBytes = File(ref.contentUri).length())
        }
        val done = uploader().upload(job(txt))
        val out = ByteArrayOutputStream()
        DriveApi(server.issueToken(one), server).download(done.results.single().driveFileId!!, out, 1_000_000)
        assertEquals("[00:00:00.000 --> 00:00:02.000] Hello Drive\n", out.toString(Charsets.UTF_8.name()))
    }

    @Test
    fun `another account never sees the first account's files`() = runBlocking {
        uploader().upload(job(file("t.txt", 100)))
        val api = DriveApi(server.issueToken(two), server)
        assertNull(api.findByKey("root", "root"))
        assertTrue(api.childNames("root").isEmpty())
    }
}
