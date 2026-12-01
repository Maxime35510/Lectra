package com.lectra.app.calendar.store

import com.lectra.app.calendar.model.Audience
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.ClassUrl
import com.lectra.app.calendar.model.Confidence
import com.lectra.app.calendar.model.Corrections
import com.lectra.app.calendar.model.DayNote
import com.lectra.app.calendar.model.DayNoteKind
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventDetails
import com.lectra.app.calendar.model.EventField
import com.lectra.app.calendar.model.EventKind
import com.lectra.app.calendar.model.EventLinks
import com.lectra.app.calendar.model.EventStatus
import com.lectra.app.calendar.model.ImportRevision
import com.lectra.app.calendar.model.ModuleLink
import com.lectra.app.liveclass.ClassLinks
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Persistent calendar storage: one JSON file per student, in the
 * institution's own folder (`files/institutions/<id>/calendar/<owner>.json`,
 * app-private, excluded from backups, deleted with the institution).
 *
 * The owner is the Blackboard account key (hashed, as for the catalog) or
 * [LOCAL_OWNER] while no account has been identified; the first identified
 * account adopts a local calendar. Writes are atomic (temporary file, sync,
 * rename). Room was evaluated and not used: a timetable is a few hundred
 * records read whole, and the rest of Lectra stores its data as files.
 */
class CalendarStore(private val root: File) {

    /**
     * Blocking: call off the main thread. Recovers from an interrupted save:
     * a leftover temporary file is ignored while the saved file exists, and
     * used only when the saved file is missing (the rename fallback below).
     */
    fun load(institutionId: String, owner: String): CalendarData {
        synchronized(LOCK) {
            val file = file(owner)
            val tmp = tmpFile(file)
            val stored = read(file, institutionId)
            if (stored != null) return stored.copy(owner = owner)
            if (!file.exists() && tmp.isFile) {
                val recovered = read(tmp, institutionId)
                if (recovered != null) {
                    tmp.renameTo(file)
                    return recovered.copy(owner = owner)
                }
            }
            return CalendarData(institutionId, owner)
        }
    }

    private fun read(file: File, institutionId: String): CalendarData? {
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return null
        val json = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull() ?: return null
        val data = runCatching { CalendarCodec.decode(json) }.getOrNull()?.takeIf { it.institutionId == institutionId } ?: return null
        // Remove previously stored invitations without rewriting unrelated calendar fields.
        if (CalendarCodec.sanitizeClassLinks(json)) runCatching { write(file, json) }
        return data
    }

    /**
     * Blocking. Atomic replace: the new content is written to a temporary
     * file and synced to disk, then renamed over the saved file (atomic on
     * the same file system), so an interruption leaves either the old or the
     * new calendar, never half of one. Saves are serialized.
     */
    fun save(data: CalendarData) = synchronized(LOCK) {
        root.mkdirs()
        write(file(data.owner), CalendarCodec.encode(data))
    }

