package com.lectra.app.calendar.parse

import com.lectra.app.calendar.model.Audience
import com.lectra.app.calendar.model.DayNoteKind
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventKind
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** Generic readers of timetable cell text. Pure functions, no institution knowledge. */
object TextValues {
    private val MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "sept" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
    )

    private val WEEKDAYS = mapOf(
        "monday" to DayOfWeek.MONDAY, "mon" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY, "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "wed" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY, "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY, "fri" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY, "sat" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY, "sun" to DayOfWeek.SUNDAY,
    )

    fun normalize(text: String): String = text.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()

    /** A cell that is only a weekday name ("MONDAY", "Tue"). */
    fun weekday(text: String): DayOfWeek? = WEEKDAYS[normalize(text).lowercase().trimEnd('.')]

    /** A date written with a month name, with its year when printed. */
    data class DateValue(val day: Int, val month: Int, val year: Int?) {
        fun toLocalDate(fallbackYear: Int? = null): LocalDate? {
            val y = year ?: fallbackYear ?: return null
            return try {
                LocalDate.of(y, month, day)
            } catch (_: DateTimeException) {
                null
            }
        }
    }

    private val DAY_MONTH = Regex("""^(?:[A-Za-z]{3,9},?\s+)?(\d{1,2})(?:st|nd|rd|th)?\s+([A-Za-z]{3,9})\.?,?\s*(\d{4})?$""")
    private val MONTH_DAY = Regex("""^(?:[A-Za-z]{3,9},?\s+)?([A-Za-z]{3,9})\.?\s+(\d{1,2})(?:st|nd|rd|th)?,?\s*(\d{4})?$""")
    private val NUMERIC = Regex("""^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})$""")
    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")

    /**
     * Reads "23 November, 2026", "Mon 23 Nov 2026", "November 23, 2026",
     * "2026-11-23" or a numeric date. Numeric dates are read day first only
     * when [dayFirst] says so (the format's convention): never guessed.
     */
    fun date(text: String, dayFirst: Boolean = true): DateValue? {
        val t = normalize(text)
        DAY_MONTH.matchEntire(t)?.let { m ->
            val month = MONTHS[m.groupValues[2].lowercase().take(4).let { if (it == "sept") it else it.take(3) }] ?: return@let
            return DateValue(m.groupValues[1].toInt(), month, m.groupValues[3].toIntOrNull()).takeIf { it.day in 1..31 }
        }
        MONTH_DAY.matchEntire(t)?.let { m ->
            val month = MONTHS[m.groupValues[1].lowercase().take(3)] ?: return@let
            return DateValue(m.groupValues[2].toInt(), month, m.groupValues[3].toIntOrNull()).takeIf { it.day in 1..31 }
        }
        ISO.matchEntire(t)?.let { m -> return DateValue(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt()) }
        NUMERIC.matchEntire(t)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val (day, month) = if (dayFirst) a to b else b to a
            if (month in 1..12 && day in 1..31) return DateValue(day, month, m.groupValues[3].toInt())
        }
        return null
    }

    /** A time range with an optional confidence note when a meridiem had to be carried over. */
    data class TimeRange(val start: LocalTime, val end: LocalTime, val inferredMeridiem: Boolean)

    private val RANGE = Regex(
        """(\d{1,2})(?:[:.](\d{2}))?\s*([AaPp])?\.?\s*[Mm]?\.?\s*(?:-|–|—|to)\s*(\d{1,2})(?:[:.](\d{2}))?\s*([AaPp])?\.?\s*[Mm]?\.?""",
    )

    /** Reads "03:30 PM - 06:30 PM", "15:30–18:30", "9.30am to 11.30am". Null when no complete range is written. */
    fun timeRange(text: String): TimeRange? {
        val m = RANGE.find(normalize(text)) ?: return null
        val h1 = m.groupValues[1].toInt()
        val min1 = m.groupValues[2].ifEmpty { "0" }.toInt()
        val h2 = m.groupValues[4].toInt()
        val min2 = m.groupValues[5].ifEmpty { "0" }.toInt()
        // A bare number without minutes and without am/pm is not a time ("1-2" could be anything).
        if (m.groupValues[2].isEmpty() && m.groupValues[3].isEmpty() && m.groupValues[5].isEmpty() && m.groupValues[6].isEmpty()) return null
        var p1 = m.groupValues[3].lowercase().ifEmpty { null }
        val p2 = m.groupValues[6].lowercase().ifEmpty { null }
        var inferred = false
        if (p1 == null && p2 != null && h1 <= 12) {
            // "9:30 - 11:30 am": the start shares the end's meridiem unless that would put it after the end.
            p1 = if (to24(h1, p2) * 60 + min1 > to24(h2, p2) * 60 + min2 && p2 == "p") "a" else p2
            inferred = true
        }
        val start = toTime(h1, min1, p1) ?: return null
        val end = toTime(h2, min2, p2) ?: return null
        if ((p1 == null) != (p2 == null) && !inferred) return null
        return TimeRange(start, end, inferred)
    }

    private fun to24(hour: Int, meridiem: String?): Int = when (meridiem) {
        "a" -> if (hour == 12) 0 else hour
        "p" -> if (hour == 12) 12 else hour + 12
        else -> hour
    }

    private fun toTime(hour: Int, minute: Int, meridiem: String?): LocalTime? {
        if (minute !in 0..59) return null
        if (meridiem != null && hour !in 1..12) return null
        val h = to24(hour, meridiem)
        return if (h in 0..23) LocalTime.of(h, minute) else null
    }

    private val ONLINE_WORDS = Regex("""\b(online|virtual|remote|e-?learning|zoom|teams|collaborate|webinar|live stream)\b""", RegexOption.IGNORE_CASE)

    /** Online or in person, from a location cell. An empty location is "not stated". */
    fun delivery(location: String?): Delivery = when {
        location.isNullOrBlank() -> Delivery.UNKNOWN
        ONLINE_WORDS.containsMatchIn(location) -> Delivery.ONLINE
        else -> Delivery.IN_PERSON
    }

    fun audience(text: String?): Audience {
        val t = text?.lowercase().orEmpty()
        return when {
            Regex("""\bnew (students|intake)\b""").containsMatchIn(t) -> Audience.NEW_STUDENTS
            Regex("""\ball students\b""").containsMatchIn(t) -> Audience.ALL_STUDENTS
            else -> Audience.UNSPECIFIED
        }
    }

    /** Class kind from the class-type cell, a session code token and the title. */
    fun kind(classType: String?, codeToken: String?, title: String?): EventKind {
        val type = classType?.lowercase().orEmpty()
        val token = codeToken?.lowercase().orEmpty()
        val name = title?.lowercase().orEmpty()
        return when {
            Regex("""\blecture\b""").containsMatchIn(type) || token.startsWith("lec") -> EventKind.LECTURE
            Regex("""\btutorial\b""").containsMatchIn(type) || token.startsWith("tut") -> EventKind.TUTORIAL
            Regex("""\b(lab|laboratory|practical)\b""").containsMatchIn(type) || token.startsWith("lab") || token.startsWith("prac") -> EventKind.LAB
            Regex("""\bworkshop\b""").containsMatchIn(type) || Regex("""\bworkshop\b""").containsMatchIn(name) || token.startsWith("wk") -> EventKind.WORKSHOP
            Regex("""\bseminar\b""").containsMatchIn(type) -> EventKind.TUTORIAL
            else -> if (type.isEmpty() && token.isEmpty()) EventKind.OTHER else EventKind.ACTIVITY
        }
    }

    /** A cell announcing a day without classes, or null for anything else. */
    fun dayNoteKind(text: String): DayNoteKind? {
        val t = normalize(text).lowercase()
        return when {
            Regex("""\b(public holiday|holiday)\b""").containsMatchIn(t) -> DayNoteKind.PUBLIC_HOLIDAY
            Regex("""\b(break|recess|vacation|no class(es)?|closed)\b""").containsMatchIn(t) -> DayNoteKind.BREAK
            Regex("""\b(exam(ination)?s? week|assessment (&|and)?\s*(/or )?(exam )?week|exam period|study week|revision week)\b""").containsMatchIn(t) ||
                (t.contains("assessment") && t.contains("week")) -> DayNoteKind.ASSESSMENT_PERIOD
            else -> null
        }
    }
}
