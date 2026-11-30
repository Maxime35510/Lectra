package com.lectra.app.liveclass

import com.lectra.app.model.BlackboardCourse
import com.lectra.app.util.ModuleNames

/**
 * Suggests the Blackboard course of a timetable module from the student's own
 * catalog (Join class). PSB's timetable prints a module code (`901XY`) and
 * Blackboard's course names hold it inside a longer code
 * (`CU T999 PSB901XY Distributed Systems FT`, observed). A
 * suggestion is made only when exactly one course matches; the student
 * confirms or changes it. Pure Kotlin, unit-tested.
 */
object CourseMatcher {
    enum class Reason(val label: String) {
        MODULE_CODE("Matched by module code"),
        MODULE_NAME("Matched by module name"),
    }

    data class Suggestion(val course: BlackboardCourse, val reason: Reason)

    /** The single course of [courses] that matches the module, or null when none or several do. */
    fun suggest(moduleCode: String?, moduleName: String?, courses: List<BlackboardCourse>): Suggestion? {
        val distinct = courses.distinctBy { it.id }
        val byCode = moduleCode?.let { code -> distinct.filter { hasCode(it.name, code) } }.orEmpty()
        if (byCode.size == 1) return Suggestion(byCode.single(), Reason.MODULE_CODE)
        // Several courses carry the code (a resit, a second cohort): the name may tell them apart.
        val pool = byCode.ifEmpty { distinct }
        val byName = moduleName?.let(::normalize)?.takeIf { it.length >= 4 }?.let { name -> pool.filter { normalize(ModuleNames.short(it.name)) == name } }.orEmpty()
        if (byName.size == 1) return Suggestion(byName.single(), if (byCode.isNotEmpty()) Reason.MODULE_CODE else Reason.MODULE_NAME)
        return null
    }

    /**
     * True when [courseName] holds [moduleCode] as one of its codes: the
     * same token, or a token made of a short letter prefix and the code
     * (`PSB901XY` for `901XY`). A code must contain a digit.
     */
    fun hasCode(courseName: String, moduleCode: String): Boolean {
        val code = moduleCode.trim().uppercase()
        if (code.length < 3 || code.none { it.isDigit() } || code.any { !it.isLetterOrDigit() }) return false
        return courseName.uppercase().split(Regex("[^A-Z0-9]+")).any { token ->
            token == code || (token.endsWith(code) && token.length - code.length in 1..4 && token.dropLast(code.length).all { it.isLetter() })
        }
    }

    private fun normalize(name: String): String = name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it != "and" && it != "of" }.joinToString(" ")
}
