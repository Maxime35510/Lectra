package com.lectra.app.calendar

import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import java.util.zip.Deflater

/**
 * Builds synthetic timetable PDFs laid out like PSB Academy's Excel export
 * (weekly grid, repeated page header, clipped cells, Flate-compressed
 * content, TrueType WinAnsi and Type0 Identity-H fonts, optional object and
 * cross-reference streams). Every name, code and room is fictitious: no real
 * timetable is ever committed.
 */
object SyntheticTimetablePdf {

    data class Module(val code: String, val name: String, val lecturer: String)

    /** A class in a week: [day] 0 = Monday ... 6 = Sunday. */
    data class Slot(
        val session: Int,
        val day: Int,
        val title: String,
        val time: String?,
        val type: String?,
        val lecturer: String?,
        val location: String?,
    )

    data class Note(val day: Int, val text: String)

    data class Week(val number: Int, val monday: LocalDate, val sessions: Int, val slots: List<Slot>, val notes: List<Note> = emptyList())

    data class Spec(
        val updated: String? = "25 November 2026",
        val titleLines: List<String> = listOf("Example University", "Bachelor of Science in", "Applied Computing", "Cohort  901, 902", "FT EX BSc AC"),
        val modules: List<Module>,
        val keyDates: List<Triple<String, String, String?>> = emptyList(),
        val weeks: List<Week>,
        val weeksPerPage: Int = 7,
        val datesWithYear: Boolean = true,
        val compressedStructure: Boolean = true,
        /** Adds text hidden by its clipping rectangle on later pages (like a repeated "WEEK 1" in a real export). */
        val hiddenRepeatedText: Boolean = true,
        val encrypted: Boolean = false,
    )

    private const val PAGE_W = 595.32
    private const val PAGE_H = 841.92
    private const val SIZE = 3.72
    private const val GRID_LEFT = 99.144
    private const val COL_W = 66.84

    fun lecture(module: String, number: Int, session: Int, day: Int, time: String, lecturer: String, location: String) =
        Slot(session, day, "CU_Tri901_FT_${module}_S%02d_Lec/1".format(number), time, "Lecture", lecturer, location)

    // ------------------------------------------------------------------ layout

    private class Page {
        val content = StringBuilder()
    }

    fun build(spec: Spec): ByteArray {
        val pages = spec.weeks.chunked(spec.weeksPerPage).mapIndexed { index, weeks -> layoutPage(spec, weeks, index) }
        return assemble(pages.map { it.content.toString().toByteArray(Charsets.ISO_8859_1) }, spec)
    }

    private fun layoutPage(spec: Spec, weeks: List<Week>, pageIndex: Int): Page {
        val page = Page()
        // Repeated page header.
        spec.updated?.let {
            cell(page, "Last updated:", 474.0, 33.0, bold = true)
            cell(page, it, 500.6, 33.0, bold = true)
        }
        var y = 38.0
        spec.titleLines.forEachIndexed { i, line -> cell(page, line, 103.0 + (i % 2) * 5, y + i * 4.6, bold = i == 0) }
        cell(page, "Module", 166.9, 46.6, bold = true)
        cell(page, "Lecturer", 300.4, 46.6, bold = true)
        cell(page, "Assessment/Examination Date", 433.9, 46.6, bold = true)
        spec.modules.forEachIndexed { i, m ->
            val my = 63.1 + i * 10
            cell(page, m.code, 127.9, my, bold = true)
            cell(page, "PSB${m.code} ${m.name}", 166.9, my)
            cell(page, m.lecturer, 300.4, my)
            cell(page, "No Examination", 433.9, my - 2.3)
        }
        y = 63.1 + spec.modules.size * 10 + 3
        spec.keyDates.forEach { (label, date, qualifier) ->
            cell(page, label, 33.4, y, bold = true)
            cell(page, date, 64.3, y, bold = true)
            qualifier?.let { cell(page, "($it)", 100.2, y, bold = true) }
            y += 5.2
        }
        y += 6
        if (pageIndex > 0 && spec.hiddenRepeatedText) {
            // Text a viewer never shows: drawn outside its own clipping rectangle.
            page.content.append("q 29 0 10 1 re W* n BT /F1 $SIZE Tf 1 0 0 1 29.9 ${fmt(PAGE_H - (y + 3))} Tm [(WEEK 1)] TJ ET Q\n")
        }
        for (week in weeks) y = layoutWeek(page, spec, week, y)
        cell(page, "Notes:", 30.0, y + 8, bold = true)
        cell(page, "1) The institution may reschedule or cancel any class when it is deemed necessary.", 30.0, y + 14)
        return page
    }

