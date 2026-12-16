package com.lectra.app.drive

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties

/**
 * In-memory imitation of the parts of Google Drive REST API v3 that Lectra
 * uses, for unit tests and the debug-only simulation mode. It never talks to
 * the network. Accounts are fictitious (`@example.test`).
 *
 * Reproduced: per-account visibility, `files.get`, `files.list` with the
 * `q` forms Lectra sends (parent, trashed, appProperties), folder creation,
 * resumable uploads (session URL, 308 + Range, status query, completion),
 * MD5 and size, `alt=media`, webViewLink, HTTP 401/403/404 bodies.
 * Failure injection: expired tokens, storage quota, lost connections before
 * or after a chunk is stored, lost sessions, corrupted uploads.
 */
class FakeDriveServer(private val storeFile: File? = null) : DriveTransport {
    data class Account(val email: String, val name: String)

    class FakeFile(
        val id: String,
        var name: String,
        val mime: String,
        val parents: List<String>,
        val appProperties: Map<String, String>,
        val owner: String,
        var content: ByteArray? = null,
        var md5Override: String? = null,
        var trashed: Boolean = false,
    ) {
        val md5: String? get() = md5Override ?: content?.let { md5(it) }
    }

    private class Session(val owner: String, val name: String, val mime: String, val parent: String, val props: Map<String, String>, val size: Long) {
        val data = ByteArrayOutputStream()
        var fileId: String? = null
    }

    enum class ChunkFailure { DROP_BEFORE_STORE, DROP_AFTER_STORE, LOSE_SESSION }

    val accounts = listOf(Account("student.one@example.test", "Student One"), Account("student.two@example.test", "Student Two"))
    val files = LinkedHashMap<String, FakeFile>()
    private val sessions = HashMap<String, Session>()
    private val tokens = HashMap<String, String>()
    private var counter = 0

    /** Storage limit per account (bytes of file content). */
    var quotaBytes: Long = Long.MAX_VALUE
    /** Failures applied to the next chunk PUTs, in order. */
    val chunkFailures = ArrayDeque<ChunkFailure>()
    /** HTTP statuses returned by the next requests (any kind), in order. */
    val statusFailures = ArrayDeque<Int>()
    /** The next completed upload reports a wrong MD5. */
    var corruptNextUpload = false
    var omitChecksums = false

    /** Simulates an account whose email Drive does not reveal in `about.get`. */
    var hideAboutEmail = false
    /** Number of chunk PUTs received, for tests. */
    var chunkRequests = 0
        private set

    init {
        load()
    }

    @Synchronized
    fun issueToken(email: String): String {
        require(accounts.any { it.email == email })
        val token = "sim-token-${++counter}"
        tokens[token] = email
        save()
        return token
    }

    @Synchronized
    fun expireTokens(email: String) {
        tokens.entries.removeIf { it.value == email }
        save()
    }

    @Synchronized
    fun createUserFolder(email: String, name: String, parent: String = "root", props: Map<String, String> = emptyMap()): FakeFile =
        add(FakeFile(newId(), name, FOLDER_MIME, listOf(parent), props, email)).also { save() }

    fun childrenOf(parentId: String): List<FakeFile> = files.values.filter { parentId in it.parents && !it.trashed }

    fun byName(name: String): List<FakeFile> = files.values.filter { it.name == name && !it.trashed }

    override suspend fun execute(request: HttpRequest, maxResponseBytes: Long): HttpResponse {
        val response = synchronized(this) { handle(request) }
        synchronized(this) { save() }
        return response
    }

    private fun handle(r: HttpRequest): HttpResponse {
        require(r.url.startsWith("https://www.googleapis.com/")) { "Only Google Drive URLs" }
        val email = r.headers["Authorization"]?.removePrefix("Bearer ")?.let { tokens[it] }
            ?: return error(401, "authError", "Invalid Credentials")
        statusFailures.removeFirstOrNull()?.let { status ->
            return when (status) {
                403 -> error(403, "storageQuotaExceeded", "The user's Drive storage quota has been exceeded.")
                429 -> error(429, "rateLimitExceeded", "Rate Limit Exceeded")
                else -> error(status, "backendError", "Backend Error")
            }
        }
        val path = r.url.substringAfter("https://www.googleapis.com").substringBefore('?')
        val query = parseQuery(r.url.substringAfter('?', ""))
        return when {
            r.method == "PUT" && path == "/upload/drive/v3/files" -> chunk(email, query["upload_id"].orEmpty(), r)
            r.method == "POST" && path == "/upload/drive/v3/files" -> startSession(email, r)
            r.method == "POST" && path == "/drive/v3/files" -> createFolder(email, r)
            r.method == "GET" && path == "/drive/v3/files" -> list(email, query["q"].orEmpty())
            r.method == "GET" && path == "/drive/v3/about" -> about(email, query["fields"])
            r.method == "GET" && path.startsWith("/drive/v3/files/") -> get(email, path.removePrefix("/drive/v3/files/"), query["alt"] == "media")
            else -> error(400, "badRequest", "Unsupported request")
        }
    }