    private fun write(file: File, json: JSONObject) {
        val tmp = tmpFile(file)
        tmp.outputStream().use { out ->
            out.write(json.toString().toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun delete(owner: String) = synchronized(LOCK) {
        val file = file(owner)
        file.delete()
        tmpFile(file).delete()
    }

    private fun tmpFile(file: File) = File(root, file.name + ".tmp")

    /**
     * The calendar to show for [owner]: its own file, or the local calendar
     * imported before any Blackboard account was identified (moved to it).
     */
    fun loadAdopting(institutionId: String, owner: String): CalendarData {
        synchronized(LOCK) {
            if (owner != LOCAL_OWNER && !file(owner).isFile && file(LOCAL_OWNER).isFile) {
                val local = load(institutionId, LOCAL_OWNER)
                save(local.copy(owner = owner))
                delete(LOCAL_OWNER)
            }
            return load(institutionId, owner)
        }
    }

    private fun file(owner: String): File {
        require(owner.matches(OWNER)) { "Invalid calendar owner" }
        return File(root, "$owner.json")
    }

    companion object {
        const val LOCAL_OWNER = "local"

        /** A calendar file is a few hundred KB at most; anything far larger is not read. */
        private const val MAX_FILE_BYTES = 8L * 1024 * 1024

        /** One lock for every calendar file of the app: saves never interleave. */
        private val LOCK = Any()
        private val OWNER = Regex("[a-z0-9]{1,32}")
    }
}

/** JSON encoding of [CalendarData] (schema 1). Unknown or malformed entries are skipped, never guessed. */
object CalendarCodec {
    private const val SCHEMA = 1

    fun encode(data: CalendarData): JSONObject = JSONObject().apply {
        put("schema", SCHEMA)
        put("institutionId", data.institutionId)
        put("events", JSONArray().apply { data.events.forEach { put(event(it)) } })
        put("notes", JSONArray().apply { data.notes.forEach { put(note(it)) } })
        put("revisions", JSONArray().apply { data.revisions.forEach { put(revision(it)) } })
        // Added for Join class; older builds ignore the key (same schema, additive).
        if (data.moduleLinks.isNotEmpty()) put("moduleLinks", JSONArray().apply { data.moduleLinks.forEach { put(moduleLink(it)) } })
    }

    fun decode(json: JSONObject): CalendarData? {
        if (json.optInt("schema") != SCHEMA) return null
        val institutionId = json.optString("institutionId").ifEmpty { return null }
        return CalendarData(
            institutionId = institutionId,
            owner = "",
            events = json.optJSONArray("events").objects().mapNotNull { runCatching { event(it) }.getOrNull() },
            notes = json.optJSONArray("notes").objects().mapNotNull { runCatching { note(it) }.getOrNull() },
            revisions = json.optJSONArray("revisions").objects().mapNotNull { runCatching { revision(it) }.getOrNull() },
            moduleLinks = json.optJSONArray("moduleLinks").objects().mapNotNull { runCatching { moduleLink(it) }.getOrNull() }
                .filterNot { it.isEmpty }.distinctBy { it.moduleCode },
        )
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun JSONObject.str(name: String): String? = if (has(name) && !isNull(name)) optString(name) else null

    private fun details(d: EventDetails) = JSONObject().apply {
        put("date", d.date.toString())
        d.start?.let { put("start", it.toString()) }
        d.end?.let { put("end", it.toString()) }
        put("zone", d.zone.id)
        put("title", d.title)
        put("kind", d.kind.name)
        d.moduleCode?.let { put("moduleCode", it) }
        d.moduleName?.let { put("moduleName", it) }
        d.sessionCode?.let { put("sessionCode", it) }
        d.sessionNumber?.let { put("sessionNumber", it) }
        d.lecturer?.let { put("lecturer", it) }
        d.location?.let { put("location", it) }
        put("delivery", d.delivery.name)
        put("audience", d.audience.name)
        d.classType?.let { put("classType", it) }
    }

    private fun details(o: JSONObject) = EventDetails(
        date = LocalDate.parse(o.getString("date")),
        start = o.str("start")?.let(LocalTime::parse),
        end = o.str("end")?.let(LocalTime::parse),
        zone = ZoneId.of(o.getString("zone")),
        title = o.getString("title"),
        kind = EventKind.valueOf(o.getString("kind")),
        moduleCode = o.str("moduleCode"),
        moduleName = o.str("moduleName"),
        sessionCode = o.str("sessionCode"),
        sessionNumber = if (o.has("sessionNumber")) o.getInt("sessionNumber") else null,
        lecturer = o.str("lecturer"),
        location = o.str("location"),
        delivery = Delivery.valueOf(o.getString("delivery")),
        audience = Audience.valueOf(o.getString("audience")),
        classType = o.str("classType"),
    )

    private fun corrections(c: Corrections) = JSONObject().apply {
        c.date?.let { put("date", it.toString()) }
        c.start?.let { put("start", it.toString()) }
        c.end?.let { put("end", it.toString()) }
        c.title?.let { put("title", it) }
        c.lecturer?.let { put("lecturer", it) }
        c.location?.let { put("location", it) }
        c.delivery?.let { put("delivery", it.name) }
    }

    private fun corrections(o: JSONObject?) = if (o == null) Corrections.NONE else Corrections(
        date = o.str("date")?.let(LocalDate::parse),
        start = o.str("start")?.let(LocalTime::parse),
        end = o.str("end")?.let(LocalTime::parse),
        title = o.str("title"),
        lecturer = o.str("lecturer"),
        location = o.str("location"),
        delivery = o.str("delivery")?.let(Delivery::valueOf),
    )

    private fun event(e: CalendarEvent) = JSONObject().apply {
        put("id", e.id)
        put("key", e.key)
        put("series", e.series)
        put("source", details(e.source))
        put("confidence", JSONObject().apply { e.confidence.forEach { (field, c) -> put(field.name, c.name) } })
        if (!e.corrections.isEmpty) put("corrections", corrections(e.corrections))
        put("status", e.status.name)
        put("page", e.page)
        put("firstRevision", e.firstRevision)
        put("lastChangedRevision", e.lastChangedRevision)
        e.removedRevision?.let { put("removedRevision", it) }
        e.missingSinceRevision?.let { put("missingSinceRevision", it) }
        if (!e.links.isEmpty) {
            put(
                "links",
                JSONObject().apply {
                    e.links.courseId?.let { put("courseId", it) }
                    e.links.recordingId?.let { put("recordingId", it) }
                    putClassUrl(e.links.classUrl)
                },
            )
        }
    }

    private fun event(o: JSONObject): CalendarEvent {
        val confidence = o.optJSONObject("confidence")?.let { c ->
            c.keys().asSequence().mapNotNull { k ->
                runCatching { EventField.valueOf(k) to Confidence.valueOf(c.getString(k)) }.getOrNull()
            }.toMap()
        }.orEmpty()
        val links = o.optJSONObject("links")?.let { l ->
            EventLinks(
                courseId = l.str("courseId"),
                recordingId = l.str("recordingId"),
                classUrl = classUrl(l),
            )
        } ?: EventLinks()
        return CalendarEvent(
            id = o.getString("id"),
            key = o.getString("key"),
            series = o.getString("series"),
            source = details(o.getJSONObject("source")),
            confidence = confidence,
            corrections = corrections(o.optJSONObject("corrections")),
            status = EventStatus.valueOf(o.getString("status")),
            page = o.optInt("page"),
            firstRevision = o.getString("firstRevision"),
            lastChangedRevision = o.getString("lastChangedRevision"),
            removedRevision = o.str("removedRevision"),
            missingSinceRevision = o.str("missingSinceRevision"),
            links = links,
        )
    }

    private fun moduleLink(m: ModuleLink) = JSONObject().apply {
        put("moduleCode", m.moduleCode)
        m.courseId?.let { put("courseId", it) }
        m.courseName?.let { put("courseName", it) }
        putClassUrl(m.classUrl)
        put("updatedAt", m.updatedAt)
    }

    /** Values written by Lectra are validated again on reading: a file is never trusted blindly. */
    private fun moduleLink(o: JSONObject) = ModuleLink(
        moduleCode = o.getString("moduleCode").also { require(it.length in 1..32) },
        courseId = o.str("courseId")?.takeIf { it.matches(COURSE_ID) },
        courseName = o.str("courseName")?.take(200),
        classUrl = classUrl(o),
        updatedAt = o.optLong("updatedAt"),
    )

    private val COURSE_ID = Regex("_[0-9]{1,12}_1")

    private fun classUrl(o: JSONObject): ClassUrl? {
        val url = o.str("classUrl")?.let(ClassLinks::normalize) ?: return null
        val origin = runCatching { ClassUrl.Origin.valueOf(o.getString("classUrlOrigin")) }.getOrNull() ?: return null
        return ClassUrl(url, origin)
    }

    private fun JSONObject.putClassUrl(link: ClassUrl?) {
        val url = link?.url?.let(ClassLinks::normalize) ?: return
        put("classUrl", url)
        put("classUrlOrigin", link.origin.name)
    }

    internal fun sanitizeClassLinks(json: JSONObject): Boolean {
        val holders = json.optJSONArray("events").objects().mapNotNull { it.optJSONObject("links") } +
            json.optJSONArray("moduleLinks").objects()
        var changed = false
        holders.filter { it.has("classUrl") }.forEach { holder ->
            val link = classUrl(holder)
            if (link == null || holder.str("classUrl") != link.url) {
                holder.remove("classUrl")
                holder.remove("classUrlOrigin")
                holder.putClassUrl(link)
                changed = true
            }
        }
        return changed
    }

    private fun note(n: DayNote) = JSONObject().apply {
        put("date", n.date.toString())
        put("kind", n.kind.name)
        put("label", n.label)
        put("series", n.series)
    }

    private fun note(o: JSONObject) = DayNote(LocalDate.parse(o.getString("date")), DayNoteKind.valueOf(o.getString("kind")), o.getString("label"), o.getString("series"))

    private fun revision(r: ImportRevision) = JSONObject().apply {
        put("id", r.id)
        put("importedAt", r.importedAt)
        put("fileName", r.fileName)
        put("sha256", r.sha256)
        put("sizeBytes", r.sizeBytes)
        put("pageCount", r.pageCount)
        put("parserId", r.parserId)
        put("series", r.series)
        r.title?.let { put("title", it) }
        r.publishedOn?.let { put("publishedOn", it.toString()) }
        r.firstDate?.let { put("firstDate", it.toString()) }
        r.lastDate?.let { put("lastDate", it.toString()) }
        put("added", r.added)
        put("changed", r.changed)
        put("removed", r.removed)
        put("kept", r.kept)
        put("unchanged", r.unchanged)
    }

    private fun revision(o: JSONObject) = ImportRevision(
        id = o.getString("id"),
        importedAt = o.getLong("importedAt"),
        fileName = o.getString("fileName"),
        sha256 = o.getString("sha256"),
        sizeBytes = o.optInt("sizeBytes"),
        pageCount = o.optInt("pageCount"),
        parserId = o.getString("parserId"),
        series = o.getString("series"),
        title = o.str("title"),
        publishedOn = o.str("publishedOn")?.let(LocalDate::parse),
        firstDate = o.str("firstDate")?.let(LocalDate::parse),
        lastDate = o.str("lastDate")?.let(LocalDate::parse),
        added = o.optInt("added"),
        changed = o.optInt("changed"),
        removed = o.optInt("removed"),
        kept = o.optInt("kept"),
        unchanged = o.optInt("unchanged"),
    )
}
