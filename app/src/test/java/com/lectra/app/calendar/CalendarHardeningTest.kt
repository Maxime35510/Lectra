package com.lectra.app.calendar

import com.lectra.app.calendar.document.DocumentException
import com.lectra.app.calendar.document.DocumentExtractors
import com.lectra.app.calendar.document.ImportBudget
import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.importing.ImportPlanner
import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.Corrections
import com.lectra.app.calendar.parse.ParseContext
import com.lectra.app.calendar.store.CalendarStore
import com.lectra.app.institution.KnownInstitutions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater

/** Checks added by the pre-merge review of Calendar milestone 1: limits, interruptions, time zones. */
class CalendarHardeningTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val psb = KnownInstitutions.PSB_ACADEMY_ID

    private fun reason(bytes: ByteArray, budget: ImportBudget = ImportBudget()): DocumentException.Reason {
        try {
            DocumentExtractors.extract(ImportedDocument("t.pdf", bytes), budget)
        } catch (e: DocumentException) {
            return e.reason
        }
        fail("expected a DocumentException")
        throw IllegalStateException()
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        d.setInput(bytes)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun pdfWithStream(dict: String, data: ByteArray, extra: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(
            ("%PDF-1.5\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n" +
                "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Contents 4 0 R >> endobj\n$extra" +
                "4 0 obj << $dict /Length ${data.size} >>\nstream\n").toByteArray(Charsets.ISO_8859_1),
        )
        out.write(data)
        out.write("\nendstream\nendobj\ntrailer << /Root 1 0 R >>\n%%EOF".toByteArray(Charsets.ISO_8859_1))
        return out.toByteArray()
    }

    // ------------------------------------------------------------ extraction limits

    @Test
    fun aDecompressionBombStopsAtTheStreamLimit() {
        val bomb = deflate(ByteArray(40 * 1024 * 1024)) // about 40 KB that inflate to 40 MB
        assertTrue(bomb.size < 100_000)
        assertEquals(DocumentException.Reason.LIMIT, reason(pdfWithStream("/Filter /FlateDecode", bomb)))
    }

    @Test
    fun aForgedObjectCountIsNeverAllocated() {
        val objStm = "5 0 obj << /Type /ObjStm /N 2000000000 /First 4 /Length 9 >>\nstream\n6 0 <<>>\nendstream\nendobj\n"
        val content = "BT /F1 12 Tf 1 0 0 1 10 100 Tm (Hi) Tj ET".toByteArray()
        // Must not throw OutOfMemoryError: the text is still read or the file is refused cleanly.
        try {
            DocumentExtractors.extract(ImportedDocument("t.pdf", pdfWithStream("", content, objStm)))
        } catch (_: DocumentException) {
        }
    }

    @Test
    fun aReferenceCycleThroughAnObjectStreamEnds() {
        // The object stream's own /N points to an object packed inside it.
        val packed = "7 0 8 3 7 0 R"
        val objStm = "5 0 obj << /Type /ObjStm /N 7 0 R /First 8 /Length ${packed.length} >>\nstream\n$packed\nendstream\nendobj\n"
        val content = "BT /F1 12 Tf 1 0 0 1 10 100 Tm (Hi) Tj ET".toByteArray()
        try {
            DocumentExtractors.extract(ImportedDocument("t.pdf", pdfWithStream("", content, objStm)))
        } catch (_: DocumentException) {
        }
    }

    @Test
    fun aDocumentThatTakesTooLongIsStopped() {
        var now = 0L
        // Each clock read moves 30 seconds forward: the 20-second budget is exceeded at the first read.
        val budget = ImportBudget(clock = { now.also { now += 30_000_000_000L } })
        assertEquals(DocumentException.Reason.LIMIT, reason(SyntheticTimetablePdf.term(), budget))
    }

    @Test
    fun aCancelledImportStops() {
        val budget = ImportBudget(cancelled = { true })
        assertEquals(DocumentException.Reason.CANCELLED, reason(SyntheticTimetablePdf.term(), budget))
    }

    @Test
    fun hundredsOfWeekdayRowsAreNotATimetable() {
        val weeks = (0 until 70).map { SyntheticTimetablePdf.Week(it + 1, java.time.LocalDate.of(2026, 11, 30).plusWeeks(it.toLong()), 1, emptyList()) }
        val pdf = SyntheticTimetablePdf.build(SyntheticTimetablePdf.Spec(modules = listOf(SyntheticTimetablePdf.MODULE_A), weeks = weeks, weeksPerPage = 70))
        val doc = DocumentExtractors.extract(ImportedDocument("t.pdf", pdf))
        try {
            com.lectra.app.calendar.parse.TimetableParsers.parse(doc, ParseContext(psb, ZoneId.of("Asia/Singapore"), ZoneId.of("Asia/Singapore")))
            fail("expected a limit")
        } catch (e: DocumentException) {
            assertEquals(DocumentException.Reason.LIMIT, e.reason)
        }
    }

    @Test
    fun theSizeLimitIsTenMegabytes() {
        assertEquals(10 * 1024 * 1024, ImportedDocument.MAX_BYTES)
        val big = ByteArray(ImportedDocument.MAX_BYTES + 1).also { "%PDF-1.7".toByteArray().copyInto(it) }
        assertEquals(DocumentException.Reason.TOO_LARGE, reason(big))
    }

    // ------------------------------------------------------------ persistence

    private fun imported(): CalendarData {
        val empty = CalendarData(psb, "aaaa1111")
        val plan = CalendarPipeline.prepare(
            ImportedDocument("t.pdf", SyntheticTimetablePdf.term()),
            ParseContext(psb, ZoneId.of("Asia/Singapore"), ZoneId.of("Asia/Singapore")),
            empty,
        )
        return ImportPlanner.apply(empty, plan, "r1", 1)
    }

    @Test
    fun aSaveInterruptedBeforeTheRenameKeepsTheLastCalendar() {
        val dir = folder.newFolder("cal")
        val store = CalendarStore(dir)
        val data = imported()
        store.save(data)
        // Interrupted while writing the next version: a half-written temporary file is left behind.
        dir.resolve("aaaa1111.json.tmp").writeText("{\"schema\":1,\"institutionId\":\"psb-ac")
        assertEquals(data, store.load(psb, "aaaa1111"))
        // The next save replaces the leftover.
        store.save(data.copy(notes = emptyList()))
        assertTrue(store.load(psb, "aaaa1111").notes.isEmpty())
        assertFalse(dir.resolve("aaaa1111.json.tmp").exists())
    }

    @Test
    fun aSaveInterruptedBetweenDeleteAndRenameIsRecovered() {
        val dir = folder.newFolder("cal")
        val store = CalendarStore(dir)
        val data = imported()
        store.save(data)
        // The rename fallback deleted the saved file, then the process died: only the complete temporary file is left.
        dir.resolve("aaaa1111.json").renameTo(dir.resolve("aaaa1111.json.tmp"))
        assertEquals(data, store.load(psb, "aaaa1111"))
        assertTrue(dir.resolve("aaaa1111.json").isFile)
        assertFalse(dir.resolve("aaaa1111.json.tmp").exists())
    }

    @Test
    fun concurrentSavesNeverCorruptTheFile() {
        val dir = folder.newFolder("cal")
        val store = CalendarStore(dir)
        val base = imported()
        val pool = Executors.newFixedThreadPool(8)
        repeat(64) { i ->
            pool.submit {
                val target = base.events[i % base.events.size]
                store.save(ImportPlanner.correct(base, target.id, Corrections(title = "Edit $i")))
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        val loaded = store.load(psb, "aaaa1111")
        assertEquals(base.events.size, loaded.events.size)
        assertEquals(1, loaded.events.count { !it.corrections.isEmpty })
    }

    // ------------------------------------------------------------ time zones

    @Test
    fun anUnknownInstitutionNeverGetsPsbsZoneSilently() {
        val paris = ZoneId.of("Europe/Paris")
        val plan = CalendarPipeline.prepare(
            ImportedDocument("t.pdf", SyntheticTimetablePdf.term()),
            ParseContext("i-0000000000000001", com.lectra.app.calendar.parse.TimetableParsers.institutionZone("i-0000000000000001", null), paris),
            CalendarData("i-0000000000000001", "local"),
        )
        assertEquals(paris, plan.parsed.zone)
        assertTrue(plan.parsed.events.all { it.details.zone == paris })
        assertNotEquals(ZoneId.of("Asia/Singapore"), plan.parsed.zone)
        assertTrue(plan.parsed.needsZoneConfirmation)
    }

    @Test
    fun theStudentConfirmsOrChangesTheZoneAndKeepsPreviewCorrections() {
        val paris = ZoneId.of("Europe/Paris")
        val empty = CalendarData("i-0000000000000001", "local")
        val plan = CalendarPipeline.prepare(
            ImportedDocument("t.pdf", SyntheticTimetablePdf.term()),
            ParseContext("i-0000000000000001", null, paris),
            empty,
        ).let { it.withCorrection(it.added.first().key, Corrections(title = "Mine")) }
        val confirmed = plan.withZone(empty, paris)
        assertFalse(confirmed.parsed.needsZoneConfirmation)
        assertTrue(confirmed.parsed.zoneChosen)
        val london = plan.withZone(empty, ZoneId.of("Europe/London"))
        assertTrue(london.parsed.events.all { it.details.zone == ZoneId.of("Europe/London") })
        assertEquals("Mine", london.corrections.values.single().title)
        // Wall-clock times are kept: 15:30 stays 15:30 in the chosen zone.
        assertEquals(plan.parsed.events.map { it.details.start }, london.parsed.events.map { it.details.start })
        assertTrue(london.parsed.issues.none { it.message.startsWith("The timetable gives no time zone") })
    }

    @Test
    fun psbNeedsNoZoneConfirmation() {
        val plan = CalendarPipeline.prepare(
            ImportedDocument("t.pdf", SyntheticTimetablePdf.term()),
            ParseContext(psb, com.lectra.app.calendar.parse.TimetableParsers.institutionZone(psb, psb), ZoneId.of("Europe/Paris")),
            CalendarData(psb, "local"),
        )
        assertEquals(ZoneId.of("Asia/Singapore"), plan.parsed.zone)
        assertFalse(plan.parsed.needsZoneConfirmation)
    }
}

class MonthPagesTest {
    @Test
    fun monthPagesRoundTrip() {
        val months = listOf(java.time.YearMonth.of(2000, 1), java.time.YearMonth.of(2026, 11), java.time.YearMonth.of(2027, 1), java.time.YearMonth.of(2099, 12))
        for (m in months) assertEquals(m, com.lectra.app.ui.calendar.monthOf(com.lectra.app.ui.calendar.pageOf(m)))
        // Next page is next month, across a year boundary.
        val dec = com.lectra.app.ui.calendar.pageOf(java.time.YearMonth.of(2026, 12))
        assertEquals(java.time.YearMonth.of(2027, 1), com.lectra.app.ui.calendar.monthOf(dec + 1))
        // Out of range months are clamped, never a crash.
        assertEquals(0, com.lectra.app.ui.calendar.pageOf(java.time.YearMonth.of(1990, 5)))
    }
}
