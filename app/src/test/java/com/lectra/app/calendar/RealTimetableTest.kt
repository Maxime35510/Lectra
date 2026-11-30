package com.lectra.app.calendar

import com.lectra.app.calendar.document.DocumentExtractors
import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventKind
import com.lectra.app.calendar.parse.ParseContext
import com.lectra.app.calendar.parse.ParsedTimetable
import com.lectra.app.calendar.parse.TimetableParsers
import com.lectra.app.institution.KnownInstitutions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

/**
 * Checks against the owner's real timetable PDF, which is never committed.
 * Runs only when `LECTRA_REAL_TIMETABLE` points to the file on the developer's
 * PC; skipped everywhere else (CI included). Prints counts only.
 */
class RealTimetableTest {
    private fun parse(): ParsedTimetable? {
        val file = System.getenv("LECTRA_REAL_TIMETABLE")?.let(::File)?.takeIf { it.isFile } ?: return null
        val doc = DocumentExtractors.extract(ImportedDocument("real.pdf", file.readBytes()))
        return TimetableParsers.parse(doc, ParseContext(KnownInstitutions.PSB_ACADEMY_ID, ZoneId.of("Asia/Singapore"), ZoneId.of("Europe/Paris")))
    }

    /** The owner's expected results for the 25 November 2026 timetable (cohort 999). */
    @Test
    fun matchesTheOwnersExpectedCounts() {
        val t = parse()
        assumeTrue("LECTRA_REAL_TIMETABLE not set", t != null)
        t!!
        val lectures = t.events.filter { it.details.kind == EventKind.LECTURE }
        assertEquals(16, t.weeks)
        assertEquals(java.time.LocalDate.of(2026, 11, 23), t.coverageStart)
        assertEquals(java.time.LocalDate.of(2027, 3, 14), t.coverageEnd)
        assertEquals(44, lectures.size)
        assertEquals(24, lectures.count { it.details.moduleCode == "901XY" })
        assertEquals(20, lectures.count { it.details.moduleCode == "902XY" })
        assertEquals(37, lectures.count { it.details.delivery == Delivery.IN_PERSON })
        assertEquals(7, lectures.count { it.details.delivery == Delivery.ONLINE })
        // Additional workshops and student activities, separate from lectures.
        assertEquals(3, t.events.count { !it.details.kind.isModuleClass })
        // 21 December: two distinct lectures of the same module.
        assertEquals(2, lectures.count { it.details.date == java.time.LocalDate.of(2026, 12, 21) })
        // 8 and 9 December: one student activity and one online lecture each.
        for (day in listOf(8, 9)) {
            val events = t.events.filter { it.details.date == java.time.LocalDate.of(2026, 12, day) }
            assertEquals(1, events.count { it.details.kind == EventKind.ACTIVITY })
            assertEquals(1, events.count { it.details.kind == EventKind.LECTURE && it.details.delivery == Delivery.ONLINE })
        }
        // Missing Network Defence numbers are reported, never invented.
        assertEquals(listOf(1, 2, 4, 5, 6, 8, 9, 10, 12, 13, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24), lectures.filter { it.details.moduleCode == "902XY" }.map { it.details.sessionNumber })
        assertTrue(t.issues.any { it.message.contains("3, 7, 11 and 14") })
        // Holidays and breaks are not lectures; no class URL; no duplicates from the repeated header.
        assertTrue(t.events.none { com.lectra.app.calendar.parse.TextValues.dayNoteKind(it.details.title) != null })
        assertTrue(t.events.none { (it.details.location ?: "").contains("http") })
        assertEquals(t.events.size, t.events.map { it.key }.distinct().size)
        assertEquals(0, t.duplicatesMerged)
        assertEquals(java.time.ZoneId.of("Asia/Singapore"), t.zone)
    }

    @Test
    fun summary() {
        val t = parse()
        assumeTrue("LECTRA_REAL_TIMETABLE not set", t != null)
        t!!
        val out = System.getenv("LECTRA_DUMP")?.let(::File) ?: return
        val lectures = t.events.filter { it.details.kind == EventKind.LECTURE }
        out.writeText(buildString {
            appendLine("title=${t.title} series=${t.series} published=${t.publishedOn} zone=${t.zone} weeks=${t.weeks} pages=${t.pageCount} dup=${t.duplicatesMerged}")
            appendLine("range=${t.firstDate}..${t.lastDate}")
            appendLine("modules=${t.modules}")
            appendLine("events=${t.events.size} lectures=${lectures.size} " + lectures.groupBy { it.details.moduleCode }.mapValues { it.value.size })
            appendLine("inPerson=${lectures.count { it.details.delivery == Delivery.IN_PERSON }} online=${lectures.count { it.details.delivery == Delivery.ONLINE }} unknown=${lectures.count { it.details.delivery == Delivery.UNKNOWN }}")
            t.events.filter { it.details.kind != EventKind.LECTURE }.forEach { appendLine("OTHER ${it.details}") }
            t.notes.forEach { appendLine("NOTE $it") }
            t.issues.forEach { appendLine("ISSUE $it") }
            t.events.forEach { e -> appendLine("${e.details.date} ${e.details.date.dayOfWeek.name.take(3)} ${e.details.start}-${e.details.end} ${e.details.sessionCode ?: e.details.title} | ${e.details.lecturer} | ${e.details.location} | ${e.details.delivery} | ${e.details.audience} | p${e.page} ${e.confidence.filterValues { it != com.lectra.app.calendar.model.Confidence.HIGH }}") }
        })
    }
}
