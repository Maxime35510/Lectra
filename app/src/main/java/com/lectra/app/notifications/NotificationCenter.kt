package com.lectra.app.notifications

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/** What a notification opens in Lectra. */
enum class TargetKind { HOME, CALENDAR_EVENT, COURSES, DOWNLOADS, SIGN_IN }

/** One entry of the Notification Center (stored on the phone only). */
data class NotificationEntry(
    /** Stable key of the event notified (see [NotificationKeys]): the same event is never notified twice. */
    val id: String,
    val category: NotificationCategory,
    val title: String,
    val text: String,
    val createdAt: Long,
    val read: Boolean = false,
    /** Institution the entry belongs to; null for entries that belong to none (local files). */
    val institutionId: String? = null,
    /** Blackboard account (hashed key, as for the catalog) the entry belongs to; null when it concerns the whole institution. */
    val account: String? = null,
    val target: TargetKind = TargetKind.HOME,
    /** Calendar event ID, job ID or course ID, depending on [target]. Never a URL. */
    val targetRef: String? = null,
    val joinAction: Boolean = false,
    val opensFromAndroid: Boolean = false,
    val scopeRecorded: Boolean = false,
)

/** The Notification Center's content: entries, and the keys already delivered (kept when entries are cleared). */
data class NotificationLog(
    val entries: List<NotificationEntry> = emptyList(),
    val delivered: Map<String, Long> = emptyMap(),
) {
    fun unreadCount(institutionId: String?, account: String? = null): Int = visible(institutionId, account).count { !it.read }

    /**
     * Entries of [institutionId] and its Blackboard [account] (or of the whole
     * institution), and entries of no institution, newest first. Another
     * institution's or another account's entries are never shown.
     */
    fun visible(institutionId: String?, account: String? = null): List<NotificationEntry> =
        entries.filter { it.isVisible(institutionId, account) }.sortedByDescending { it.createdAt }

    fun openEntry(id: String, join: Boolean, institutionId: String, account: String?): NotificationEntry? =
        entries.firstOrNull {
            it.id == id && it.opensFromAndroid && (!join || it.joinAction) && it.isVisible(institutionId, account)
        }

    private fun NotificationEntry.isVisible(institution: String?, account: String?): Boolean {
        // Before scope was recorded, processing entries could contain Blackboard titles with no owner.
        if (!scopeRecorded && category in PROCESSING_RESULTS && institutionId == null) return false
        return (institutionId == null || institutionId == institution) && (this.account == null || this.account == account)
    }

    fun wasDelivered(id: String): Boolean = id in delivered

    /**
     * Adds [entry] unless its key was delivered before (returns null then):
     * no duplicate, even after the student cleared the center. Old entries
     * and keys are pruned.
     */
    fun add(entry: NotificationEntry, now: Long): NotificationLog? {
        if (wasDelivered(entry.id)) return null
        return copy(entries = listOf(entry) + entries, delivered = delivered + (entry.id to now)).pruned(now)
    }

    /** Reserves a key for an Android-only result. */
    fun claim(id: String, now: Long): NotificationLog? =
        if (wasDelivered(id)) null else copy(delivered = delivered + (id to now)).pruned(now)

    fun markRead(id: String): NotificationLog = copy(entries = entries.map { if (it.id == id) it.copy(read = true) else it })

    fun markAllRead(institutionId: String?, account: String? = null): NotificationLog =
        copy(entries = entries.map { if (it.isVisible(institutionId, account)) it.copy(read = true) else it })

    /** Removes the visible entries; their keys stay delivered, so nothing comes back. */
    fun clear(institutionId: String?, account: String? = null): NotificationLog =
        copy(entries = entries.filterNot { it.isVisible(institutionId, account) })

    /** Forgets an institution that was removed. */
    fun forgetInstitution(institutionId: String): NotificationLog = copy(entries = entries.filterNot { it.institutionId == institutionId })

    fun pruned(now: Long): NotificationLog = copy(
        entries = entries.filter { now - it.createdAt <= MAX_AGE_MS }.sortedByDescending { it.createdAt }.take(MAX_ENTRIES),
        delivered = delivered.filterValues { now - it <= MAX_AGE_MS }.entries.sortedByDescending { it.value }.take(MAX_KEYS).associate { it.key to it.value },
    )

    companion object {
        const val MAX_ENTRIES = 200
        const val MAX_KEYS = 2000
        const val MAX_AGE_MS = 60L * 24 * 60 * 60 * 1000
        private val PROCESSING_RESULTS = setOf(NotificationCategory.PROCESSING_COMPLETED, NotificationCategory.PROCESSING_FAILED)
    }
}

