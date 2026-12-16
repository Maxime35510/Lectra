package com.lectra.app.calendar.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Calendar data model (Calendar milestone 1). Pure Kotlin, unit-tested on the
 * JVM. Every value comes from a document the student imported or from the
 * student's own correction: nothing is invented. A missing value stays null
 * and is shown as missing.
 */

enum class EventKind(val label: String) {
    LECTURE("Lecture"),
    TUTORIAL("Tutorial"),
    LAB("Lab"),
    WORKSHOP("Workshop"),
    ACTIVITY("Student activity"),
    OTHER("Class"),
    ;

    /** Lectures, tutorials and labs are the classes of a module; workshops and activities are additional. */
    val isModuleClass: Boolean get() = this == LECTURE || this == TUTORIAL || this == LAB
}

enum class Delivery(val label: String) {
    IN_PERSON("In person"),
    ONLINE("Online"),
    UNKNOWN("Not stated"),
}

enum class Audience(val label: String?) {
    ALL_STUDENTS("All students"),
    NEW_STUDENTS("New students only"),
    UNSPECIFIED(null),
}

/** How sure the parser is of one field. */
enum class Confidence { HIGH, MEDIUM, LOW, MISSING }

/** Fields of an event that can be uncertain and corrected by the student. */
enum class EventField(val label: String) {
    DATE("Date"),
    START("Start time"),
    END("End time"),
    TITLE("Title"),
    MODULE("Module"),
    LECTURER("Lecturer"),
    LOCATION("Location"),
    DELIVERY("In person or online"),
    KIND("Type"),
}

/** Event values as read from the timetable (or corrected). Times are wall-clock times in [zone]. */
data class EventDetails(
    val date: LocalDate,
    val start: LocalTime?,
    val end: LocalTime?,
    val zone: ZoneId,
    val title: String,
    val kind: EventKind,
    val moduleCode: String? = null,
    val moduleName: String? = null,
    /** The timetable's own identifier of the class, e.g. `CU_Tri999_FT_901XY_S01_Lec/1`. */
    val sessionCode: String? = null,
    /** Session number read from [sessionCode]; never computed when the timetable does not give it. */
    val sessionNumber: Int? = null,
    val lecturer: String? = null,
    val location: String? = null,
    val delivery: Delivery = Delivery.UNKNOWN,
    val audience: Audience = Audience.UNSPECIFIED,
    /** The timetable's own wording of the class type ("Lecture", "For new students only"...). */
    val classType: String? = null,
) {
    /** Explicit instant of the start, in the event's own time zone; null when the timetable gives no time. */
    val startsAt: ZonedDateTime? get() = start?.let { date.atTime(it).atZone(zone) }
    val endsAt: ZonedDateTime? get() = end?.let { e -> start?.let { s -> date.atTime(e).atZone(zone).let { if (e.isBefore(s)) it.plusDays(1) else it } } ?: date.atTime(e).atZone(zone) }
}

/** The student's own corrections. A null field keeps the timetable's value. */
data class Corrections(
    val date: LocalDate? = null,
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val title: String? = null,
    val lecturer: String? = null,
    val location: String? = null,
    val delivery: Delivery? = null,
) {
    val isEmpty: Boolean get() = this == NONE

    fun fields(): Set<EventField> = buildSet {
        if (date != null) add(EventField.DATE)
        if (start != null) add(EventField.START)
        if (end != null) add(EventField.END)
        if (title != null) add(EventField.TITLE)
        if (lecturer != null) add(EventField.LECTURER)
        if (location != null) add(EventField.LOCATION)
        if (delivery != null) add(EventField.DELIVERY)
    }

    fun applyTo(details: EventDetails): EventDetails = details.copy(
        date = date ?: details.date,
        start = start ?: details.start,
        end = end ?: details.end,
        title = title ?: details.title,
        lecturer = lecturer ?: details.lecturer,
        location = location ?: details.location,
        delivery = delivery ?: details.delivery,
    )

    companion object {
        val NONE = Corrections()
    }
}

/**
 * Links of an event to Blackboard, prepared for Calendar milestones 3 and 4
 * and empty in milestone 1. Lectra never invents a class URL and never
 * assumes that a scheduled class has a recording.
 */
data class EventLinks(
    /** Blackboard course (module) the event belongs to, once matched from the student's own catalog. */
    val courseId: String? = null,
    /** Class meeting address: from an official source, or typed by the student. */
    val classUrl: ClassUrl? = null,
    /** Published recording of this class, once Blackboard shows one. */
    val recordingId: String? = null,
) {
    val isEmpty: Boolean get() = courseId == null && classUrl == null && recordingId == null
}

data class ClassUrl(val url: String, val origin: Origin) {
    enum class Origin { OFFICIAL, ENTERED_BY_STUDENT }
}

