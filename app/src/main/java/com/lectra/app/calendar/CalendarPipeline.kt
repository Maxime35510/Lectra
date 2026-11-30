package com.lectra.app.calendar

import com.lectra.app.calendar.document.DocumentExtractors
import com.lectra.app.calendar.document.ExtractedPage
import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.importing.DocumentInfo
import com.lectra.app.calendar.importing.ImportPlan
import com.lectra.app.calendar.importing.ImportPlanner
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.parse.ParseContext
import com.lectra.app.calendar.parse.ParsedEvent
import com.lectra.app.calendar.parse.TimetableParsers
import java.time.LocalDate

/**
 * The calendar import pipeline, end to end and on the phone only:
 * document → extraction → layout and table recognition → format parser →
 * normalization and validation → duplicate and update detection → plan.
 * Nothing is stored until the student confirms the plan.
 */
object CalendarPipeline {
    /** Durations of the stages of one import, in milliseconds (measurements only, no content). */
    data class Timings(var extractMs: Long = 0, var parseMs: Long = 0, var planMs: Long = 0)

    fun prepare(document: ImportedDocument, context: ParseContext, existing: CalendarData, timings: Timings? = null): ImportPlan {
        var t = System.nanoTime()
        fun lap(): Long = ((System.nanoTime() - t) / 1_000_000).also { t = System.nanoTime() }
        val extracted = DocumentExtractors.extract(document, context.budget)
        timings?.extractMs = lap()
        val parsed = TimetableParsers.parse(extracted, context)
        timings?.parseMs = lap()
        val plan = ImportPlanner.plan(existing, parsed, DocumentInfo(document.displayName, document.sha256, document.sizeBytes))
        timings?.planMs = lap()
        return plan
    }
}

/*
 * Interfaces prepared for the next calendar milestones. They have no
 * implementation in milestone 1 and nothing in the app pretends otherwise.
 */

/** Milestone 2: text recognition of scanned or photographed timetables, on the phone. */
interface OcrEngine {
    fun recognize(pageImage: ByteArray, pageNumber: Int): ExtractedPage
}

/** Milestone 3: events of the institution's own Blackboard calendar, read in the student's session. */
interface BlackboardCalendarSource {
    suspend fun events(institutionId: String, from: LocalDate, to: LocalDate): List<ParsedEvent>
}

/** Milestone 3: the official meeting address of a class, when the institution publishes one. Never invented. */
interface ClassLinkResolver {
    suspend fun officialUrl(event: CalendarEvent): String?
}

/** Milestone 3: configurable reminders before classes. */
interface ClassReminderScheduler {
    fun schedule(events: List<CalendarEvent>, minutesBefore: Int)
    fun cancelAll()
}

/**
 * Milestone 4: the published recording of a class, once Blackboard shows one
 * in the student's catalog. A scheduled class is never assumed to have a
 * recording; acquisition keeps every rule of the Recording Engine.
 */
interface RecordingMatcher {
    fun recordingFor(event: CalendarEvent): String?
}
