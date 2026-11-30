package com.lectra.app.calendar

import com.lectra.app.calendar.document.DocumentException
import com.lectra.app.calendar.document.DocumentExtractors
import com.lectra.app.calendar.document.DocumentKind
import com.lectra.app.calendar.document.ExtractionMethod
import com.lectra.app.calendar.document.ImportedDocument
import com.lectra.app.calendar.document.pdf.Encodings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PdfExtractionTest {
    private fun extract(bytes: ByteArray) = DocumentExtractors.extract(ImportedDocument("t.pdf", bytes))

    private fun reason(bytes: ByteArray): DocumentException.Reason {
        try {
            extract(bytes)
        } catch (e: DocumentException) {
            return e.reason
        }
        fail("expected a DocumentException")
        throw IllegalStateException()
    }

    @Test
    fun readsCompressedStructureWithObjectAndXrefStreams() {
        val doc = extract(SyntheticTimetablePdf.term(compressed = true))
        assertEquals(ExtractionMethod.NATIVE_TEXT, doc.method)
        assertEquals(3, doc.pages.size)
        val texts = doc.runs.map { it.text }
        assertTrue("Last updated:" in texts)
        assertTrue("CU_Tri901_FT_901XY_S01_Lec/1" in texts)
        assertEquals(0, doc.unmappedCharacters)
    }

    @Test
    fun readsClassicCrossReferenceTable() {
        val a = extract(SyntheticTimetablePdf.term(compressed = false)).runs.map { it.text to Math.round(it.x) }
        val b = extract(SyntheticTimetablePdf.term(compressed = true)).runs.map { it.text to Math.round(it.x) }
        assertEquals(a, b)
    }

    @Test
    fun mergesExcelStyleKerningPiecesIntoOneRunPerCell() {
        val runs = extract(SyntheticTimetablePdf.term()).runs
        val module = runs.first { it.text == "PSB901XY Distributed Systems" }
        assertEquals(166.9, module.x, 0.05)
        assertTrue(module.width > 40)
    }

    @Test
    fun decodesType0IdentityFontThroughToUnicode() {
        val runs = extract(SyntheticTimetablePdf.term()).runs
        assertTrue(runs.any { it.text == "30 November, 2026" })
        assertTrue(runs.any { it.text == "1 January, 2027" })
    }

    @Test
    fun decodesWinAnsiPunctuation() {
        assertTrue(extract(SyntheticTimetablePdf.term()).runs.any { it.text == "Public Holiday: New Year’s Day" })
    }

    @Test
    fun dropsTextHiddenByItsClippingRectangle() {
        val doc = extract(SyntheticTimetablePdf.term(weeksPerPage = 3))
        // "WEEK 1" exists once visibly (page 1); later pages hold it only outside their clip.
        assertEquals(1, doc.runs.count { it.text == "WEEK 1" })
    }

    @Test
    fun positionsAreTopDownWithPageOrigin() {
        val doc = extract(SyntheticTimetablePdf.term())
        val updated = doc.pages[0].runs.first { it.text == "Last updated:" }
        assertEquals(474.0, updated.x, 0.05)
        assertEquals(33.0, updated.y, 0.05)
        assertTrue(doc.pages.all { page -> page.runs.all { it.page == page.number } })
    }

    @Test
    fun refusesEncryptedPdfs() {
        assertEquals(DocumentException.Reason.ENCRYPTED, reason(SyntheticTimetablePdf.term(encrypted = true)))
        assertEquals(DocumentException.Reason.ENCRYPTED, reason(SyntheticTimetablePdf.term(encrypted = true, compressed = false)))
    }

    @Test
    fun refusesFilesThatAreNotPdfs() {
        assertEquals(DocumentException.Reason.EMPTY, reason(ByteArray(0)))
        assertEquals(DocumentException.Reason.NOT_SUPPORTED_YET, reason("hello, not a pdf".toByteArray()))
        assertEquals(DocumentKind.OFFICE_ZIP, ImportedDocument("x.xlsx", byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0)).kind)
        assertEquals(DocumentException.Reason.NOT_SUPPORTED_YET, reason(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0)))
        assertEquals(DocumentException.Reason.NOT_SUPPORTED_YET, reason(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D)))
    }

    @Test
    fun refusesOversizedFilesBeforeParsing() {
        val big = ByteArray(ImportedDocument.MAX_BYTES + 1).also { "%PDF-1.7".toByteArray().copyInto(it) }
        assertEquals(DocumentException.Reason.TOO_LARGE, reason(big))
    }

    @Test
    fun malformedAndTruncatedPdfsFailCleanly() {
        val good = SyntheticTimetablePdf.term()
        for (cut in listOf(10, 200, good.size / 3, good.size / 2, good.size - 40)) {
            try {
                extract(good.copyOf(cut))
            } catch (_: DocumentException) {
                // expected for most cuts; a clean, typed failure
            }
        }
        val garbage = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Kids [3 0 R] /Type /Pages >> endobj\n3 0 obj << /Kids [2 0 R] /Type /Pages >> endobj\n"
        assertEquals(DocumentException.Reason.INVALID, reason(garbage.toByteArray()))
        val deep = "%PDF-1.4\n1 0 obj " + "[".repeat(10_000) + " endobj\n"
        try {
            extract(deep.toByteArray())
            fail()
        } catch (_: DocumentException) {
        }
    }

    @Test
    fun pdfWithoutTextIsReportedAsScan() {
        val content = "q 100 0 0 100 0 0 cm /Im1 Do Q"
        val pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n" +
            "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Contents 4 0 R >> endobj\n" +
            "4 0 obj << /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\ntrailer << /Root 1 0 R >>\n%%EOF"
        assertEquals(DocumentException.Reason.NO_TEXT, reason(pdf.toByteArray()))
    }

    @Test
    fun embeddedActionsAreNeverInterpreted() {
        // JavaScript and launch actions are plain dictionaries to Lectra: the text is still read, nothing runs.
        val content = "BT /F1 12 Tf 1 0 0 1 10 100 Tm (Hello) Tj ET"
        val pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R /OpenAction << /S /JavaScript /JS (app.alert\\(1\\)) >> >> endobj\n" +
            "2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n" +
            "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R " +
            "/Annots [<< /Subtype /Link /A << /S /Launch /F (calc.exe) >> >>] >> endobj\n" +
            "4 0 obj << /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n" +
            "5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF"
        val doc = extract(pdf.toByteArray())
        assertEquals(listOf("Hello"), doc.runs.map { it.text })
        assertEquals(100.0, doc.runs[0].y, 0.01)
    }

    @Test
    fun inlineImagesAreSkipped() {
        val content = "BI /W 2 /H 2 /BPC 8 /CS /G ID \u0000ÿEI\u0001 EI BT /F1 12 Tf 1 0 0 1 10 100 Tm (After) Tj ET"
        val pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n" +
            "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >> endobj\n" +
            "4 0 obj << /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n" +
            "5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF"
        assertEquals(listOf("After"), extract(pdf.toByteArray(Charsets.ISO_8859_1)).runs.map { it.text })
    }

    @Test
    fun rotatedPagesUseDisplayedCoordinates() {
        val content = "BT /F1 10 Tf 1 0 0 1 50 20 Tm (Turned) Tj ET"
        val pdf = "%PDF-1.4\n1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 /Rotate 90 >> endobj\n" +
            "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 300] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >> endobj\n" +
            "4 0 obj << /Length ${content.length} >>\nstream\n$content\nendstream\nendobj\n" +
            "5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF"
        val doc = extract(pdf.toByteArray())
        assertEquals(300.0, doc.pages[0].width, 0.01)
        val run = doc.runs.single()
        assertEquals(20.0, run.x, 0.01)
        assertEquals(50.0, run.y, 0.01)
    }

    @Test
    fun encodingTablesAreComplete() {
        assertEquals("€", Encodings.winAnsi()[0x80])
        assertEquals("’", Encodings.winAnsi()[0x92])
        assertEquals("Ä", Encodings.macRoman()[0x80])
        assertEquals("ˇ", Encodings.macRoman()[0xFF])
        assertFalse(Encodings.standard()[0x27] == "'")
    }
}

/** Writes the synthetic PDFs to `LECTRA_FIXTURE_OUT` for phone tests (developer PC only; skipped in CI). */
class SyntheticFilesExport {
    @Test
    fun export() {
        val dir = System.getenv("LECTRA_FIXTURE_OUT")?.let { java.io.File(it) } ?: return
        dir.mkdirs()
        dir.resolve("synthetic-v1.pdf").writeBytes(SyntheticTimetablePdf.term())
        dir.resolve("synthetic-v2-changed.pdf").writeBytes(SyntheticTimetablePdf.term(updated = "2 December 2026", roomB = "Room 7C (EX)", timeA2 = "04:00 PM - 07:00 PM"))
        dir.resolve("synthetic-incomplete.pdf").writeBytes(SyntheticTimetablePdf.term(dropLastWeek = true))
        dir.resolve("synthetic-encrypted.pdf").writeBytes(SyntheticTimetablePdf.term(encrypted = true))
        dir.resolve("not-a-timetable.pdf").writeBytes("This is a plain text file renamed to PDF.".toByteArray())
    }
}
