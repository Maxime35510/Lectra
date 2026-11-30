package com.lectra.app.calendar.parse

import com.lectra.app.calendar.document.ExtractedDocument
import com.lectra.app.calendar.document.ExtractedPage
import com.lectra.app.calendar.document.TextRun
import com.lectra.app.calendar.layout.WeeklyGrid
import com.lectra.app.calendar.model.Confidence
import com.lectra.app.calendar.model.DayNote
import com.lectra.app.calendar.model.DayNoteKind
import com.lectra.app.institution.KnownInstitutions
import java.time.LocalDate

/**
 * PSB Academy's weekly timetable (exported from Excel): a header with the
 * programme, cohort, "Last updated" date, module legend and key dates; then
 * one block per week (weekday header, dates, session rows labelled Module,
 * Timing, Class type, Lecturer, Location). Page headers repeat on every page.
 *
 * Nothing about one particular timetable is hard-coded: dates, modules,
 * sessions and rooms all come from the document. The time zone is PSB's
 * (Asia/Singapore), from the institution profile.
 */
class PsbTimetableParser : TimetableParser {
    override val id = "psb-weekly-grid-v1"
    override val formatName = "PSB Academy weekly timetable"
    override val testedInstitutions = setOf(KnownInstitutions.PSB_ACADEMY_ID)

    override fun score(document: ExtractedDocument): Int {
        val blocks = document.pages.sumOf { WeeklyGrid.blocks(it).count { b -> b.columns.count { c -> c.date != null } >= 5 && b.rows.isNotEmpty() } }
        return if (blocks == 0) 0 else 10 + blocks
    }

    override fun parse(document: ExtractedDocument, context: ParseContext): ParsedTimetable {
        val issues = ArrayList<ParseIssue>()
        val zone = context.institutionZone ?: context.deviceZone
        if (context.institutionZone == null) {
            issues.add(ParseIssue(IssueLevel.WARNING, ParsedTimetable.ZONE_ASSUMED_PREFIX + ": times are read in the phone's time zone (${context.deviceZone.id}). Confirm or change it before importing."))
        }
        val header = readHeader(document.pages)
        val series = seriesKey(header)
        val modules = header.modules.associateBy { it.code }
        val notes = LinkedHashMap<Pair<LocalDate, String>, DayNote>()
        header.keyDates.forEach { (date, label) -> notes.putIfAbsent(date to label.lowercase(), DayNote(date, DayNoteKind.KEY_DATE, label, series)) }

        val events = ArrayList<ParsedEvent>()
        val seenKeys = HashMap<String, ParsedEvent>()
        var duplicates = 0
        var previousDate: LocalDate? = null
        var previousWeek = 0
        val weeks = LinkedHashSet<LocalDate>()
        val gridDates = ArrayList<LocalDate>()

        for (page in document.pages) {
            for (block in WeeklyGrid.blocks(page)) {
                context.budget.check()
                // Dates of the block's columns; a missing year follows the previous date (a timetable runs forward).
                val columnDates = block.columns.map { column ->
                    val value = column.date ?: return@map null
                    val explicit = value.toLocalDate()
                    val date = explicit ?: run {
                        val base = previousDate ?: header.publishedOn ?: return@map null
                        val candidate = value.toLocalDate(base.year) ?: return@map null
                        if (candidate.isBefore(base.minusDays(7))) value.toLocalDate(base.year + 1) else candidate
                    } ?: return@map null
                    previousDate = date
                    val confidence = when {
                        date.dayOfWeek != column.weekday -> Confidence.LOW
                        explicit == null -> Confidence.MEDIUM
                        else -> Confidence.HIGH
                    }
                    if (date.dayOfWeek != column.weekday) {
                        issues.add(ParseIssue(IssueLevel.WARNING, "${column.dateText} is printed under ${column.weekday.name.lowercase().replaceFirstChar(Char::titlecase)}.", date))
                    }
                    date to confidence
                }
                if (columnDates.all { it == null }) continue
                gridDates.addAll(columnDates.filterNotNull().map { it.first })
                columnDates.filterNotNull().firstOrNull()?.first?.let { weeks.add(it.with(java.time.DayOfWeek.MONDAY)) }
                previousWeek = chooseWeek(block.weekLabels, previousWeek)

                val groups = block.cells.groupBy { it.session to it.column }
                for ((position, cells) in groups.toSortedMap(compareBy({ it.first }, { it.second }))) {
                    val (date, dateConfidence) = columnDates.getOrNull(position.second) ?: run {
                        if (cells.any { it.field == WeeklyGrid.RowField.TITLE }) {
                            issues.add(ParseIssue(IssueLevel.WARNING, "A class on page ${page.number} has no readable date and was not imported."))
                        }
                        continue
                    }
                    val classCells = ArrayList<WeeklyGrid.Cell>()
                    for (cell in cells) {
                        val text = cell.run.text
                        val kind = TextValues.dayNoteKind(text)
                        if (kind != null) {
                            val label = TextValues.normalize(text)
                            notes.putIfAbsent(date to label.lowercase(), DayNote(date, kind, label, series))
                        } else {
                            classCells.add(cell)
                        }
                    }
                    if (classCells.isEmpty()) continue
                    fun text(field: WeeklyGrid.RowField) = classCells.filter { it.field == field }
                        .sortedWith(compareBy({ it.run.y }, { it.run.x })).joinToString(" ") { it.run.text }.ifBlank { null }
                    val raw = EventNormalizer.RawClass(
                        date = date,
                        dateConfidence = dateConfidence,
                        page = page.number,
                        title = text(WeeklyGrid.RowField.TITLE),
                        time = text(WeeklyGrid.RowField.TIME),
                        type = text(WeeklyGrid.RowField.TYPE),
                        lecturer = text(WeeklyGrid.RowField.LECTURER),
                        location = text(WeeklyGrid.RowField.LOCATION),
                    )
                    val event = EventNormalizer.normalize(raw, modules, zone)
                    if (event == null) {
                        val stray = classCells.joinToString(" ") { it.run.text }
                        issues.add(ParseIssue(IssueLevel.WARNING, "Text without a class name or time was ignored: \"${stray.take(60)}\".", date))
                        continue
                    }
                    val existing = seenKeys[event.key]
                    when {
                        existing == null -> { seenKeys[event.key] = event; events.add(event) }
                        existing.details == event.details -> duplicates++
                        else -> {
                            // Two different classes with one identifier: both kept, the second flagged.
                            var n = 2
                            while (seenKeys.containsKey("${event.key}#$n")) n++
                            val second = event.copy(key = "${event.key}#$n")
                            seenKeys[second.key] = second
                            events.add(second)
                            issues.add(ParseIssue(IssueLevel.WARNING, "${event.details.sessionCode ?: event.details.title} appears twice with different details.", date))
                        }
                    }
                }
            }
        }
        if (events.isEmpty()) issues.add(ParseIssue(IssueLevel.ERROR, "No classes were found in this timetable."))
        val sortedEvents = events.sortedWith(compareBy({ it.details.date }, { it.details.start }, { it.details.title }))
        val sortedNotes = notes.values.sortedWith(compareBy({ it.date }, { it.kind }))
        return ParsedTimetable(
            parserId = id,
            title = header.title,
            series = series,
            publishedOn = header.publishedOn,
            zone = zone,
            zoneAssumed = context.institutionZone == null,
            events = sortedEvents,
            notes = sortedNotes,
            modules = header.modules,
            weeks = weeks.size,
            issues = issues + TimetableValidator.check(sortedEvents, header.modules, document.unmappedCharacters),
            duplicatesMerged = duplicates,
            pageCount = document.pages.size,
            coverageStart = gridDates.minOrNull(),
            coverageEnd = gridDates.maxOrNull(),
        )
    }

