package com.lectra.app.acquisition

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.nio.file.Files

/** Synthetic payloads only: no course content, no real URL, no token. */
class ResumableDownloaderTest {
    private lateinit var dir: File
    private val payload = ByteArray(1_000_000) { (it % 251).toByte() }.also {
        // A plausible MP4 header: size, then the "ftyp" box type.
        byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()).copyInto(it)
    }

    @Before fun setUp() { dir = Files.createTempDirectory("lectra-dl").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    /** In-memory provider with Range support and scripted failures. */
    private inner class FakeServer(var data: ByteArray = payload) : DownloadTransport {
        var etag = "\"v1\""
        var dropAfter: Long? = null
        var expireOffers = mutableSetOf<String>()
        var ignoreRangeOnce = false
        var htmlOnce = false
        val requests = mutableListOf<Pair<String, Long>>()

        override suspend fun open(url: String, offset: Long, validator: String?): DownloadResponse {
            requests += url to offset
            if (url in expireOffers) return response(403, ByteArray(0), null, null)
            if (htmlOnce) { htmlOnce = false; return response(200, "<html>sign in</html>".toByteArray(), null, "text/html") }
            val ranged = offset > 0 && !ignoreRangeOnce && (validator == null || validator == etag)
            ignoreRangeOnce = false
            if (ranged && offset >= data.size) return response(416, ByteArray(0), null, null)
            val start = if (ranged) offset.toInt() else 0
            val body = data.copyOfRange(start, data.size)
            val drop = dropAfter
            val stream: InputStream = if (drop != null) {
                dropAfter = null
                object : InputStream() {
                    var sent = 0L
                    val inner = ByteArrayInputStream(body)
                    override fun read(): Int = throw UnsupportedOperationException()
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (sent >= drop) throw IOException("cut")
                        val n = inner.read(b, off, minOf(len.toLong(), drop - sent).toInt().coerceAtLeast(1))
                        if (n > 0) sent += n
                        return n
                    }
                }
            } else {
                ByteArrayInputStream(body)
            }
            return DownloadResponse(
                code = if (ranged) 206 else 200,
                contentLength = body.size.toLong(),
                range = if (ranged) ContentRange(start.toLong(), data.size - 1L, data.size.toLong()) else null,
                validator = etag,
                contentType = "video/mp4",
                body = stream,
                onClose = {},
            )
        }

        private fun response(code: Int, body: ByteArray, range: ContentRange?, type: String?) =
            DownloadResponse(code, body.size.toLong(), range, null, type, ByteArrayInputStream(body), {})
    }

    private fun downloader(server: DownloadTransport, free: Long = Long.MAX_VALUE / 4, allowed: () -> Boolean = { true }) =
        ResumableDownloader(server, DownloadEnvironment(freeBytes = { free }, transferAllowed = allowed, pause = {}), reserveBytes = 0)

    private var offerCount = 0
    private val offer: suspend () -> String = { "https://synthetic.invalid/offer/${++offerCount}" }

    @Test fun `downloads a complete file and verifies its size`() = runBlocking {
        val target = File(dir, "recording.mp4")
        val progress = mutableListOf<Long>()
        val size = downloader(FakeServer()).download(target, offer, expectMedia = true) { done, _ -> progress += done }
        assertEquals(payload.size.toLong(), size)
        assertArrayEquals(payload, target.readBytes())
        assertEquals(payload.size.toLong(), progress.last())
        assertFalse(File(dir, "recording.mp4.part").exists())
        assertFalse(File(dir, ResumableDownloader.META_FILE).exists())
    }

    @Test fun `resumes with a range request after a cut`() = runBlocking {
        val server = FakeServer().apply { dropAfter = 300_000 }
        val target = File(dir, "recording.mp4")
        downloader(server).download(target, offer, expectMedia = true) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
        assertEquals(listOf(0L, 300_000L), server.requests.map { it.second })
        assertEquals("one offer is enough while it is valid", 1, offerCount)
    }

    @Test fun `resumes from a part left by an earlier run`() = runBlocking {
        val target = File(dir, "recording.mp4")
        File(dir, "recording.mp4.part").writeBytes(payload.copyOf(400_000))
        DownloadMeta(payload.size.toLong(), "\"v1\"").save(File(dir, ResumableDownloader.META_FILE))
        assertTrue(ResumableDownloader.hasPartial(dir))
        val server = FakeServer()
        downloader(server).download(target, offer, expectMedia = true) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
        assertEquals(400_000L, server.requests.single().second)
    }

    @Test fun `an expired offer is replaced by a fresh one from the provider`() = runBlocking {
        val server = FakeServer().apply { dropAfter = 200_000 }
        // The first offer expires once it has served its first response (like a signed URL timing out).
        val expiring = DownloadTransport { url, offset, validator ->
            server.open(url, offset, validator).also { if (url.endsWith("/1")) server.expireOffers += url }
        }
        val target = File(dir, "recording.mp4")
        downloader(expiring).download(target, offer, expectMedia = true) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
        assertEquals(2, offerCount)
        assertEquals("the transfer resumed on the new offer", 200_000L, server.requests.last().second)
    }

    @Test fun `a changed file restarts from zero instead of mixing versions`() = runBlocking {
        val target = File(dir, "recording.mp4")
        File(dir, "recording.mp4.part").writeBytes(ByteArray(500_000) { 7 })
        DownloadMeta(payload.size.toLong(), "\"old\"").save(File(dir, ResumableDownloader.META_FILE))
        val server = FakeServer()
        downloader(server).download(target, offer, expectMedia = true) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
    }

    @Test fun `a server ignoring Range restarts the file`() = runBlocking {
        val server = FakeServer().apply { dropAfter = 250_000; ignoreRangeOnce = false }
        val target = File(dir, "recording.mp4")
        val wrapped = DownloadTransport { url, offset, validator ->
            if (offset > 0) server.ignoreRangeOnce = true
            server.open(url, offset, validator)
        }
        downloader(wrapped).download(target, offer, expectMedia = true) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
    }

    @Test fun `an HTML page is never saved as the recording`() = runBlocking {
        val server = FakeServer().apply { htmlOnce = true }
        val target = File(dir, "recording.mp4")
        downloader(server).download(target, offer, expectMedia = true) { _, _ -> }
        assertArrayEquals(payload, target.readBytes())
        assertEquals("the HTML answer counts as an expired offer", 2, offerCount)
    }

    @Test fun `a non-media body is rejected`() = runBlocking {
        val server = FakeServer(ByteArray(50_000) { 'x'.code.toByte() })
        try {
            downloader(server).download(File(dir, "recording.mp4"), offer, expectMedia = true) { _, _ -> }
            fail("expected rejection")
        } catch (e: AcquisitionException) {
            assertEquals(AcquisitionException.Reason.INVALID_FILE, e.reason)
        }
    }

    @Test fun `not enough space stops before writing`() = runBlocking {
        try {
            downloader(FakeServer(), free = 10_000).download(File(dir, "recording.mp4"), offer, expectMedia = true) { _, _ -> }
            fail("expected storage error")
        } catch (e: AcquisitionException) {
            assertEquals(AcquisitionException.Reason.STORAGE, e.reason)
        }
        assertEquals(0L, File(dir, "recording.mp4.part").length())
    }

    @Test fun `metered network with Wi-Fi only waits and keeps the part`() = runBlocking {
        File(dir, "recording.mp4.part").writeBytes(payload.copyOf(100_000))
        DownloadMeta(payload.size.toLong(), "\"v1\"").save(File(dir, ResumableDownloader.META_FILE))
        try {
            downloader(FakeServer(), allowed = { false }).download(File(dir, "recording.mp4"), offer, expectMedia = true) { _, _ -> }
            fail("expected waiting")
        } catch (e: AcquisitionException) {
            assertEquals(AcquisitionException.Reason.WAITING_FOR_WIFI, e.reason)
            assertTrue(e.resumable)
        }
        assertEquals(100_000L, File(dir, "recording.mp4.part").length())
    }

    @Test fun `repeated failures without progress stop as a resumable network error`() = runBlocking {
        val failing = DownloadTransport { _, _, _ -> throw IOException("offline") }
        try {
            downloader(failing).download(File(dir, "recording.mp4"), offer, expectMedia = true) { _, _ -> }
            fail("expected network error")
        } catch (e: AcquisitionException) {
            assertEquals(AcquisitionException.Reason.NETWORK, e.reason)
        }
    }

    @Test fun `a provider that keeps refusing stops after a few offers`() = runBlocking {
        val refusing = DownloadTransport { _, _, _ -> DownloadResponse(403, 0, null, null, null, ByteArrayInputStream(ByteArray(0)), {}) }
        try {
            downloader(refusing).download(File(dir, "recording.mp4"), offer, expectMedia = true) { _, _ -> }
            fail("expected provider error")
        } catch (e: AcquisitionException) {
            assertEquals(AcquisitionException.Reason.PROVIDER, e.reason)
        }
        assertEquals(4, offerCount)
    }

    @Test fun `content range parsing is strict`() {
        assertEquals(ContentRange(100, 199, 1000), ContentRange.parse("bytes 100-199/1000"))
        assertEquals(ContentRange(0, 9, null), ContentRange.parse("bytes 0-9/*"))
        assertNull(ContentRange.parse("bytes 200-100/1000"))
        assertNull(ContentRange.parse("bytes 0-1000/1000"))
        assertNull(ContentRange.parse("items 0-9/10"))
        assertNull(ContentRange.parse(null))
    }

    @Test fun `media signature`() {
        assertTrue(MediaSignature.looksLikeIsoMedia(payload.copyOf(12)))
        assertFalse(MediaSignature.looksLikeIsoMedia("<!DOCTYPE html>".toByteArray()))
    }

    @Test fun `real HTTP transport resumes against a local server`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var cutOnce = true
        server.createContext("/file") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            val start = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            exchange.responseHeaders.add("ETag", "\"v1\"")
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            if (start > 0) exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
            exchange.sendResponseHeaders(if (start > 0) 206 else 200, (payload.size - start).toLong())
            exchange.responseBody.use { out ->
                if (cutOnce) {
                    cutOnce = false
                    out.write(payload, 0, 200_000)
                    out.flush()
                    exchange.close()
                    return@createContext
                }
                out.write(payload, start, payload.size - start)
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}/file"
            val transport = HttpDownloadTransport(isAllowed = { it.startsWith("http://127.0.0.1:") }, readTimeoutMs = 5_000)
            val target = File(dir, "recording.mp4")
            downloader(transport).download(target, { base }, expectMedia = true) { _, _ -> }
            assertArrayEquals(payload, target.readBytes())
        } finally {
            server.stop(0)
        }
    }

    @Test fun `real HTTP transport refuses a redirect to another host`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/file") { exchange ->
            exchange.responseHeaders.add("Location", "https://elsewhere.invalid/file")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.start()
        try {
            val transport = HttpDownloadTransport(isAllowed = { it.startsWith("http://127.0.0.1:") })
            try {
                transport.open("http://127.0.0.1:${server.address.port}/file", 0, null)
                fail("expected refusal")
            } catch (e: AcquisitionException) {
                assertEquals(AcquisitionException.Reason.PROVIDER, e.reason)
            }
        } finally {
            server.stop(0)
        }
    }
}
