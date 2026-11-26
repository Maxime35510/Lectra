package com.lectra.app.drive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A Drive file or folder as Lectra needs it. */
data class DriveItem(
    val id: String,
    val name: String,
    val md5: String? = null,
    val size: Long? = null,
    val webViewLink: String? = null,
    val ownerEmail: String? = null,
    val ownerName: String? = null,
    val trashed: Boolean = false,
)

/** A failed Drive call. The message never contains a token, a session URL or a file ID. */
class DriveHttpException(val status: Int, val failure: DriveFailure) : IOException("Google Drive returned HTTP $status")

sealed interface ChunkResult {
    data class Incomplete(val nextOffset: Long) : ChunkResult
    data class Done(val item: DriveItem) : ChunkResult
}

/**
 * Minimal Google Drive REST API v3 client over HTTPS (HttpURLConnection, no
 * extra library). Every call takes the current access token. Nothing is
 * logged; resumable session URLs are treated as credentials by callers.
 */
class DriveApi(private val accessToken: String) {
    private val fields = "id,name,md5Checksum,size,webViewLink,trashed,owners(emailAddress,displayName)"

    suspend fun get(id: String): DriveItem = json("GET", "$API/files/${enc(id)}?fields=${enc(fields)}&supportsAllDrives=true").let(::item)

    /** Child folder or file of [parentId] carrying `appProperties.lectraKey == key`. */
    suspend fun findByKey(parentId: String, key: String): DriveItem? = search(
        "'${DriveNames.queryValue(parentId)}' in parents and trashed = false and " +
            "appProperties has { key='${DriveNames.KEY}' and value='${DriveNames.queryValue(key)}' }",
    ).firstOrNull()

    /** File uploaded earlier for this job and output (survives retries). */
    suspend fun findUpload(parentId: String, jobId: String, output: String): DriveItem? = search(
        "'${DriveNames.queryValue(parentId)}' in parents and trashed = false and " +
            "appProperties has { key='${DriveNames.JOB}' and value='${DriveNames.queryValue(jobId)}' } and " +
            "appProperties has { key='${DriveNames.OUTPUT}' and value='${DriveNames.queryValue(output)}' }",
    ).firstOrNull()

    /** Names Lectra can see in [parentId] (drive.file: only its own files). */
    suspend fun childNames(parentId: String): List<String> = search("'${DriveNames.queryValue(parentId)}' in parents and trashed = false").map { it.name }

    suspend fun createFolder(name: String, parentId: String?, appProperties: Map<String, String>): DriveItem {
        val body = JSONObject().apply {
            put("name", name)
            put("mimeType", FOLDER_MIME)
            if (parentId != null) put("parents", org.json.JSONArray().put(parentId))
            put("appProperties", JSONObject(appProperties))
        }
        return item(json("POST", "$API/files?fields=${enc(fields)}", body.toString()))
    }

    /** Starts a resumable upload and returns its session URL (keep it private). */
    suspend fun startUpload(name: String, mimeType: String, parentId: String, size: Long, appProperties: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val body = JSONObject().apply {
                put("name", name)
                put("mimeType", mimeType)
                put("parents", org.json.JSONArray().put(parentId))
                put("appProperties", JSONObject(appProperties))
            }.toString().toByteArray()
            val c = open("POST", "$UPLOAD/files?uploadType=resumable&fields=${enc(fields)}")
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            c.setRequestProperty("X-Upload-Content-Type", mimeType)
            c.setRequestProperty("X-Upload-Content-Length", size.toString())
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val status = c.responseCode
            if (status !in 200..299) throw failure(c, status, uploadSession = false)
            c.getHeaderField("Location")?.also { c.disconnect() } ?: throw DriveHttpException(status, DriveFailure.FATAL)
        }

    /** Sends one chunk; Drive answers 308 (continue) or 200/201 (done). */
    suspend fun putChunk(session: String, data: ByteArray, length: Int, offset: Long, total: Long): ChunkResult = withContext(Dispatchers.IO) {
        val c = open("PUT", session)
        c.setRequestProperty("Content-Range", ResumableUpload.contentRange(offset, length, total))
        c.doOutput = true
        c.setFixedLengthStreamingMode(length)
        if (length > 0) c.outputStream.use { it.write(data, 0, length) } else c.outputStream.close()
        chunkResult(c)
    }

    /** Asks where an interrupted upload stopped. */
    suspend fun status(session: String, total: Long): ChunkResult = withContext(Dispatchers.IO) {
        val c = open("PUT", session)
        c.setRequestProperty("Content-Range", ResumableUpload.contentRange(0, 0, total))
        c.doOutput = true
        c.setFixedLengthStreamingMode(0)
        c.outputStream.close()
        chunkResult(c)
    }

    /** Streams a file's content (for a transcript kept only on Drive). */
    suspend fun download(id: String, out: OutputStream, maxBytes: Long) = withContext(Dispatchers.IO) {
        val c = open("GET", "$API/files/${enc(id)}?alt=media")
        val status = c.responseCode
        if (status !in 200..299) throw failure(c, status, uploadSession = false)
        c.inputStream.use { copy(it, out, maxBytes) }
    }

    private fun chunkResult(c: HttpURLConnection): ChunkResult {
        val status = c.responseCode
        return when (status) {
            308 -> ChunkResult.Incomplete(ResumableUpload.nextOffset(c.getHeaderField("Range"))).also { c.disconnect() }
            200, 201 -> ChunkResult.Done(item(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }))
            else -> throw failure(c, status, uploadSession = true)
        }
    }

    private suspend fun search(query: String): List<DriveItem> {
        val response = json("GET", "$API/files?q=${enc(query)}&spaces=drive&pageSize=100&fields=${enc("files($fields)")}")
        val files = JSONObject(response).optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).map { item(files.getJSONObject(it).toString()) }
    }

    private suspend fun json(method: String, url: String, body: String? = null): String = withContext(Dispatchers.IO) {
        val c = open(method, url)
        if (body != null) {
            val bytes = body.toByteArray()
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
        }
        val status = c.responseCode
        if (status !in 200..299) throw failure(c, status, uploadSession = false)
        c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun open(method: String, url: String): HttpURLConnection {
        require(url.startsWith("https://www.googleapis.com/")) { "Only Google Drive over HTTPS" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            useCaches = false
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
    }

    private fun failure(c: HttpURLConnection, status: Int, uploadSession: Boolean): DriveHttpException {
        val body = runCatching { c.errorStream?.use { it.readBytes().toString(Charsets.UTF_8).take(2_000) } }.getOrNull()
        c.disconnect()
        return DriveHttpException(status, DriveErrors.classify(status, body, uploadSession))
    }

    private fun item(json: String): DriveItem {
        val o = JSONObject(json)
        val owner = o.optJSONArray("owners")?.optJSONObject(0)
        return DriveItem(
            id = o.getString("id"),
            name = o.optString("name"),
            md5 = o.optString("md5Checksum").ifBlank { null },
            size = o.optString("size").toLongOrNull(),
            webViewLink = o.optString("webViewLink").ifBlank { null },
            ownerEmail = owner?.optString("emailAddress")?.ifBlank { null },
            ownerName = owner?.optString("displayName")?.ifBlank { null },
            trashed = o.optBoolean("trashed"),
        )
    }

    private fun copy(input: InputStream, out: OutputStream, maxBytes: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (total < maxBytes) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), maxBytes - total).toInt())
            if (n < 0) break
            out.write(buffer, 0, n)
            total += n
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
    }
}