    private fun chooseWeek(labels: List<Int>, previous: Int): Int = when {
        labels.isEmpty() -> previous + 1
        previous + 1 in labels -> previous + 1
        else -> labels.max()
    }

    // ---------------------------------------------------------------- header

    internal data class Header(
        val title: String?,
        val programmeCode: String?,
        val cohort: String?,
        val publishedOn: LocalDate?,
        val modules: List<ModuleInfo>,
        val keyDates: List<Pair<LocalDate, String>>,
    )

    private val MODULE_CODE = Regex("""^[A-Z]{0,4}\d{3,4}[A-Z]{0,4}$""")
    private val COHORT = Regex("""^cohort\b""", RegexOption.IGNORE_CASE)

    /** Reads the part above the first week of every page; repeated page headers are merged. */
    internal fun readHeader(pages: List<ExtractedPage>): Header {
        var publishedOn: LocalDate? = null
        val titleParts = LinkedHashSet<String>()
        var programmeCode: String? = null
        var cohort: String? = null
        val modules = LinkedHashMap<String, ModuleInfo>()
        val keyDates = LinkedHashSet<Pair<LocalDate, String>>()
        for (page in pages) {
            val firstHeader = WeeklyGrid.headerLines(page).firstOrNull()?.first()?.y ?: continue
            val top = page.runs.filter { it.y < firstHeader - 0.5 }
            val lines = WeeklyGrid.lines(top)
            // Legend columns ("Module", "Lecturer"), when printed.
            val legend = lines.firstOrNull { line -> line.any { norm(it) == "module" } && line.any { norm(it) == "lecturer" } }
            val moduleX = legend?.firstOrNull { norm(it) == "module" }?.x
            val lecturerX = legend?.firstOrNull { norm(it) == "lecturer" }?.x
            val afterLecturerX = legend?.filter { lecturerX != null && it.x > lecturerX + 1 }?.minOfOrNull { it.x }
            for (line in lines) {
                val texts = line.map { TextValues.normalize(it.text) }
                // "Last updated: 25 November 2026"
                val updatedAt = texts.indexOfFirst { it.lowercase().startsWith("last updated") }
                if (updatedAt >= 0) {
                    val inline = texts[updatedAt].substringAfter(':', "").trim()
                    val dateText = inline.ifEmpty { texts.getOrNull(updatedAt + 1).orEmpty() }
                    TextValues.date(dateText)?.toLocalDate()?.let { publishedOn = it }
                    continue
                }
                // Key dates: an upper-case label followed by a date ("TERM START 23 November, 2026").
                val dateIndex = line.indexOfFirst { TextValues.date(it.text)?.toLocalDate() != null }
                if (dateIndex > 0 && (moduleX == null || line[dateIndex].x < moduleX)) {
                    val date = TextValues.date(line[dateIndex].text)!!.toLocalDate()!!
                    val label = texts.subList(0, dateIndex).joinToString(" ")
                    val qualifier = texts.drop(dateIndex + 1).joinToString(" ").trim().removePrefix("(").removeSuffix(")")
                    if (label.isNotBlank()) {
                        val name = label.lowercase().replaceFirstChar(Char::titlecase)
                        keyDates.add(date to if (qualifier.isNotEmpty()) "$name (${qualifier.replaceFirstChar(Char::lowercase)})" else name)
                    }
                    continue
                }
                // Legend rows: "901XY | PSB901XY Distributed Systems | Alex Morgan Tan" (fictitious example).
                if (moduleX != null && line !== legend) {
                    val code = line.firstOrNull { it.x < moduleX - 1 && MODULE_CODE.matches(norm(it).uppercase()) && it.text.any(Char::isDigit) }
                    if (code != null) {
                        val codeText = TextValues.normalize(code.text)
                        val name = line.filter { it.x >= moduleX - 1 && (lecturerX == null || it.x < lecturerX - 1) }.joinToString(" ") { it.text }
                            .let(TextValues::normalize).let { stripCode(it, codeText) }.ifEmpty { null }
                        val lecturer = lecturerX?.let { lx ->
                            line.filter { it.x >= lx - 1 && (afterLecturerX == null || it.x < afterLecturerX - 1) }.joinToString(" ") { it.text }
                        }?.let(TextValues::normalize)?.ifEmpty { null }
                        modules.putIfAbsent(codeText, ModuleInfo(codeText, name, lecturer))
                    }
                }
                // Title block: text on the left of the legend.
                for (run in line) {
                    if (moduleX != null && run.x >= moduleX - 1) continue
                    val text = TextValues.normalize(run.text)
                    if (text.isEmpty() || MODULE_CODE.matches(text.uppercase()) && text.any(Char::isDigit)) continue
                    if (COHORT.containsMatchIn(text)) {
                        cohort = text
                    } else if (programmeCode == null && isProgrammeCode(text)) {
                        programmeCode = text
                    }
                    titleParts.add(text)
                }
            }
        }
        val title = titleParts.joinToString(" ").let(TextValues::normalize).ifEmpty { null }?.take(200)
        return Header(title, programmeCode, cohort?.let(TextValues::normalize), publishedOn, modules.values.toList(), keyDates.toList())
    }

    /** A short code made of upper-case tokens, such as "FT CU BSc XX". */
    private fun isProgrammeCode(text: String): Boolean {
        val tokens = text.split(' ').filter { it.isNotEmpty() }
        return text.length <= 30 && tokens.size in 2..6 && tokens.count { t -> t.length >= 2 && t.all { it.isUpperCase() || it.isDigit() } } >= 2
    }

    private fun norm(run: TextRun) = TextValues.normalize(run.text).lowercase().trimEnd(':')

    /** "PSB901XY Distributed Systems" → "Distributed Systems". */
    private fun stripCode(name: String, code: String): String {
        val first = name.substringBefore(' ')
        return if (first.endsWith(code, ignoreCase = true) && first.length <= code.length + 6) name.substringAfter(' ', "").trim() else name
    }

    /**
     * Identity of the timetable series: programme code and cohort when printed
     * (they stay the same across updates), else the whole title.
     */
    private fun seriesKey(header: Header): String {
        val basis = listOfNotNull(header.programmeCode, header.cohort).joinToString("|").ifEmpty { header.title.orEmpty() }
        return "$id:" + EventNormalizer.slug(basis).ifEmpty { "default" }
    }
}
