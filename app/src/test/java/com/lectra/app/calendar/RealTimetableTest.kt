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
import java.time.LocalDate
import java.util.Properties
import java.time.ZoneId

/**
 * Checks against the owner's real timetable PDF, which is never committed.
 * Runs only when `LECTRA_REAL_TIMETABLE` points to the file on the developer's
 * PC; skipped everywhere else (CI included). Prints counts only.
 *
 * The owner's expected results are not in the repository either: they are read
 * from the local properties file named by `LECTRA_REAL_TIMETABLE_EXPECTED`
 * (keys below). Without it, only the general invariants are checked.
 */
class RealTimetableTest {
    private fun parse(): ParsedTimetable? {
        val file = System.getenv("LECTRA_REAL_TIMETABLE")?.let(::File)?.takeIf { it.isFile } ?: return null
        val doc = DocumentExtractors.extract(ImportedDocument("real.pdf", file.readBytes()))
        return TimetableParsers.parse(doc, ParseContext(KnownInstitutions.PSB_ACADEMY_ID, ZoneId.of("Asia/Singapore"), ZoneId.of("Europe/Paris")))
    }

    private fun expected(): Properties? =
        System.getenv("LECTRA_REAL_TIMETABLE_EXPECTED")?.let(::File)?.takeIf { it.isFile }
            ?.let { f -> Properties().apply { f.reader(Charsets.UTF_8).use(::load) } }

    @Test
    fun matchesTheOwnersExpectedCounts() {
        val t = parse()
        assumeTrue("LECTRA_REAL_TIMETABLE not set", t != null)
        t!!
        val lectures = t.events.filter { it.details.kind == EventKind.LECTURE }
        // General invariants: holidays and breaks are not lectures; no class URL;
        // no duplicates from the repeated header.
        assertTrue(t.events.none { com.lectra.app.calendar.parse.TextValues.dayNoteKind(it.details.title) != null })
        assertTrue(t.events.none { (it.details.location ?: "").contains("http") })
        assertEquals(t.events.size, t.events.map { it.key }.distinct().size)
        assertEquals(0, t.duplicatesMerged)
        assertEquals(ZoneId.of("Asia/Singapore"), t.zone)

        val e = expected() ?: return
        fun int(key: String) = e.getProperty(key)?.trim()?.toInt()
        fun date(key: String) = e.getProperty(key)?.trim()?.let(LocalDate::parse)
        int("weeks")?.let { assertEquals(it, t.weeks) }
        date("coverageStart")?.let { assertEquals(it, t.coverageStart) }
        date("coverageEnd")?.let { assertEquals(it, t.coverageEnd) }
        int("lectures")?.let { assertEquals(it, lectures.size) }
        int("inPerson")?.let { assertEquals(it, lectures.count { l -> l.details.delivery == Delivery.IN_PERSON }) }
        int("online")?.let { assertEquals(it, lectures.count { l -> l.details.delivery == Delivery.ONLINE }) }
        // Additional workshops and student activities, separate from lectures.
        int("otherEvents")?.let { assertEquals(it, t.events.count { ev -> !ev.details.kind.isModuleClass }) }
        for (key in e.stringPropertyNames()) {
            val value = e.getProperty(key).trim()
            when {
                // module.<code>=<lecture count>
                key.startsWith("module.") ->
                    assertEquals(key, value.toInt(), lectures.count { it.details.moduleCode == key.removePrefix("module.") })
                // sessions.<code>=<lecture numbers present>: missing numbers are reported, never invented.
                key.startsWith("sessions.") ->
                    assertEquals(key, value.split(',').map { it.trim().toInt() }, lectures.filter { it.details.moduleCode == key.removePrefix("sessions.") }.map { it.details.sessionNumber })
                // lecturesOn.<date>=<count>, for example two distinct lectures of one module on one day.
                key.startsWith("lecturesOn.") ->
                    assertEquals(key, value.toInt(), lectures.count { it.details.date == LocalDate.parse(key.removePrefix("lecturesOn.")) })
                // activityAndOnlineLectureOn.<date>=true
                key.startsWith("activityAndOnlineLectureOn.") -> {
                    val events = t.events.filter { it.details.date == LocalDate.parse(key.removePrefix("activityAndOnlineLectureOn.")) }
                    assertEquals(key, 1, events.count { it.details.kind == EventKind.ACTIVITY })
                    assertEquals(key, 1, events.count { it.details.kind == EventKind.LECTURE && it.details.delivery == Delivery.ONLINE })
                }
                // reportedIssue=<text of an expected issue>
                key == "reportedIssue" -> assertTrue(key, t.issues.any { it.message.contains(value) })
            }
        }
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
