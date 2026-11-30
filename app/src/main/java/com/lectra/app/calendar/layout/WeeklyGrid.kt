package com.lectra.app.calendar.layout

import com.lectra.app.calendar.document.ExtractedPage
import com.lectra.app.calendar.document.TextRun
import com.lectra.app.calendar.parse.TextValues
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Layout and table recognition for timetables drawn as weekly grids: a row of
 * weekday names, a row of dates under it, then rows labelled on the left
 * (session, module, time, type, lecturer, location) with one column per day.
 *
 * Works on positions only (no institution knowledge): a cell belongs to the
 * column its centre falls in and to the row label nearest to it vertically.
 * Pure Kotlin, unit-tested on the JVM.
 */
object WeeklyGrid {

    /** What a row label on the left of the grid announces. */
    enum class RowField { TITLE, TIME, TYPE, LECTURER, LOCATION, OTHER }

    data class Column(val index: Int, val weekday: DayOfWeek, val left: Double, val right: Double, val dateText: String?, val date: TextValues.DateValue?) {
        fun contains(x: Double) = x >= left && x < right
    }

    data class RowLabel(val y: Double, val field: RowField, val session: Int, val text: String)

    data class Cell(val column: Int, val session: Int, val field: RowField?, val run: TextRun)

    data class Block(
        val page: Int,
        val headerY: Double,
        val bottomY: Double,
        /** Week numbers printed next to the block ("WEEK 8"); several when a repeated header overlaps. */
        val weekLabels: List<Int>,
        val columns: List<Column>,
        val rows: List<RowLabel>,
        val cells: List<Cell>,
    )

    private val WEEK = Regex("""^week\s*(\d{1,2})$""", RegexOption.IGNORE_CASE)
    private val SESSION = Regex("""^(session|slot|period|class)\s*(\d{1,2})$""", RegexOption.IGNORE_CASE)

    fun rowField(text: String): RowField? {
        val t = TextValues.normalize(text).lowercase().trimEnd(':')
        return when (t) {
            "module", "course", "subject", "unit", "class", "title" -> RowField.TITLE
            "timing", "time", "times", "hours" -> RowField.TIME
            "class type", "type", "session type", "activity" -> RowField.TYPE
            "lecturer", "instructor", "tutor", "teacher", "staff", "facilitator" -> RowField.LECTURER
            "location", "venue", "room", "classroom", "campus" -> RowField.LOCATION
            else -> null
        }
    }

    /** Groups runs whose baselines are within [tolerance] points into lines, top to bottom. */
    fun lines(runs: List<TextRun>, tolerance: Double = 1.6): List<List<TextRun>> {
        val sorted = runs.sortedWith(compareBy({ it.y }, { it.x }))
        val result = ArrayList<MutableList<TextRun>>()
        for (run in sorted) {
            val last = result.lastOrNull()
            if (last != null && Math.abs(last.first().y - run.y) <= tolerance) last.add(run) else result.add(mutableListOf(run))
        }
        return result.map { line -> line.sortedBy { it.x } }
    }

    /** Lines that are a full weekday header (at least five weekday names, in calendar order). */
    fun headerLines(page: ExtractedPage): List<List<TextRun>> = lines(page.runs).mapNotNull { line ->
        val days = line.mapNotNull { run -> TextValues.weekday(run.text)?.let { run to it } }
        if (days.size < 5) return@mapNotNull null
        val ordered = days.zipWithNext().all { (a, b) -> b.second.value == a.second.value + 1 && b.first.x > a.first.x }
        if (ordered) days.map { it.first } else null
    }

    fun blocks(page: ExtractedPage): List<Block> {
        val headers = headerLines(page)
        if (headers.isEmpty()) return emptyList()
        // A page holds a few weeks; hundreds of weekday rows is not a timetable (and would cost time).
        if (headers.size > MAX_WEEKS_PER_PAGE) {
            throw com.lectra.app.calendar.document.DocumentException(
                com.lectra.app.calendar.document.DocumentException.Reason.LIMIT,
                "This document has too many weekday rows to be a timetable.",
            )
        }
        return headers.mapIndexed { index, header ->
            val headerY = header.first().y
            val bottomY = headers.getOrNull(index + 1)?.first()?.y ?: (notesTop(page, headerY) ?: page.height)
            block(page, header, headerY, bottomY)
        }
    }