    private fun layoutWeek(page: Page, spec: Spec, week: Week, top: Double): Double {
        val days = (0..6).map { week.monday.plusDays(it.toLong()) }
        days.forEachIndexed { i, d ->
            centered(page, d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH).uppercase(), i, top, bold = true)
        }
        cell(page, "WEEK ${week.number}", 29.9, top + 3, bold = true)
        days.forEachIndexed { i, d ->
            val month = d.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            centered(page, if (spec.datesWithYear) "${d.dayOfMonth} $month, ${d.year}" else "${d.dayOfMonth} $month", i, top + 6.8, bold = true, type0 = true)
        }
        var y = top + 15.0
        for (session in 1..week.sessions) {
            cell(page, "Session $session", 29.9, y)
            val labels = listOf("Module", "Timing", "Class type", "Lecturer", "Location")
            val offsets = listOf(0.0, 7.6, 13.9, 20.8, 27.5)
            labels.forEachIndexed { i, label ->
                if (i > 0) cell(page, "$session", 59.0, y + offsets[i])
                cell(page, label, 63.2, y + offsets[i])
            }
            for (slot in week.slots.filter { it.session == session }) {
                centered(page, slot.title, slot.day, y + 0.2, bold = true)
                slot.time?.let { cell(page, it, colLeft(slot.day) + 1, y + offsets[1]) }
                slot.type?.let { cell(page, it, colLeft(slot.day) + 1, y + offsets[2]) }
                slot.lecturer?.let { cell(page, it, colLeft(slot.day) + 1, y + offsets[3]) }
                slot.location?.let { cell(page, it, colLeft(slot.day) + 1, y + offsets[4] + 0.1, bold = it.contains("Online")) }
            }
            if (session == 1) for (note in week.notes) centered(page, note.text, note.day, y + 10.6, bold = true)
            y += 35.0
        }
        return y + 4
    }

    private fun colLeft(day: Int) = GRID_LEFT + day * COL_W

    private fun centered(page: Page, text: String, day: Int, y: Double, bold: Boolean = false, type0: Boolean = false) {
        val width = textWidth(text)
        cell(page, text, colLeft(day) + (COL_W - width) / 2, y, bold, type0, clipLeft = colLeft(day), clipWidth = COL_W)
    }

    private fun cell(
        page: Page,
        text: String,
        x: Double,
        yTop: Double,
        bold: Boolean = false,
        type0: Boolean = false,
        clipLeft: Double = x - 1,
        clipWidth: Double = textWidth(text) + 2,
    ) {
        val baseline = PAGE_H - yTop
        val font = if (type0) "F2" else if (bold) "F3" else "F1"
        val shown = if (type0) type0Array(text) else winAnsiArray(text)
        page.content.append("q ${fmt(clipLeft)} ${fmt(baseline - 2)} ${fmt(clipWidth)} ${fmt(SIZE * 1.6)} re W* n\n")
        page.content.append("BT /$font $SIZE Tf 1 0 0 1 ${fmt(x)} ${fmt(baseline)} Tm 0 g $shown TJ ET Q\n")
    }

    /** Excel-like TJ arrays: small kerning between pieces, spaces as their own piece. */
    private fun winAnsiArray(text: String): String {
        val sb = StringBuilder("[")
        text.split(" ").forEachIndexed { i, word ->
            if (i > 0) sb.append("( )")
            word.chunked(2).forEachIndexed { k, piece ->
                if (k > 0) sb.append("6")
                sb.append('(').append(escape(piece)).append(')')
            }
        }
        return sb.append(']').toString()
    }

    private fun type0Array(text: String): String =
        "[<" + text.map { "%04X".format(it.code) }.joinToString("") + ">]"

    private fun escape(s: String) = buildString {
        for (c in s) {
            when (c) {
                '(', ')', '\\' -> append('\\').append(c)
                '’' -> append("\\222")
                else -> append(c)
            }
        }
    }

    private fun charWidth(c: Char): Int = when {
        c == ' ' -> 278
        c in "il.,:;'!|" -> 222
        c in "fjrt()-/" -> 333
        c.isUpperCase() -> 667
        c in "mw" -> 833
        else -> 556
    }

    private fun textWidth(text: String) = text.sumOf { charWidth(it) } / 1000.0 * SIZE

    private fun fmt(v: Double) = "%.2f".format(Locale.ROOT, v)

    // ------------------------------------------------------------------ file

    private fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    private fun assemble(contents: List<ByteArray>, spec: Spec): ByteArray {
        // Object numbers: 1 catalog, 2 pages, 3 font F1, 4 font F3, 5 font F2 (Type0), 6 descendant, 7 ToUnicode,
        // then per page: page dict, content stream.
        val objects = LinkedHashMap<Int, ByteArray>() // non-stream objects (bodies)
        val streams = LinkedHashMap<Int, Pair<String, ByteArray>>() // stream objects: dict, data
        val pageObjects = contents.indices.map { 8 + it * 2 }
        objects[1] = "<< /Type /Catalog /Pages 2 0 R >>".toByteArray()
        objects[2] = "<< /Type /Pages /Count ${contents.size} /Kids [${pageObjects.joinToString(" ") { "$it 0 R" }}] >>".toByteArray()
        val widths = (32..126).joinToString(" ") { charWidth(it.toChar()).toString() }
        objects[3] = "<< /Type /Font /Subtype /TrueType /BaseFont /ABCDEF+Sans /FirstChar 32 /LastChar 126 /Widths [$widths] /Encoding /WinAnsiEncoding >>".toByteArray()
        objects[4] = "<< /Type /Font /Subtype /TrueType /BaseFont /ABCDEG+Sans-Bold /FirstChar 32 /LastChar 126 /Widths [$widths] /Encoding /WinAnsiEncoding >>".toByteArray()
        objects[5] = "<< /Type /Font /Subtype /Type0 /BaseFont /ABCDEH+Sans-Bold /Encoding /Identity-H /DescendantFonts [6 0 R] /ToUnicode 7 0 R >>".toByteArray()
        val cidWidths = (32..126).joinToString(" ") { charWidth(it.toChar()).toString() }
        objects[6] = "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /ABCDEH+Sans-Bold /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /DW 556 /W [32 [$cidWidths]] /CIDToGIDMap /Identity >>".toByteArray()
        val cmap = """
            /CIDInit /ProcSet findresource begin 12 dict begin begincmap
            /CMapName /Adobe-Identity-UCS def /CMapType 2 def
            1 begincodespacerange <0000> <FFFF> endcodespacerange
            1 beginbfrange <0020> <007E> <0020> endbfrange
            1 beginbfchar <2019> <2019> endbfchar
            endcmap CMapName currentdict /CMap defineresource pop end end
        """.trimIndent().toByteArray()
        streams[7] = "<< /Filter /FlateDecode" to deflate(cmap)
        contents.forEachIndexed { i, data ->
            val pageNumber = pageObjects[i]
            objects[pageNumber] = ("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_W $PAGE_H] " +
                "/Resources << /Font << /F1 3 0 R /F3 4 0 R /F2 5 0 R >> >> /Contents ${pageNumber + 1} 0 R >>").toByteArray()
            streams[pageNumber + 1] = "<< /Filter /FlateDecode" to deflate(data)
        }
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.7\r\n%µµµµ\r\n".toByteArray(Charsets.ISO_8859_1))
        val offsets = HashMap<Int, Int>()
        val packedIndex = HashMap<Int, Int>()
        var nextNumber = (objects.keys + streams.keys).max() + 1
        val encryptRef = if (spec.encrypted) nextNumber++ else null

        fun writeObject(number: Int, body: ByteArray) {
            offsets[number] = out.size()
            out.write("$number 0 obj\r\n".toByteArray())
            out.write(body)
            out.write("\r\nendobj\r\n".toByteArray())
        }

        fun writeStream(number: Int, dict: String, data: ByteArray) {
            writeObject(number, "$dict /Length ${data.size} >>\r\nstream\r\n".toByteArray() + data + "\r\nendstream".toByteArray())
        }
        streams.forEach { (number, s) -> writeStream(number, s.first, s.second) }
        encryptRef?.let { writeObject(it, "<< /Filter /Standard /V 1 /R 2 /O <00> /U <00> /P -4 >>".toByteArray()) }
        val encryptEntry = encryptRef?.let { " /Encrypt $it 0 R /ID [<00><00>]" }.orEmpty()
        if (spec.compressedStructure) {
            val objStm = nextNumber++
            val header = StringBuilder()
            val body = ByteArrayOutputStream()
            objects.entries.forEachIndexed { index, (number, data) ->
                header.append("$number ${body.size()} ")
                body.write(data)
                body.write(" ".toByteArray())
                packedIndex[number] = index
            }
            val first = header.length
            val raw = header.toString().toByteArray() + body.toByteArray()
            writeStream(objStm, "<< /Type /ObjStm /N ${objects.size} /First $first /Filter /FlateDecode", deflate(raw))
            val xref = nextNumber++
            val size = xref + 1
            val entries = ByteArrayOutputStream()
            for (n in 0 until size) {
                when {
                    n == 0 -> entries.write(byteArrayOf(0, 0, 0, 0, 0, 0xFF.toByte(), 0xFF.toByte()))
                    n in packedIndex -> entries.write(byteArrayOf(2) + int4(objStm) + int2(packedIndex[n]!!))
                    n == xref -> entries.write(byteArrayOf(1) + int4(out.size()) + int2(0))
                    else -> entries.write(byteArrayOf(1) + int4(offsets[n] ?: 0) + int2(0))
                }
            }
            val xrefOffset = out.size()
            writeStream(xref, "<< /Type /XRef /Size $size /W [1 4 2] /Root 1 0 R$encryptEntry /Filter /FlateDecode", deflate(entries.toByteArray()))
            out.write("startxref\r\n$xrefOffset\r\n%%EOF\r\n".toByteArray())
        } else {
            objects.forEach { (number, data) -> writeObject(number, data) }
            val size = nextNumber
            val xrefOffset = out.size()
            out.write("xref\r\n0 $size\r\n0000000000 65535 f\r\n".toByteArray())
            for (n in 1 until size) out.write("%010d 00000 n\r\n".format(offsets[n] ?: 0).toByteArray())
            out.write("trailer\r\n<< /Size $size /Root 1 0 R$encryptEntry >>\r\nstartxref\r\n$xrefOffset\r\n%%EOF\r\n".toByteArray())
        }
        return out.toByteArray()
    }

    private fun int4(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    private fun int2(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())

    // ------------------------------------------------------------------ a full term

    val MODULE_A = Module("901XY", "Distributed Systems", "Alex Morgan Tan")
    val MODULE_B = Module("902XY", "Network Defence", "Sam Rivera Lee")

    /**
     * A fictitious 7-week term (30 Nov 2026 – 17 Jan 2027) crossing into the
     * next year: module A has lectures 1–10 (6 and 7 on the same Monday),
     * module B has 1, 2, 4, 5 and 7 (3 and 6 missing on purpose); 3 of the 15
     * lectures are online; a workshop and two student activities; Christmas,
     * New Year and a mid-term break.
     */
    fun termWeeks(roomB: String = "Room 5B (EX)", timeA2: String = "03:30 PM - 06:30 PM"): MutableList<Week> {
        val a = MODULE_A
        val b = MODULE_B
        val start = LocalDate.of(2026, 11, 30)
        val pm = "03:30 PM - 06:30 PM"
        val weeks = mutableListOf(
            Week(
                1, start, 1,
                listOf(
                    Slot(1, 0, "Reference Workshop", "03:30 PM - 05:00 PM", "For new students only", null, "Online Learning"),
                    lecture(a.code, 1, 1, 1, pm, "Alex Tan", "Room 5A (EX)"),
                    lecture(a.code, 2, 1, 2, timeA2, "Alex Tan", "Room 5A (EX)"),
                ),
            ),
            Week(
                2, start.plusWeeks(1), 2,
                listOf(
                    Slot(1, 1, "Student Services - Orientation Talk", "09:30 AM - 11:30 AM", "For new students only", null, "Main Hall"),
                    Slot(1, 2, "Student Services - Well-Being", "10:00 AM - 12:00 PM", "For all students", null, "Main Hall"),
                    lecture(a.code, 3, 2, 1, pm, "Alex Tan", "Online Learning"),
                    lecture(a.code, 4, 2, 2, pm, "Alex Tan", "Online Learning"),
                ),
            ),
            Week(3, start.plusWeeks(2), 1, listOf(lecture(a.code, 5, 1, 1, pm, "Alex Tan", "Room 5A (EX)"))),
            Week(
                4, start.plusWeeks(3), 2,
                listOf(
                    lecture(a.code, 6, 1, 0, "12:00 PM - 03:00 PM", "Alex Tan", "Room 5A (EX)"),
                    lecture(a.code, 7, 2, 0, pm, "Alex Tan", "Room 5A (EX)"),
                ),
                listOf(Note(4, "Public Holiday: Christmas Day")),
            ),
            Week(
                5, start.plusWeeks(4), 1, emptyList(),
                listOf(Note(0, "Mid-Term Break"), Note(1, "Mid-Term Break"), Note(2, "Mid-Term Break"), Note(3, "Mid-Term Break"), Note(4, "Public Holiday: New Year’s Day")),
            ),
            Week(
                6, start.plusWeeks(5), 1,
                listOf(
                    lecture(a.code, 8, 1, 0, pm, "Alex Tan", "Room 5A (EX)"),
                    lecture(b.code, 1, 1, 1, pm, "Sam Lee", roomB),
                    lecture(b.code, 2, 1, 2, "12:00 PM - 03:00 PM", "Sam Lee", roomB),
                    lecture(b.code, 4, 1, 3, pm, "Sam Lee", "Online Learning"),
                ),
            ),
            Week(
                7, start.plusWeeks(6), 1,
                listOf(
                    lecture(a.code, 9, 1, 0, pm, "Alex Tan", "Room 5A (EX)"),
                    lecture(a.code, 10, 1, 1, pm, "Alex Tan", "Room 5A (EX)"),
                    lecture(b.code, 5, 1, 2, pm, "Sam Lee", roomB),
                    lecture(b.code, 7, 1, 3, pm, "Sam Lee", roomB),
                ),
            ),
        )
        return weeks
    }

    fun term(
        updated: String = "25 November 2026",
        roomB: String = "Room 5B (EX)",
        timeA2: String = "03:30 PM - 06:30 PM",
        dropLastWeek: Boolean = false,
        weeksPerPage: Int = 3,
        compressed: Boolean = true,
        datesWithYear: Boolean = true,
        encrypted: Boolean = false,
    ): ByteArray {
        val a = MODULE_A
        val b = MODULE_B
        val weeks = termWeeks(roomB, timeA2)
        if (dropLastWeek) weeks.removeAt(weeks.lastIndex)
        return build(
            Spec(
                updated = updated,
                modules = listOf(a, b),
                keyDates = listOf(Triple("ORIENTATION", "30 November, 2026", "For new students only"), Triple("TERM START", "30 November, 2026", null)),
                weeks = weeks,
                weeksPerPage = weeksPerPage,
                compressedStructure = compressed,
                datesWithYear = datesWithYear,
                encrypted = encrypted,
            ),
        )
    }
}
