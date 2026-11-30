package com.lectra.app.calendar.importing

import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.Corrections
import com.lectra.app.calendar.model.EventDetails
import com.lectra.app.calendar.model.EventField
import com.lectra.app.calendar.model.EventStatus
import com.lectra.app.calendar.model.ImportRevision
import com.lectra.app.calendar.parse.ParsedEvent
import com.lectra.app.calendar.parse.ParsedTimetable
import java.security.MessageDigest

/** Provenance of an imported document (never its content). */
data class DocumentInfo(val fileName: String, val sha256: String, val sizeBytes: Int)

data class EventChange(
    val before: CalendarEvent,
    val after: ParsedEvent,
    val fields: Set<EventField>,
    /** Changed fields the student had corrected: the correction is kept. */
    val correctionsKept: Set<EventField>,
)

/**
 * What confirming an import would do, shown in the preview before anything
 * is written: new, changed, unchanged and removed events. Events missing
 * from an incomplete or ambiguous timetable are kept, never deleted.
 */
data class ImportPlan(
    val parsed: ParsedTimetable,
    val document: DocumentInfo,
    /** Series the import belongs to (the stored one when the title changed but the classes match). */
    val series: String,
    /** An earlier import of exactly this file, if any. */
    val sameFileAs: ImportRevision?,
    val added: List<ParsedEvent>,
    val changed: List<EventChange>,
    val unchanged: List<CalendarEvent>,
    /** Absent from a complete newer timetable: removed when the student confirms. */
    val removed: List<CalendarEvent>,
    /** Absent from a timetable that looks incomplete, or outside the dates it covers: kept. */
    val kept: List<CalendarEvent>,
    val keptReason: String?,
    /** Corrections the student made in the preview, by event key. */
    val corrections: Map<String, Corrections> = emptyMap(),
) {
    val isFirstImport: Boolean get() = changed.isEmpty() && unchanged.isEmpty() && removed.isEmpty() && kept.isEmpty()
    val hasChanges: Boolean get() = added.isNotEmpty() || changed.isNotEmpty() || removed.isNotEmpty() || corrections.isNotEmpty()
    val upToDate: Boolean get() = !hasChanges && kept.isEmpty()

    /** Re-plans with another time zone, keeping the corrections made in the preview. */
    fun withZone(existing: CalendarData, zone: java.time.ZoneId): ImportPlan =
        ImportPlanner.plan(existing, parsed.withZone(zone), document).copy(corrections = corrections)

    fun withCorrection(key: String, correction: Corrections): ImportPlan =
        copy(corrections = if (correction.isEmpty) corrections - key else corrections + (key to correction))
}

/**
 * Duplicate detection, timetable update detection and import versioning.
 * Pure functions over [CalendarData]; unit-tested on the JVM.
 */
object ImportPlanner {

    fun plan(existing: CalendarData, parsed: ParsedTimetable, document: DocumentInfo): ImportPlan {
        val series = resolveSeries(existing, parsed)
        val current = existing.events.filter { it.series == series }
        val active = current.filter { it.status == EventStatus.ACTIVE }.associateBy { it.key }
        val added = ArrayList<ParsedEvent>()
        val changed = ArrayList<EventChange>()
        val unchanged = ArrayList<CalendarEvent>()
        for (event in parsed.events) {
            val before = active[event.key]
            if (before == null) {
                added.add(event)
                continue
            }
            val fields = differences(before.source, event.details)
            if (fields.isEmpty()) unchanged.add(before) else changed.add(EventChange(before, event, fields, fields intersect before.corrections.fields()))
        }
        val incomingKeys = parsed.events.map { it.key }.toSet()
        val missing = active.values.filter { it.key !in incomingKeys }
        val complete = isComplete(parsed, active.size)
        val removed = ArrayList<CalendarEvent>()
        val kept = ArrayList<CalendarEvent>()
        for (event in missing) {
            val covered = parsed.coverageStart != null && parsed.coverageEnd != null &&
                !event.source.date.isBefore(parsed.coverageStart) && !event.source.date.isAfter(parsed.coverageEnd)
            if (complete && covered) removed.add(event) else kept.add(event)
        }
        val keptReason = when {
            kept.isEmpty() -> null
            !complete -> "The new timetable looks incomplete, so classes it does not list are kept."
            else -> "These classes are outside the dates the new timetable covers, so they are kept."
        }
        val sameFile = existing.revisions.lastOrNull { it.sha256 == document.sha256 && it.series == series }
        return ImportPlan(parsed, document, series, sameFile, added, changed, unchanged, removed, kept, keptReason)
    }

    /**
     * A timetable is complete enough to remove classes when it has no errors,
     * every character was read, and it is not much smaller than what is stored.
     */
    fun isComplete(parsed: ParsedTimetable, storedActive: Int): Boolean =
        !parsed.hasErrors && parsed.events.isNotEmpty() && parsed.events.size * 2 >= storedActive &&
            parsed.issues.none { it.message.contains("could not be read") }

    /** Same series when the key matches, or when most classes match a stored series (its title changed). */
    private fun resolveSeries(existing: CalendarData, parsed: ParsedTimetable): String {
        val stored = existing.activeEvents.groupBy { it.series }
        if (parsed.series in stored) return parsed.series
        val incoming = parsed.events.map { it.key }.toSet()
        if (incoming.isEmpty()) return parsed.series
        val best = stored.maxByOrNull { (_, events) -> events.count { it.key in incoming } } ?: return parsed.series
        val overlap = best.value.count { it.key in incoming }
        return if (overlap * 2 >= minOf(best.value.size, incoming.size) && overlap > 0) best.key else parsed.series
    }