    private fun about(email: String, fields: String?): HttpResponse {
        if (fields.isNullOrBlank()) return error(400, "required", "The 'fields' parameter is required for this method.")
        val account = accounts.first { it.email == email }
        val user = JSONObject().put("displayName", account.name).put("kind", "drive#user").put("me", true)
        if (!hideAboutEmail) user.put("emailAddress", account.email)
        return json(200, JSONObject().put("user", user))
    }

    private fun get(email: String, id: String, media: Boolean): HttpResponse {
        val f = files[id]?.takeIf { it.owner == email } ?: return error(404, "notFound", "File not found")
        if (media) return HttpResponse(200, mapOf("Content-Type" to f.mime), f.content ?: ByteArray(0))
        return json(200, item(f))
    }

    private fun list(email: String, q: String): HttpResponse {
        val parent = Regex("'((?:[^'\\\\]|\\\\.)*)' in parents").find(q)?.groupValues?.get(1)?.let(::unescape)
        val props = Regex("appProperties has \\{ key='((?:[^'\\\\]|\\\\.)*)' and value='((?:[^'\\\\]|\\\\.)*)' \\}").findAll(q)
            .associate { unescape(it.groupValues[1]) to unescape(it.groupValues[2]) }
        val notTrashed = "trashed = false" in q
        val matches = files.values.filter { f ->
            f.owner == email && (parent == null || parent in f.parents) && (!notTrashed || !f.trashed) &&
                props.all { (k, v) -> f.appProperties[k] == v }
        }
        return json(200, JSONObject().put("files", JSONArray(matches.map(::item))))
    }

    private fun createFolder(email: String, r: HttpRequest): HttpResponse {
        val body = JSONObject(String(r.body ?: ByteArray(0)))
        val parents = body.optJSONArray("parents")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: listOf("root")
        val f = add(FakeFile(newId(), body.getString("name"), body.optString("mimeType", FOLDER_MIME), parents, props(body), email))
        return json(200, item(f))
    }

    private fun startSession(email: String, r: HttpRequest): HttpResponse {
        val body = JSONObject(String(r.body ?: ByteArray(0)))
        val size = r.headers["X-Upload-Content-Length"]?.toLong() ?: return error(400, "badRequest", "Missing length")
        val used = files.values.filter { it.owner == email && !it.trashed }.sumOf { it.content?.size?.toLong() ?: 0 }
        if (used + size > quotaBytes) return error(403, "storageQuotaExceeded", "The user's Drive storage quota has been exceeded.")
        val parent = body.getJSONArray("parents").getString(0)
        if (parent != "root" && files[parent]?.takeIf { it.owner == email && !it.trashed } == null) return error(404, "notFound", "File not found")
        val id = "s${++counter}"
        sessions[id] = Session(email, body.getString("name"), body.optString("mimeType"), parent, props(body), size)
        return HttpResponse(200, mapOf("Location" to "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=$id"), ByteArray(0))
    }

    private fun chunk(email: String, id: String, r: HttpRequest): HttpResponse {
        chunkRequests++
        val session = sessions[id]?.takeIf { it.owner == email } ?: return error(404, "notFound", "Upload session not found")
        val failure = if ((r.body?.size ?: 0) > 0) chunkFailures.removeFirstOrNull() else null
        if (failure == ChunkFailure.LOSE_SESSION) {
            sessions.remove(id)
            return error(404, "notFound", "Upload session not found")
        }
        if (failure == ChunkFailure.DROP_BEFORE_STORE) throw IOException("Simulated connection loss")
        session.fileId?.let { return json(200, item(files.getValue(it))) }
        val range = r.headers["Content-Range"].orEmpty()
        val body = r.body ?: ByteArray(0)
        if (!range.startsWith("bytes */")) {
            val start = range.removePrefix("bytes ").substringBefore('-').toLong()
            if (start == session.data.size().toLong()) session.data.write(body)
        }
        val received = session.data.size().toLong()
        val response = if (received >= session.size) {
            val content = session.data.toByteArray()
            val f = add(FakeFile(newId(), session.name, session.mime, listOf(session.parent), session.props, email, content))
            if (corruptNextUpload) {
                f.md5Override = "0".repeat(32)
                corruptNextUpload = false
            }
            session.fileId = f.id
            json(200, item(f))
        } else {
            HttpResponse(308, if (received > 0) mapOf("Range" to "bytes=0-${received - 1}") else emptyMap(), ByteArray(0))
        }
        if (failure == ChunkFailure.DROP_AFTER_STORE) throw IOException("Simulated connection loss after the chunk was stored")
        return response
    }

