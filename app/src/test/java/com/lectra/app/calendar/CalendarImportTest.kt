package com.lectra.app.calendar

import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.importing.ImportPlan
import com.lectra.app.calendar.importing.ImportPlanner
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.Corrections
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventField
import com.lectra.app.calendar.model.EventStatus
import com.lectra.app.calendar.parse.ParseContext
import com.lectra.app.calendar.store.CalendarCodec
import com.lectra.app.calendar.store.CalendarStore
import com.lectra.app.institution.KnownInstitutions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalTime
import java.time.ZoneId

class CalendarImportTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val psbId = KnownInstitutions.PSB_ACADEMY_ID
    private val context = ParseContext(psbId, ZoneId.of("Asia/Singapore"), ZoneId.of("Europe/Paris"))

    private fun plan(existing: CalendarData, bytes: ByteArray, name: String = "timetable.pdf"): ImportPlan =
        CalendarPipeline.prepare(ImportedDocument(name, bytes), context, existing)

    private fun confirm(existing: CalendarData, plan: ImportPlan, now: Long = 1_000): CalendarData =
        ImportPlanner.apply(existing, plan, ImportPlanner.nextRevisionId(existing), now)

    private val empty = CalendarData(psbId, "local")
    private val v1 = SyntheticTimetablePdf.term()

    @Test
    fun firstImportAddsEverythingWithProvenance() {
        val plan = plan(empty, v1)
        assertTrue(plan.isFirstImport)
        assertEquals(18, plan.added.size)
        val data = confirm(empty, plan)
        assertEquals(18, data.activeEvents.size)
        val revision = data.revisions.single()
        assertEquals("r1", revision.id)
        assertEquals("timetable.pdf", revision.fileName)
        assertEquals(64, revision.sha256.length)
        assertEquals(3, revision.pageCount)
        assertEquals("2026-11-25", revision.publishedOn.toString())
        assertEquals(18, revision.added)
        assertTrue(data.activeEvents.all { it.firstRevision == "r1" && it.id.startsWith("ev-") && it.page in 1..3 })
        assertEquals(data.activeEvents.size, data.activeEvents.map { it.id }.distinct().size)
    }

    @Test
    fun reimportingTheSameFileChangesNothing() {
        val once = confirm(empty, plan(empty, v1))
        val again = plan(once, v1)
        assertTrue(again.upToDate)
        assertEquals("r1", again.sameFileAs?.id)
        assertEquals(18, again.unchanged.size)
        val twice = confirm(once, again)
        assertEquals(18, twice.activeEvents.size)
        assertEquals(once.activeEvents.map { it.id }, twice.activeEvents.map { it.id })
    }

    @Test
    fun aReExportedCopyWithTheSameClassesIsNotADuplicate() {
        val once = confirm(empty, plan(empty, v1))
        val copy = plan(once, SyntheticTimetablePdf.term(compressed = false, weeksPerPage = 7), "copy.pdf")
        assertNull(copy.sameFileAs)
        assertTrue(copy.upToDate)
    }

    @Test
    fun aNewerTimetableShowsChangedEventsAndKeepsIds() {
        val once = confirm(empty, plan(empty, v1))
        val v2 = SyntheticTimetablePdf.term(updated = "2 December 2026", roomB = "Room 7C (EX)", timeA2 = "04:00 PM - 07:00 PM")
        val plan = plan(once, v2)
        assertEquals(0, plan.added.size)
        assertEquals(0, plan.removed.size)
        val roomChanges = plan.changed.filter { EventField.LOCATION in it.fields }
        assertEquals(4, roomChanges.size) // module B lectures in room B (one of the five is online)
        val timeChange = plan.changed.single { EventField.START in it.fields }
        assertEquals("CU_Tri901_FT_901XY_S02_Lec/1", timeChange.after.details.sessionCode)
        val twice = confirm(once, plan)
        val moved = twice.activeEvents.single { it.source.sessionCode == "CU_Tri901_FT_901XY_S02_Lec/1" }
        assertEquals(LocalTime.of(16, 0), moved.details.start)
        assertEquals(once.activeEvents.single { it.source.sessionCode == moved.source.sessionCode }.id, moved.id)
        assertEquals("r2", moved.lastChangedRevision)
        assertEquals("r1", moved.firstRevision)
        assertEquals(2, twice.revisions.size)
        assertEquals("2026-12-02", twice.lastRevision?.publishedOn.toString())
    }

    @Test
    fun removedClassesOfACompleteTimetableAreShownThenRemovedOnConfirmation() {
        val once = confirm(empty, plan(empty, v1))
        // The same seven weeks, with module B's lecture 7 gone: complete and covering its date.
        val without = SyntheticTimetablePdf.build(
            SyntheticTimetablePdf.Spec(
                modules = listOf(SyntheticTimetablePdf.MODULE_A, SyntheticTimetablePdf.MODULE_B),
                keyDates = listOf(Triple("ORIENTATION", "30 November, 2026", "For new students only"), Triple("TERM START", "30 November, 2026", null)),
                weeks = termWeeks().map { w -> w.copy(slots = w.slots.filterNot { it.title.contains("902XY_S07") }) },
                weeksPerPage = 3,
            ),
        )
        val plan = plan(once, without)
        assertEquals(1, plan.removed.size)
        assertEquals("CU_Tri901_FT_902XY_S07_Lec/1", plan.removed.single().source.sessionCode)
        assertTrue(plan.kept.isEmpty())
        val after = confirm(once, plan)
        assertEquals(17, after.activeEvents.size)
        val gone = after.events.single { it.status == EventStatus.REMOVED }
        assertEquals("r2", gone.removedRevision)
        // Listed again later: back with the same ID.
        val back = confirm(after, plan(after, v1))
        assertEquals(gone.id, back.activeEvents.single { it.source.sessionCode == gone.source.sessionCode }.id)
    }

    @Test
    fun anIncompleteTimetableNeverDeletesClasses() {
        val once = confirm(empty, plan(empty, v1))
        val shorter = plan(once, SyntheticTimetablePdf.term(dropLastWeek = true))
        // The last week is outside what the shorter document covers: kept, not removed.
        assertTrue(shorter.removed.isEmpty())
        assertEquals(4, shorter.kept.size)
        assertTrue(shorter.keptReason!!.contains("outside the dates"))
        val after = confirm(once, shorter)
        assertEquals(18, after.activeEvents.size)
        assertEquals(4, after.activeEvents.count { it.missingSinceRevision == "r2" })
    }

    @Test
    fun aMuchSmallerTimetableIsTreatedAsIncomplete() {
        val once = confirm(empty, plan(empty, v1))
        val tiny = SyntheticTimetablePdf.build(
            SyntheticTimetablePdf.Spec(modules = listOf(SyntheticTimetablePdf.MODULE_A), weeks = termWeeks().take(7).map { w -> w.copy(slots = w.slots.take(1)) }),
        )
        val plan = plan(once, tiny)
        assertTrue(plan.removed.isEmpty())
        assertTrue(plan.kept.isNotEmpty())
        assertTrue(plan.keptReason!!.contains("incomplete"))
    }

    @Test
    fun correctionsSurviveReimportsAndTimetableChanges() {
        val once = confirm(empty, plan(empty, v1))
        val target = once.activeEvents.first { it.source.moduleCode == "902XY" && it.source.delivery == Delivery.IN_PERSON }
        val corrected = ImportPlanner.correct(once, target.id, Corrections(location = "Lab 3", delivery = Delivery.IN_PERSON))
        val v2 = SyntheticTimetablePdf.term(roomB = "Room 7C (EX)")
        val plan = plan(corrected, v2)
        val change = plan.changed.single { it.before.id == target.id }
        assertEquals(setOf(EventField.LOCATION), change.correctionsKept)
        val after = confirm(corrected, plan)
        val event = after.activeEvents.single { it.id == target.id }
        assertEquals("Room 7C (EX)", event.source.location)
        assertEquals("Lab 3", event.details.location)
    }

    @Test
    fun correctionsMadeInThePreviewAreApplied() {
        val plan = plan(empty, v1)
        val key = plan.added.first().key
        val withFix = plan.withCorrection(key, Corrections(title = "Renamed"))
        val data = confirm(empty, withFix)
        assertEquals("Renamed", data.activeEvents.single { it.key == key }.details.title)
        assertEquals(plan.added.first().details.title, data.activeEvents.single { it.key == key }.source.title)
    }

    @Test
    fun anotherTimetableSeriesIsLeftUntouched() {
        val once = confirm(empty, plan(empty, v1))
        val other = SyntheticTimetablePdf.build(
            SyntheticTimetablePdf.Spec(
                titleLines = listOf("Example University", "Diploma in", "Data Science", "Cohort  777", "PT EX DIP DS"),
                modules = listOf(SyntheticTimetablePdf.Module("777ZZ", "Statistics", "Kim Ng")),
                weeks = listOf(
                    SyntheticTimetablePdf.Week(1, java.time.LocalDate.of(2027, 2, 1), 1, listOf(SyntheticTimetablePdf.lecture("777ZZ", 1, 1, 0, "09:00 AM - 12:00 PM", "Kim Ng", "Room 1"))),
                ),
            ),
        )
        val plan = plan(once, other)
        assertNotEquals(plan.series, once.activeEvents.first().series)
        assertTrue(plan.removed.isEmpty() && plan.kept.isEmpty())
        val after = confirm(once, plan)
        assertEquals(19, after.activeEvents.size)
    }

    // ------------------------------------------------------------ storage

    @Test
    fun storeRoundTripsEverything() {
        val data = confirm(empty, plan(empty, v1)).let { ImportPlanner.correct(it, it.activeEvents[3].id, Corrections(start = LocalTime.of(9, 0), title = "Fixed")) }
        val store = CalendarStore(folder.newFolder("psb"))
        store.save(data)
        val loaded = store.load(psbId, "local")
        assertEquals(data, loaded)
        assertEquals(data, CalendarCodec.decode(JSONObject(CalendarCodec.encode(data).toString()))!!.copy(owner = "local"))
    }

    @Test
    fun storesAreIsolatedPerInstitutionAndAccount() {
        val psbDir = folder.newFolder("institutions", "psb-academy", "calendar")
        val otherDir = folder.newFolder("institutions", "i-0000000000000001", "calendar")
        val data = confirm(empty, plan(empty, v1)).copy(owner = "aaaa1111")
        CalendarStore(psbDir).save(data)
        assertTrue(CalendarStore(psbDir).load(psbId, "bbbb2222").events.isEmpty())
        assertTrue(CalendarStore(otherDir).load("i-0000000000000001", "aaaa1111").events.isEmpty())
        // A file copied into another institution's folder is not accepted for it.
        psbDir.resolve("aaaa1111.json").copyTo(otherDir.resolve("aaaa1111.json"))
        assertTrue(CalendarStore(otherDir).load("i-0000000000000001", "aaaa1111").events.isEmpty())
        assertEquals(18, CalendarStore(psbDir).load(psbId, "aaaa1111").activeEvents.size)
    }

    @Test
    fun theFirstIdentifiedAccountAdoptsALocalCalendar() {
        val dir = folder.newFolder("cal")
        val store = CalendarStore(dir)
        store.save(confirm(empty, plan(empty, v1)))
        val adopted = store.loadAdopting(psbId, "aaaa1111")
        assertEquals(18, adopted.activeEvents.size)
        assertEquals("aaaa1111", adopted.owner)
        assertFalse(dir.resolve("local.json").exists())
        // A second account does not inherit it.
        assertTrue(store.loadAdopting(psbId, "bbbb2222").events.isEmpty())
    }

    @Test
    fun corruptedOrForeignFilesLoadAsEmpty() {
        val dir = folder.newFolder("bad")
        dir.resolve("local.json").writeText("{not json")
        assertTrue(CalendarStore(dir).load(psbId, "local").events.isEmpty())
        dir.resolve("local.json").writeText("""{"schema":99,"institutionId":"psb-academy"}""")
        assertTrue(CalendarStore(dir).load(psbId, "local").events.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun ownerKeysAreValidated() {
        CalendarStore(folder.newFolder("x")).load(psbId, "../escape")
    }

    private fun termWeeks(): List<SyntheticTimetablePdf.Week> = SyntheticTimetablePdf.termWeeks()
}