/** Stable, opaque keys: a hash of what was notified, never the content itself. */
object NotificationKeys {
    fun of(vararg parts: Any?): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("|").toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

}

/** JSON encoding of the center (one file). Malformed entries are skipped. */
object NotificationCodec {
    private const val SCHEMA = 1

    fun encode(log: NotificationLog): JSONObject = JSONObject().apply {
        put("schema", SCHEMA)
        put("entries", JSONArray().apply {
            log.entries.forEach { e ->
                put(JSONObject().apply {
                    put("id", e.id)
                    put("category", e.category.name)
                    put("title", e.title)
                    put("text", e.text)
                    put("createdAt", e.createdAt)
                    put("read", e.read)
                    e.institutionId?.let { put("institutionId", it) }
                    e.account?.let { put("account", it) }
                    put("target", e.target.name)
                    e.targetRef?.let { put("targetRef", it) }
                    if (e.joinAction) put("joinAction", true)
                    if (e.opensFromAndroid) put("opensFromAndroid", true)
                    if (e.scopeRecorded) put("scopeRecorded", true)
                })
            }
        })
        put("delivered", JSONObject().apply { log.delivered.forEach { (k, v) -> put(k, v) } })
    }

    fun decode(json: JSONObject): NotificationLog {
        if (json.optInt("schema") != SCHEMA) return NotificationLog()
        val entries = json.optJSONArray("entries")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                runCatching {
                    val o = a.getJSONObject(i)
                    NotificationEntry(
                        id = o.getString("id").also { require(it.matches(KEY)) },
                        category = NotificationCategory.valueOf(o.getString("category")),
                        title = o.getString("title").take(200),
                        text = o.getString("text").take(1000),
                        createdAt = o.getLong("createdAt"),
                        read = o.optBoolean("read"),
                        institutionId = if (o.has("institutionId")) o.getString("institutionId") else null,
                        account = if (o.has("account")) o.getString("account").also { require(it.matches(ACCOUNT)) } else null,
                        target = TargetKind.valueOf(o.getString("target")),
                        targetRef = if (o.has("targetRef")) o.getString("targetRef").takeIf { it.matches(REF) } else null,
                        joinAction = o.optBoolean("joinAction"),
                        opensFromAndroid = o.optBoolean("opensFromAndroid"),
                        scopeRecorded = o.optBoolean("scopeRecorded"),
                    )
                }.getOrNull()
            }
        }.orEmpty()
        val delivered = json.optJSONObject("delivered")?.let { o ->
            o.keys().asSequence().filter { it.matches(KEY) }.associateWith { o.optLong(it) }
        }.orEmpty()
        return NotificationLog(entries, delivered)
    }

    private val KEY = Regex("[0-9a-f]{24}")
    private val REF = Regex("[A-Za-z0-9_-]{1,64}")
    private val ACCOUNT = Regex("[a-z0-9]{1,32}")
}

/**
 * The Notification Center's file (`files/notifications/center.json`,
 * app-private, excluded from backups). One lock: workers and screens never
 * interleave their writes; atomic replace like the rest of Lectra.
 */
class NotificationCenterFile(private val file: File) {
    fun load(): NotificationLog = synchronized(LOCK) {
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return NotificationLog()
        runCatching { NotificationCodec.decode(JSONObject(file.readText(Charsets.UTF_8))) }.getOrDefault(NotificationLog())
    }

    /** Reads, changes and saves under the lock. Returns the saved log. */
    fun update(change: (NotificationLog) -> NotificationLog?): NotificationLog? = synchronized(LOCK) {
        val updated = change(load()) ?: return null
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { out ->
            out.write(NotificationCodec.encode(updated).toString().toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        updated
    }

    private companion object {
        val LOCK = Any()
        const val MAX_FILE_BYTES = 4L * 1024 * 1024
    }
}