    /** Top of the free-text notes under the last grid ("Notes:"), which are not part of any week. */
    private fun notesTop(page: ExtractedPage, below: Double): Double? =
        page.runs.filter { it.y > below && TextValues.normalize(it.text).lowercase().let { t -> t == "notes" || t.startsWith("notes:") || t == "remarks:" } }
            .minOfOrNull { it.y - 1 }

    private fun block(page: ExtractedPage, header: List<TextRun>, headerY: Double, bottomY: Double): Block {
        val centers = header.map { it.centerX }
        val spacing = if (centers.size > 1) (centers.last() - centers.first()) / (centers.size - 1) else 60.0
        val bounds = centers.indices.map { i ->
            val left = if (i == 0) centers[0] - spacing / 2 else (centers[i - 1] + centers[i]) / 2
            val right = if (i == centers.lastIndex) centers[i] + spacing / 2 else (centers[i] + centers[i + 1]) / 2
            left to right
        }
        val gridLeft = bounds.first().first
        val inBlock = page.runs.filter { it.y > headerY + 0.5 && it.y < bottomY - 0.5 }

        // Date row: the first line under the header where most columns hold a date.
        var dateRowY: Double? = null
        val dates = arrayOfNulls<Pair<String, TextValues.DateValue>>(header.size)
        for (line in lines(inBlock)) {
            if (line.first().y > headerY + 30) break
            val found = line.mapNotNull { run ->
                val column = bounds.indexOfFirst { (l, r) -> run.centerX >= l && run.centerX < r }
                val date = TextValues.date(run.text)
                if (column >= 0 && date != null) column to (run.text to date) else null
            }
            if (found.size * 2 >= header.size) {
                found.forEach { (column, value) -> dates[column] = value }
                dateRowY = line.first().y
                break
            }
        }
        val columns = header.indices.map { i ->
            Column(i, TextValues.weekday(header[i].text)!!, bounds[i].first, bounds[i].second, dates[i]?.first, dates[i]?.second)
        }
        val contentTop = (dateRowY ?: headerY) + 0.5
        val weekLabels = inBlock.filter { it.right <= gridLeft + 2 && it.y < contentTop + 6 }
            .mapNotNull { WEEK.matchEntire(TextValues.normalize(it.text))?.groupValues?.get(1)?.toInt() }

        // Row labels on the left of the grid.
        val rows = ArrayList<RowLabel>()
        var session = 1
        var sawSession = false
        for (run in inBlock.filter { it.y >= contentTop && it.centerX < gridLeft }.sortedWith(compareBy({ it.y }, { it.x }))) {
            val text = TextValues.normalize(run.text)
            val sessionMatch = SESSION.matchEntire(text)
            if (sessionMatch != null) {
                val number = sessionMatch.groupValues[2].toInt()
                session = if (sawSession) maxOf(number, session) else number
                sawSession = true
                continue
            }
            val field = rowField(text) ?: continue
            // A second label for a field already seen in this session starts the next unnamed session.
            if (!sawSession && rows.any { it.session == session && it.field == field && it.field != RowField.OTHER } && field == RowField.TITLE) session++
            rows.add(RowLabel(run.y, field, session, text))
        }

        val cells = inBlock.filter { it.y >= contentTop && it.centerX >= gridLeft && it.y > (dateRowY ?: headerY) + 1 }.mapNotNull { run ->
            val column = columns.indexOfFirst { it.contains(run.centerX) }
            if (column < 0) return@mapNotNull null
            val nearest = rows.minByOrNull { Math.abs(it.y - run.y) }
            val tolerance = maxOf(4.5, run.fontSize * 1.3)
            if (nearest != null && Math.abs(nearest.y - run.y) <= tolerance) {
                Cell(column, nearest.session, nearest.field, run)
            } else {
                // Text between rows (often a merged cell such as a holiday): kept without a field.
                val above = rows.lastOrNull { it.y <= run.y }
                Cell(column, above?.session ?: 1, null, run)
            }
        }
        return Block(page.number, headerY, bottomY, weekLabels, columns, rows, cells)
    }

    fun LocalDate.matches(weekday: DayOfWeek): Boolean = dayOfWeek == weekday

    const val MAX_WEEKS_PER_PAGE = 60
}
