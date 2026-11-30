package com.lectra.app.calendar.parse

import com.lectra.app.calendar.document.ExtractedDocument
import com.lectra.app.calendar.model.Confidence
import com.lectra.app.calendar.model.DayNote
import com.lectra.app.calendar.model.EventDetails
import com.lectra.app.calendar.model.EventField
import com.lectra.app.institution.KnownInstitutions
import java.time.LocalDate
import java.time.ZoneId

/**
 * Generic timetable parsing interfaces. One [TimetableParser] per tested
 * timetable format (PSB Academy's weekly grid first); more formats plug in
 * without changing extraction, storage or the interface.
 */

/** Information about the import that a parser may use; never a credential. */
data class ParseContext(
    val institutionId: String,
    /** Time zone of the institution when known (a tested profile), else null: the device's zone is then assumed and said so. */
    val institutionZone: ZoneId?,
    val deviceZone: ZoneId,
    /** Time and cancellation budget shared with the extraction. */
    val budget: com.lectra.app.calendar.document.ImportBudget = com.lectra.app.calendar.document.ImportBudget(),
)

enum class IssueLevel { INFO, WARNING, ERROR }

data class ParseIssue(val level: IssueLevel, val message: String, val date: LocalDate? = null)

/** An event as read from the document, before it is stored. */
data class ParsedEvent(
    val key: String,
    val details: EventDetails,
    val confidence: Map<EventField, Confidence>,
    val page: Int,
)

data class ModuleInfo(val code: String, val name: String?, val lecturer: String?)

data class ParsedTimetable(
    val parserId: String,
    /** Title printed on the timetable (institution, programme, cohort), when found. */
    val title: String?,
    /** Identity of the timetable series (same programme and cohort over successive versions). */
    val series: String,
    /** "Last updated" date printed on the document. */
    val publishedOn: LocalDate?,
    val zone: ZoneId,
    /** True when the document and the institution give no time zone and the phone's zone is used. */
    val zoneAssumed: Boolean,
    val events: List<ParsedEvent>,
    val notes: List<DayNote>,
    val modules: List<ModuleInfo>,
    val weeks: Int,
    val issues: List<ParseIssue>,
    /** Identical entries met more than once (repeated page headers, repeated rows), merged. */
    val duplicatesMerged: Int,
    val pageCount: Int,
    /** First and last day the timetable's grid covers (including days without classes). */
    val coverageStart: LocalDate? = null,
    val coverageEnd: LocalDate? = null,
    /** True once the student chose or confirmed [zone] in the preview. */
    val zoneChosen: Boolean = false,
) {
    /** The student's choice of time zone: every event's wall-clock times are kept and read in [newZone]. */
    fun withZone(newZone: ZoneId): ParsedTimetable = copy(
        zone = newZone,
        zoneAssumed = false,
        zoneChosen = true,
        events = events.map { it.copy(details = it.details.copy(zone = newZone)) },
        issues = issues.filterNot { it.message.startsWith(ZONE_ASSUMED_PREFIX) },
    )

    /** An assumed zone (no institution zone, nothing chosen) must be confirmed before import. */
    val needsZoneConfirmation: Boolean get() = zoneAssumed && !zoneChosen

    companion object {
        const val ZONE_ASSUMED_PREFIX = "The timetable gives no time zone"
    }

    val firstDate: LocalDate? get() = (events.map { it.details.date } + notes.map { it.date }).minOrNull()
    val lastDate: LocalDate? get() = (events.map { it.details.date } + notes.map { it.date }).maxOrNull()
    val hasErrors: Boolean get() = issues.any { it.level == IssueLevel.ERROR }
}

interface TimetableParser {
    val id: String

    /** Human name of the format, shown in the preview ("PSB Academy weekly timetable"). */
    val formatName: String

    /** Institutions whose real timetables this format was tested with. */
    val testedInstitutions: Set<String>

    /** 0 when the document is not in this format; higher is more certain. */
    fun score(document: ExtractedDocument): Int

    fun parse(document: ExtractedDocument, context: ParseContext): ParsedTimetable
}

class TimetableFormatException(message: String) : Exception(message)

/** Registry of timetable formats. */
object TimetableParsers {
    val all: List<TimetableParser> = listOf(PsbTimetableParser())

    fun parse(document: ExtractedDocument, context: ParseContext): ParsedTimetable {
        val best = all.map { it to it.score(document) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
            ?: throw TimetableFormatException(
                "Lectra could not recognise a timetable in this PDF. Supported today: weekly timetables with weekday columns and dated rows, as published by PSB Academy.",
            )
        val parsed = best.parse(document, context)
        if (context.institutionId in best.testedInstitutions) return parsed
        // A format recognised for another institution than the one it was tested with: say so.
        return parsed.copy(
            issues = parsed.issues + ParseIssue(
                IssueLevel.WARNING,
                "This timetable format was tested with ${best.testedInstitutions.joinToString { KnownInstitutions.byId(it)?.name ?: it }} only. Check the classes before importing.",
            ),
        )
    }

    /** Time zone of an institution's timetables: only for tested profiles. */
    fun institutionZone(institutionId: String, knownProfile: String?): ZoneId? = when (knownProfile ?: institutionId) {
        KnownInstitutions.PSB_ACADEMY_ID -> ZoneId.of("Asia/Singapore")
        else -> null
    }
}
