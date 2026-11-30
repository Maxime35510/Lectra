package com.lectra.app.calendar

import com.lectra.app.calendar.document.DocumentExtractors
import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.model.Audience
import com.lectra.app.calendar.model.Confidence
import com.lectra.app.calendar.model.DayNoteKind
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventField
import com.lectra.app.calendar.model.EventKind
import com.lectra.app.calendar.parse.EventNormalizer
import com.lectra.app.calendar.parse.IssueLevel
import com.lectra.app.calendar.parse.ParseContext
import com.lectra.app.calendar.parse.ParsedTimetable
import com.lectra.app.calendar.parse.TextValues
import com.lectra.app.calendar.parse.TimetableFormatException
import com.lectra.app.calendar.parse.TimetableParsers
import com.lectra.app.institution.KnownInstitutions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TimetableParsingTest {
    private val sgt = ZoneId.of("Asia/Singapore")
    private val psb = ParseContext(KnownInstitutions.PSB_ACADEMY_ID, sgt, ZoneId.of("Europe/Paris"))

    private fun parse(bytes: ByteArray, context: ParseContext = psb): ParsedTimetable =
        TimetableParsers.parse(DocumentExtractors.extract(ImportedDocument("t.pdf", bytes)), context)

    private val term by lazy { parse(SyntheticTimetablePdf.term()) }
    private val lectures get() = term.events.filter { it.details.kind == EventKind.LECTURE }

    // ------------------------------------------------------------ text values

    @Test
    fun readsDates() {
        assertEquals(LocalDate.of(2026, 11, 23), TextValues.date("23 November, 2026")?.toLocalDate())
        assertEquals(LocalDate.of(2027, 1, 4), TextValues.date("Mon 4 Jan 2027")?.toLocalDate())
        assertEquals(LocalDate.of(2027, 3, 14), TextValues.date("March 14, 2027")?.toLocalDate())
        assertEquals(LocalDate.of(2026, 9, 1), TextValues.date("1 Sept 2026")?.toLocalDate())
        assertEquals(LocalDate.of(2026, 11, 3), TextValues.date("03/11/2026", dayFirst = true)?.toLocalDate())
        assertEquals(LocalDate.of(2026, 3, 11), TextValues.date("03/11/2026", dayFirst = false)?.toLocalDate())
        assertNull(TextValues.date("31 February, 2026")?.toLocalDate())
        assertNull(TextValues.date("Session 1"))
        assertNull(TextValues.date("12 November")?.toLocalDate())
        assertEquals(LocalDate.of(2027, 11, 12), TextValues.date("12 November")?.toLocalDate(2027))
    }

    @Test
    fun readsTimeRanges() {
        val r = TextValues.timeRange("03:30 PM - 06:30 PM")!!
        assertEquals(LocalTime.of(15, 30), r.start)
        assertEquals(LocalTime.of(18, 30), r.end)
        assertFalse(r.inferredMeridiem)
        assertEquals(LocalTime.of(12, 0), TextValues.timeRange("12:00 PM - 03:00 PM")!!.start)
        assertEquals(LocalTime.of(9, 30), TextValues.timeRange("09:30 AM - 11:30 AM")!!.start)
        assertEquals(LocalTime.of(15, 30), TextValues.timeRange("15:30–18:30")!!.start)
        val inferred = TextValues.timeRange("11:00 - 1:00 pm")!!
        assertEquals(LocalTime.of(11, 0), inferred.start)
        assertEquals(LocalTime.of(13, 0), inferred.end)
        assertTrue(inferred.inferredMeridiem)
        assertNull(TextValues.timeRange("Lecture"))
        assertNull(TextValues.timeRange("1-2"))
        assertNull(TextValues.timeRange("25:00 - 26:00"))
    }

    @Test
    fun recognisesDeliveryKindsAudiencesAndDaysWithoutClasses() {
        assertEquals(Delivery.ONLINE, TextValues.delivery("Online Learning"))
        assertEquals(Delivery.IN_PERSON, TextValues.delivery("Room 5A (EX)"))
        assertEquals(Delivery.UNKNOWN, TextValues.delivery(" "))
        assertEquals(EventKind.LECTURE, TextValues.kind("Lecture", "Lec", null))
        assertEquals(EventKind.WORKSHOP, TextValues.kind("For new students only", null, "Reference Workshop"))
        assertEquals(EventKind.ACTIVITY, TextValues.kind("For all students", null, "Student Services"))
        assertEquals(Audience.NEW_STUDENTS, TextValues.audience("For new students only"))
        assertEquals(Audience.ALL_STUDENTS, TextValues.audience("For all students"))
        assertEquals(DayNoteKind.PUBLIC_HOLIDAY, TextValues.dayNoteKind("Public Holiday: Christmas Day"))
        assertEquals(DayNoteKind.BREAK, TextValues.dayNoteKind("Mid-Term Break"))
        assertEquals(DayNoteKind.ASSESSMENT_PERIOD, TextValues.dayNoteKind("Assessment &/or Exam Week"))
        assertNull(TextValues.dayNoteKind("Reference Workshop"))
    }

    @Test
    fun readsSessionCodesWithoutInventingNumbers() {
        val code = EventNormalizer.sessionCode("CU_Tri999_FT_901XY_S01_Lec/1")!!
        assertEquals("901XY", code.module)
        assertEquals(1, code.number)
        assertEquals("Lec", code.typeToken)
        assertNull(EventNormalizer.sessionCode("Reference Workshop"))
    }

    // ------------------------------------------------------------ the synthetic PSB-format term

    @Test
    fun countsLecturesPerModuleAndDelivery() {
        assertEquals(15, lectures.size)
        assertEquals(10, lectures.count { it.details.moduleCode == "901XY" })
        assertEquals(5, lectures.count { it.details.moduleCode == "902XY" })
        assertEquals(12, lectures.count { it.details.delivery == Delivery.IN_PERSON })
        assertEquals(3, lectures.count { it.details.delivery == Delivery.ONLINE })
        assertEquals(7, term.weeks)
        assertEquals(LocalDate.of(2026, 11, 30), term.coverageStart)
        assertEquals(LocalDate.of(2027, 1, 17), term.coverageEnd)
        assertEquals(LocalDate.of(2026, 11, 25), term.publishedOn)
        assertEquals(sgt, term.zone)
        assertFalse(term.zoneAssumed)
        assertFalse(term.hasErrors)
    }

    @Test
    fun keepsWorkshopsAndActivitiesSeparateFromLectures() {
        val others = term.events.filter { !it.details.kind.isModuleClass }
        assertEquals(listOf("Reference Workshop", "Student Services - Orientation Talk", "Student Services - Well-Being"), others.map { it.details.title })
        assertEquals(EventKind.WORKSHOP, others[0].details.kind)
        assertEquals(Delivery.ONLINE, others[0].details.delivery)
        assertEquals(Audience.NEW_STUDENTS, others[0].details.audience)
        assertEquals(Audience.NEW_STUDENTS, others[1].details.audience)
        assertEquals(Audience.ALL_STUDENTS, others[2].details.audience)
        // No lecturer is expected for activities: not flagged.
        assertTrue(others.none { it.confidence[EventField.LECTURER] == Confidence.MISSING })
    }

    @Test
    fun dayWithActivitiesAndOnlineLecturesKeepsBothSessions() {
        val day = term.events.filter { it.details.date == LocalDate.of(2026, 12, 8) }
        assertEquals(listOf(LocalTime.of(9, 30), LocalTime.of(15, 30)), day.map { it.details.start })
        assertEquals(EventKind.ACTIVITY, day[0].details.kind)
        assertEquals(Delivery.ONLINE, day[1].details.delivery)
        assertEquals("CU_Tri901_FT_901XY_S03_Lec/1", day[1].details.sessionCode)
    }

    @Test
    fun twoLecturesOfOneModuleOnTheSameDayStayDistinct() {
        val monday = lectures.filter { it.details.date == LocalDate.of(2026, 12, 21) }
        assertEquals(listOf(6, 7), monday.map { it.details.sessionNumber })
        assertEquals(listOf(LocalTime.of(12, 0), LocalTime.of(15, 30)), monday.map { it.details.start })
        assertEquals(2, monday.map { it.key }.distinct().size)
    }

    @Test
    fun missingSessionNumbersAreReportedNeverInvented() {
        val b = lectures.filter { it.details.moduleCode == "902XY" }.map { it.details.sessionNumber }
        assertEquals(listOf(1, 2, 4, 5, 7), b)
        val info = term.issues.single { it.message.contains("Network Defence") }
        assertEquals(IssueLevel.INFO, info.level)
        assertEquals("Network Defence (902XY): lectures 3 and 6 are not in this timetable.", info.message)
    }

    @Test
    fun crossesIntoTheNextYear() {
        val a9 = lectures.single { it.details.sessionCode == "CU_Tri901_FT_901XY_S09_Lec/1" }
        assertEquals(LocalDate.of(2027, 1, 11), a9.details.date)
        assertEquals("2027-01-11T15:30+08:00[Asia/Singapore]", a9.details.startsAt.toString())
    }

    @Test
    fun holidaysAndBreaksAreDayNotesNotEvents() {
        assertTrue(term.events.none { TextValues.dayNoteKind(it.details.title) != null })
        assertEquals(DayNoteKind.PUBLIC_HOLIDAY, term.notes.single { it.date == LocalDate.of(2026, 12, 25) }.kind)
        assertEquals(4, term.notes.count { it.kind == DayNoteKind.BREAK })
        assertEquals("Public Holiday: New Year’s Day", term.notes.single { it.date == LocalDate.of(2027, 1, 1) }.label)
        assertTrue(term.events.none { it.details.date == LocalDate.of(2026, 12, 25) })
    }

    @Test
    fun repeatedPageHeadersDoNotDuplicateAnything() {
        val onePage = parse(SyntheticTimetablePdf.term(weeksPerPage = 7))
        val threePages = parse(SyntheticTimetablePdf.term(weeksPerPage = 3))
        assertEquals(1, onePage.pageCount)
        assertEquals(3, threePages.pageCount)
        assertEquals(onePage.events.map { it.key to it.details }, threePages.events.map { it.key to it.details })
        assertEquals(2, threePages.modules.size)
        assertEquals(onePage.notes, threePages.notes)
        assertEquals(2, threePages.notes.count { it.kind == DayNoteKind.KEY_DATE })
        assertEquals(listOf("Orientation (for new students only)", "Term start"), threePages.notes.filter { it.kind == DayNoteKind.KEY_DATE }.map { it.label })
    }

    @Test
    fun noClassUrlIsInvented() {
        assertTrue(term.events.none { e -> listOfNotNull(e.details.location, e.details.title).any { it.contains("http") } })
    }

    @Test
    fun readsModuleLegendAndSeries() {
        assertEquals(listOf("901XY", "902XY"), term.modules.map { it.code })
        assertEquals("Distributed Systems", term.modules[0].name)
        assertEquals("Alex Morgan Tan", term.modules[0].lecturer)
        assertEquals("psb-weekly-grid-v1:ft-ex-bsc-ac-cohort-901-902", term.series)
        assertTrue(term.title!!.contains("Applied Computing"))
        assertEquals("Distributed Systems", lectures.first().details.title)
    }

    @Test
    fun allFieldsOfAWellFormedLectureAreCertain() {
        val first = lectures.first()
        assertTrue(first.confidence.values.all { it == Confidence.HIGH })
        assertEquals(LocalDate.of(2026, 12, 1), first.details.date)
        assertEquals("Alex Tan", first.details.lecturer)
        assertEquals("Room 5A (EX)", first.details.location)
    }

    @Test
    fun datesWithoutYearFollowTheTimetableForwardAndAreMarkedMedium() {
        val t = parse(SyntheticTimetablePdf.term(datesWithYear = false))
        val jan = t.events.single { it.details.sessionCode == "CU_Tri901_FT_901XY_S09_Lec/1" }
        assertEquals(LocalDate.of(2027, 1, 11), jan.details.date)
        assertEquals(Confidence.MEDIUM, jan.confidence[EventField.DATE])
        assertEquals(term.events.map { it.key }, t.events.map { it.key })
    }

    @Test
    fun otherInstitutionsAreWarnedAndUseThePhoneZone() {
        val t = parse(SyntheticTimetablePdf.term(), ParseContext("i-0000000000000001", null, ZoneId.of("Europe/Paris")))
        assertTrue(t.zoneAssumed)
        assertEquals(ZoneId.of("Europe/Paris"), t.zone)
        assertTrue(t.issues.any { it.level == IssueLevel.WARNING && it.message.contains("tested with PSB Academy") })
        assertEquals(15, t.events.count { it.details.kind == EventKind.LECTURE })
    }

    @Test(expected = TimetableFormatException::class)
    fun aPdfWithoutTimetableIsRefused() {
        val content = "BT /F1 12 Tf 1 0 0 1 10 100 Tm (Just a letter) Tj ET"
        val pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n" +
            "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >> endobj\n" +
            "4 0 obj << /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n" +
            "5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF"
        parse(pdf.toByteArray())
    }
}
