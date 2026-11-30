package com.lectra.app.calendar.parse

import com.lectra.app.calendar.model.Confidence
import com.lectra.app.calendar.model.EventField

/**
 * Validation and confidence assessment of a parsed timetable. Reports what a
 * student should know before importing; it never fills a gap (a missing
 * session number stays missing).
 */
object TimetableValidator {

    fun check(events: List<ParsedEvent>, modules: List<ModuleInfo>, unmappedCharacters: Int): List<ParseIssue> {
        val issues = ArrayList<ParseIssue>()
        if (unmappedCharacters > 0) {
            issues.add(ParseIssue(IssueLevel.WARNING, "$unmappedCharacters characters of this PDF could not be read and are shown as �."))
        }

        // Sessions not printed in the timetable (per module and class type): reported, never invented.
        events.filter { it.details.sessionNumber != null && it.details.moduleCode != null }
            .groupBy { it.details.moduleCode!! to it.details.kind }
            .forEach { (group, list) ->
                val numbers = list.mapNotNull { it.details.sessionNumber }.toSortedSet()
                val missing = (1..numbers.last()).filter { it !in numbers }
                if (missing.isNotEmpty()) {
                    val name = modules.firstOrNull { it.code == group.first }?.name?.let { "$it (${group.first})" } ?: group.first
                    val kind = group.second.label.lowercase()
                    val phrase = if (missing.size == 1) "$kind ${missing[0]} is" else
                        "${kind}s ${missing.dropLast(1).joinToString(", ")} and ${missing.last()} are"
                    issues.add(ParseIssue(IssueLevel.INFO, "$name: $phrase not in this timetable."))
                }
            }

        // Module codes without a legend entry.
        val known = modules.map { it.code }.toSet()
        events.mapNotNull { it.details.moduleCode }.distinct().filter { it !in known && known.isNotEmpty() }.forEach { code ->
            issues.add(ParseIssue(IssueLevel.WARNING, "Module $code is not in the timetable's module list."))
        }

        // Overlapping classes on one day.
        events.groupBy { it.details.date }.forEach { (date, day) ->
            val timed = day.filter { it.details.start != null && it.details.end != null }.sortedBy { it.details.start }
            timed.zipWithNext().filter { (a, b) -> b.details.start!!.isBefore(a.details.end!!) }.forEach { (a, b) ->
                issues.add(ParseIssue(IssueLevel.INFO, "${a.details.title} and ${b.details.title} overlap.", date))
            }
        }

        val uncertain = events.count { e -> e.confidence.values.any { it == Confidence.LOW || it == Confidence.MISSING } }
        if (uncertain > 0) {
            issues.add(ParseIssue(IssueLevel.WARNING, "$uncertain ${if (uncertain == 1) "class needs" else "classes need"} a check (missing or uncertain details)."))
        }
        val noTime = events.count { it.confidence[EventField.START] == Confidence.MISSING }
        if (noTime > 0) {
            issues.add(ParseIssue(IssueLevel.WARNING, "$noTime ${if (noTime == 1) "class has" else "classes have"} no time in the timetable."))
        }
        return issues
    }
}