    private fun item(f: FakeFile): JSONObject = JSONObject().apply {
        put("id", f.id)
        put("name", f.name)
        put("mimeType", f.mime)
        put("trashed", f.trashed)
        f.content?.let { put("size", it.size.toString()) }
        f.md5?.let { if (!omitChecksums && f.mime != FOLDER_MIME) put("md5Checksum", it) }
        put("webViewLink", if (f.mime == FOLDER_MIME) DriveNames.folderLink(f.id) else "https://drive.google.com/file/d/${f.id}/view")
        val owner = accounts.first { it.email == f.owner }
        put("owners", JSONArray().put(JSONObject().put("emailAddress", owner.email).put("displayName", owner.name)))
        put("appProperties", JSONObject(f.appProperties))
    }

    private fun props(body: JSONObject): Map<String, String> {
        val o = body.optJSONObject("appProperties") ?: return emptyMap()
        return o.keys().asSequence().associateWith { o.getString(it) }
    }

    private fun add(f: FakeFile): FakeFile = f.also { files[it.id] = it }
    private fun newId() = "f${++counter}x" + "0".repeat(8)

    private fun json(status: Int, o: JSONObject) = HttpResponse(status, mapOf("Content-Type" to "application/json"), o.toString().toByteArray())

    private fun error(status: Int, reason: String, message: String) = json(
        status, JSONObject().put("error", JSONObject().put("code", status).put("message", message)
            .put("errors", JSONArray().put(JSONObject().put("reason", reason).put("message", message)))),
    )

    private fun parseQuery(q: String): Map<String, String> = q.split('&').filter { '=' in it }
        .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun unescape(s: String) = s.replace("\\'", "'").replace("\\\\", "\\")

    // Persistence for the debug simulation mode (survives an app restart). Unit tests use memory only.
    private fun save() {
        val file = storeFile ?: return
        val p = Properties()
        p["counter"] = counter.toString()
        files.values.forEachIndexed { i, f ->
            p["f.$i.id"] = f.id; p["f.$i.name"] = f.name; p["f.$i.mime"] = f.mime; p["f.$i.owner"] = f.owner
            p["f.$i.parents"] = f.parents.joinToString(","); p["f.$i.trashed"] = f.trashed.toString()
            p["f.$i.props"] = JSONObject(f.appProperties).toString()
            f.content?.let { p["f.$i.content"] = Base64.getEncoder().encodeToString(it) }
        }
        p["files"] = files.size.toString()
        tokens.entries.forEachIndexed { i, (t, e) -> p["t.$i"] = "$t $e" }
        p["tokens"] = tokens.size.toString()
        file.parentFile?.mkdirs()
        file.outputStream().use { p.store(it, "Simulated Google Drive (debug test mode only)") }
    }

    private fun load() {
        val file = storeFile?.takeIf { it.isFile } ?: return
        val p = Properties().apply { file.inputStream().use { load(it) } }
        counter = p.getProperty("counter", "0").toInt()
        repeat(p.getProperty("files", "0").toInt()) { i ->
            val o = JSONObject(p.getProperty("f.$i.props", "{}"))
            files[p.getProperty("f.$i.id")] = FakeFile(
                p.getProperty("f.$i.id"), p.getProperty("f.$i.name"), p.getProperty("f.$i.mime"),
                p.getProperty("f.$i.parents").split(','), o.keys().asSequence().associateWith { o.getString(it) },
                p.getProperty("f.$i.owner"), p.getProperty("f.$i.content")?.let { Base64.getDecoder().decode(it) },
                trashed = p.getProperty("f.$i.trashed").toBoolean(),
            )
        }
        repeat(p.getProperty("tokens", "0").toInt()) { i ->
            val (t, e) = p.getProperty("t.$i").split(' ')
            tokens[t] = e
        }
    }

    companion object {
        fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
