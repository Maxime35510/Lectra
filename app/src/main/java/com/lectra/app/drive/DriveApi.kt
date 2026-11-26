package com.lectra.app.drive

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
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
 * Minimal Google Drive REST API v3 client. Every call carries the current
 * access token. Nothing is logged; resumable session URLs are treated as
 * credentials by callers.
 */
class DriveApi(private val accessToken: String, private val transport: DriveTransport = HttpsTransport) {
    private val fields = "id,name,md5Checksum,size,webViewLink,trashed,owners(emailAddress,displayName)"

    suspend fun get(id: String): DriveItem = item(json("GET", "$API/files/${enc(id)}?fields=${enc(fields)}"))

    /** The account behind the token (`about.get` accepts the drive.file scope; `fields` is required). */
    suspend fun user(): DriveUser {
        val user = JSONObject(json("GET", "$API/about?fields=${enc("user(displayName,emailAddress)")}")).optJSONObject("user")
        return DriveUser(
            email = user?.optString("emailAddress")?.ifBlank { null },
            displayName = user?.optString("displayName")?.ifBlank { null },
        )
    }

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
            if (parentId != null) put("parents", JSONArray().put(parentId))
            put("appProperties", JSONObject(appProperties))
        }
        return item(json("POST", "$API/files?fields=${enc(fields)}", body.toString()))
    }

    /** Starts a resumable upload and returns its session URL (keep it private). */
    suspend fun startUpload(name: String, mimeType: String, parentId: String, size: Long, appProperties: Map<String, String>): String {
        val body = JSONObject().apply {
            put("name", name)
            put("mimeType", mimeType)
            put("parents", JSONArray().put(parentId))
            put("appProperties", JSONObject(appProperties))
        }.toString().toByteArray()
        val response = send(
            "POST", "$UPLOAD/files?uploadType=resumable&fields=${enc(fields)}", body,
            mapOf("Content-Type" to "application/json; charset=UTF-8", "X-Upload-Content-Type" to mimeType, "X-Upload-Content-Length" to size.toString()),
        )
        if (response.status !in 200..299) throw failure(response, uploadSession = false)
        return response.header("Location")?.takeIf { it.startsWith("https://www.googleapis.com/") }
            ?: throw DriveHttpException(response.status, DriveFailure.FATAL)
    }

    /** Sends one chunk; Drive answers 308 (continue) or 200/201 (done). */
    suspend fun putChunk(session: String, data: ByteArray, length: Int, offset: Long, total: Long): ChunkResult =
        chunkResult(send("PUT", session, data.copyOf(length), mapOf("Content-Range" to ResumableUpload.contentRange(offset, length, total))))

    /** Asks where an interrupted upload stopped. */
    suspend fun status(session: String, total: Long): ChunkResult =
        chunkResult(send("PUT", session, ByteArray(0), mapOf("Content-Range" to ResumableUpload.contentRange(0, 0, total))))

    /** A file's content (transcripts kept only on Drive), bounded to [maxBytes]. */
    suspend fun download(id: String, out: OutputStream, maxBytes: Long) {
        val response = transport.execute(HttpRequest("GET", "$API/files/${enc(id)}?alt=media", auth()), maxBytes)
        if (response.status !in 200..299) throw failure(response, uploadSession = false)
        out.write(response.body)
    }

    private fun chunkResult(response: HttpResponse): ChunkResult = when (response.status) {
        308 -> ChunkResult.Incomplete(ResumableUpload.nextOffset(response.header("Range")))
        200, 201 -> ChunkResult.Done(item(response.text))
        else -> throw failure(response, uploadSession = true)
    }

    private suspend fun search(query: String): List<DriveItem> {
        val response = json("GET", "$API/files?q=${enc(query)}&spaces=drive&pageSize=100&fields=${enc("files($fields)")}")
        val files = JSONObject(response).optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).map { item(files.getJSONObject(it).toString()) }
    }

    private suspend fun json(method: String, url: String, body: String? = null): String {
        val response = send(method, url, body?.toByteArray(), if (body != null) mapOf("Content-Type" to "application/json; charset=UTF-8") else emptyMap())
        if (response.status !in 200..299) throw failure(response, uploadSession = false)
        return response.text
    }

    private suspend fun send(method: String, url: String, body: ByteArray?, headers: Map<String, String>): HttpResponse =
        transport.execute(HttpRequest(method, url, auth() + headers, body))

    private fun auth() = mapOf("Authorization" to "Bearer $accessToken")

    private fun failure(response: HttpResponse, uploadSession: Boolean) =
        DriveHttpException(response.status, DriveErrors.classify(response.status, response.text.take(2_000), uploadSession))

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

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
    }
}

/** Drive's `about.user`. The email may be missing if the user hides it. */
data class DriveUser(val email: String?, val displayName: String?)