/**
 * The student's links for one module of the timetable (Join class): the
 * Blackboard course it belongs to, confirmed by the student from their own
 * catalog, and an optional class address the student typed. Stored per
 * module code, so a newer timetable keeps them for every class of the module.
 * Never filled by Lectra on its own.
 */
data class ModuleLink(
    /** Module code as printed in the timetable (`901XY`). */
    val moduleCode: String,
    /** Blackboard course ID (`_12345_1`) of the student's own catalog, or null. */
    val courseId: String? = null,
    /** Course name as Blackboard shows it, for display only. */
    val courseName: String? = null,
    /** Class address the student entered for this module (validated, https only). */
    val classUrl: ClassUrl? = null,
    val updatedAt: Long = 0,
) {
    val isEmpty: Boolean get() = courseId == null && classUrl == null
}

enum class EventStatus {
    ACTIVE,

    /** Removed by a newer, complete timetable that the student confirmed. Kept for history, hidden. */
    REMOVED,
}

data class CalendarEvent(
    /** Stable ID (institution + timetable series + event key): kept across re-imports for future links. */
    val id: String,
    /** Identity of the event within its timetable series (session code, or activity + date). */
    val key: String,
    /** Timetable series this event comes from (one programme and cohort of one format). */
    val series: String,
    val source: EventDetails,
    val confidence: Map<EventField, Confidence> = emptyMap(),
    val corrections: Corrections = Corrections.NONE,
    val status: EventStatus = EventStatus.ACTIVE,
    /** Page of the document the event was read from (1-based). */
    val page: Int = 0,
    val firstRevision: String,
    val lastChangedRevision: String,
    val removedRevision: String? = null,
    /** Revision of a newer timetable that did not contain this event while looking incomplete: the event was kept. */
    val missingSinceRevision: String? = null,
    val links: EventLinks = EventLinks(),
) {
    val details: EventDetails get() = corrections.applyTo(source)

    /** Fields still uncertain after the student's corrections. */
    val uncertainFields: Set<EventField>
        get() = confidence.filter { (field, c) -> (c == Confidence.LOW || c == Confidence.MISSING) && field !in corrections.fields() }.keys

    val needsReview: Boolean get() = uncertainFields.isNotEmpty()
}

enum class DayNoteKind(val label: String) {
    PUBLIC_HOLIDAY("Public holiday"),
    BREAK("Break"),
    ASSESSMENT_PERIOD("Assessment period"),
    KEY_DATE("Key date"),
}

/** A day without classes (holiday, break) or a key date of the term: never an event. */
data class DayNote(val date: LocalDate, val kind: DayNoteKind, val label: String, val series: String)

/** One confirmed import of a timetable document. */
data class ImportRevision(
    val id: String,
    val importedAt: Long,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Int,
    val pageCount: Int,
    val parserId: String,
    val series: String,
    /** Title of the timetable (programme, cohort) as printed. */
    val title: String?,
    /** "Last updated" date printed on the timetable, when it has one. */
    val publishedOn: LocalDate?,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    val added: Int,
    val changed: Int,
    val removed: Int,
    val kept: Int,
    val unchanged: Int,
)

/** All calendar data of one student (institution + account). */
data class CalendarData(
    val institutionId: String,
    val owner: String,
    val events: List<CalendarEvent> = emptyList(),
    val notes: List<DayNote> = emptyList(),
    val revisions: List<ImportRevision> = emptyList(),
    /** The student's module links (Join class), one per module code. */
    val moduleLinks: List<ModuleLink> = emptyList(),
) {
    fun moduleLink(moduleCode: String?): ModuleLink? = moduleCode?.let { code -> moduleLinks.firstOrNull { it.moduleCode == code } }

    /** Blackboard course of [event]: its own link, else its module's. */
    fun courseIdFor(event: CalendarEvent): String? = event.links.courseId ?: moduleLink(event.details.moduleCode)?.courseId

    /** Class address of [event]: its own, else its module's. Never invented. */
    fun classUrlFor(event: CalendarEvent): ClassUrl? = event.links.classUrl ?: moduleLink(event.details.moduleCode)?.classUrl

    /** Replaces (or removes, when empty) the link of [link]'s module. */
    fun withModuleLink(link: ModuleLink): CalendarData =
        copy(moduleLinks = moduleLinks.filterNot { it.moduleCode == link.moduleCode } + listOfNotNull(link.takeUnless { it.isEmpty }))

    val activeEvents: List<CalendarEvent> get() = events.filter { it.status == EventStatus.ACTIVE }
    val lastRevision: ImportRevision? get() = revisions.lastOrNull()

    fun eventsOn(date: LocalDate): List<CalendarEvent> =
        activeEvents.filter { it.details.date == date }.sortedWith(compareBy({ it.details.start ?: LocalTime.MIN }, { it.details.title }))

    fun notesOn(date: LocalDate): List<DayNote> = notes.filter { it.date == date }
}