    fun differences(a: EventDetails, b: EventDetails): Set<EventField> = buildSet {
        if (a.date != b.date) add(EventField.DATE)
        if (a.start != b.start) add(EventField.START)
        if (a.end != b.end) add(EventField.END)
        if (a.title != b.title) add(EventField.TITLE)
        if (a.moduleCode != b.moduleCode || a.moduleName != b.moduleName) add(EventField.MODULE)
        if (a.lecturer != b.lecturer) add(EventField.LECTURER)
        if (a.location != b.location) add(EventField.LOCATION)
        if (a.delivery != b.delivery) add(EventField.DELIVERY)
        if (a.kind != b.kind || a.classType != b.classType || a.audience != b.audience) add(EventField.KIND)
        if (a.zone != b.zone) add(EventField.START)
    }

    /** Applies a confirmed plan as a new import revision. Nothing outside the plan's series changes. */
    fun apply(existing: CalendarData, plan: ImportPlan, revisionId: String, now: Long): CalendarData {
        val parsed = plan.parsed
        val series = plan.series
        val byKey = existing.events.filter { it.series == series }.associateBy { it.key }.toMutableMap()
        val others = existing.events.filter { it.series != series }

        fun correctionFor(key: String, base: Corrections): Corrections = plan.corrections[key]?.let { merge(base, it) } ?: base

        for (event in plan.added) {
            val previous = byKey[event.key] // a class removed earlier and listed again keeps its ID
            byKey[event.key] = CalendarEvent(
                id = previous?.id ?: eventId(existing.institutionId, series, event.key),
                key = event.key,
                series = series,
                source = event.details,
                confidence = event.confidence,
                corrections = correctionFor(event.key, previous?.corrections ?: Corrections.NONE),
                page = event.page,
                firstRevision = previous?.firstRevision ?: revisionId,
                lastChangedRevision = revisionId,
                links = previous?.links ?: com.lectra.app.calendar.model.EventLinks(),
            )
        }
        for (change in plan.changed) {
            byKey[change.before.key] = change.before.copy(
                source = change.after.details,
                confidence = change.after.confidence,
                page = change.after.page,
                corrections = correctionFor(change.before.key, change.before.corrections),
                lastChangedRevision = revisionId,
                missingSinceRevision = null,
            )
        }
        val incoming = parsed.events.associateBy { it.key }
        for (event in plan.unchanged) {
            byKey[event.key] = event.copy(
                confidence = incoming[event.key]?.confidence ?: event.confidence,
                corrections = correctionFor(event.key, event.corrections),
                missingSinceRevision = null,
            )
        }
        for (event in plan.removed) byKey[event.key] = event.copy(status = EventStatus.REMOVED, removedRevision = revisionId)
        for (event in plan.kept) byKey[event.key] = event.copy(missingSinceRevision = event.missingSinceRevision ?: revisionId)

        val complete = isComplete(parsed, existing.activeEvents.count { it.series == series })
        val notes = existing.notes.filter { it.series != series } + if (complete) {
            parsed.notes.map { it.copy(series = series) }
        } else {
            (existing.notes.filter { it.series == series } + parsed.notes.map { it.copy(series = series) }).distinct()
        }
        val revision = ImportRevision(
            id = revisionId,
            importedAt = now,
            fileName = plan.document.fileName,
            sha256 = plan.document.sha256,
            sizeBytes = plan.document.sizeBytes,
            pageCount = parsed.pageCount,
            parserId = parsed.parserId,
            series = series,
            title = parsed.title,
            publishedOn = parsed.publishedOn,
            firstDate = parsed.coverageStart ?: parsed.firstDate,
            lastDate = parsed.coverageEnd ?: parsed.lastDate,
            added = plan.added.size,
            changed = plan.changed.size,
            removed = plan.removed.size,
            kept = plan.kept.size,
            unchanged = plan.unchanged.size,
        )
        return existing.copy(
            events = (others + byKey.values).sortedWith(compareBy({ it.source.date }, { it.source.start }, { it.key })),
            notes = notes.sortedWith(compareBy({ it.date }, { it.kind })),
            revisions = existing.revisions + revision,
        )
    }

    /** Saves a correction made by the student after import. */
    fun correct(existing: CalendarData, eventId: String, correction: Corrections): CalendarData =
        existing.copy(events = existing.events.map { if (it.id == eventId) it.copy(corrections = correction) else it })

    private fun merge(base: Corrections, update: Corrections) = Corrections(
        date = update.date ?: base.date,
        start = update.start ?: base.start,
        end = update.end ?: base.end,
        title = update.title ?: base.title,
        lecturer = update.lecturer ?: base.lecturer,
        location = update.location ?: base.location,
        delivery = update.delivery ?: base.delivery,
    )

    /** Stable, opaque event ID (institution + series + key), ready for future Blackboard links. */
    fun eventId(institutionId: String, series: String, key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$institutionId|$series|$key".toByteArray(Charsets.UTF_8))
        return "ev-" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun nextRevisionId(existing: CalendarData): String = "r" + ((existing.revisions.mapNotNull { it.id.removePrefix("r").toIntOrNull() }.maxOrNull() ?: 0) + 1)
}
