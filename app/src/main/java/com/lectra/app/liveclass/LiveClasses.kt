package com.lectra.app.liveclass

import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.ClassUrl
import com.lectra.app.institution.Institution
import com.lectra.app.institution.LearnPlatform
import com.lectra.app.web.BlackboardWebPolicy
import java.time.Duration
import java.time.Instant

/**
 * Where a class stands in time according to the timetable. This is the
 * timetable's schedule only: it never says that a class really started, that
 * its online session is open or that it is recorded.
 */
enum class ClassPhase { UPCOMING, SCHEDULED_NOW, PAST, NO_TIME }

/**
 * What the student can verify about a class: only that the timetable
 * schedules it. Whether Collaborate opened a session or ended it is not
 * shown: it could not be observed reliably on PSB's pages yet
 * (docs/PHASE_V1.md §5), and Lectra never claims what it cannot verify.
 */
enum class LiveStatus(val label: String) {
    SCHEDULED("Scheduled"),
}

/** How the student can join a class. Never an invented address. */
sealed interface JoinTarget {
    /** A class address (official, or typed by the student). */
    data class ClassLink(val url: String, val origin: ClassUrl.Origin, val opensInLectra: Boolean) : JoinTarget

    /** The class's Blackboard course page, where Collaborate's own Join session is. Opens in Lectra (the student's session). */
    data class BlackboardCourse(val url: String, val courseId: String) : JoinTarget

    /** Nothing to join from: no link and no Blackboard course linked. */
    data object None : JoinTarget
}

object LiveClasses {
    fun phase(event: CalendarEvent, now: Instant): ClassPhase {
        val d = event.details
        val start = d.startsAt?.toInstant() ?: return ClassPhase.NO_TIME
        // Without an end time, the class is "now" for its first hour at most.
        val end = d.endsAt?.toInstant()?.takeIf { it.isAfter(start) } ?: start.plus(Duration.ofHours(1))
        return when {
            now.isBefore(start) -> ClassPhase.UPCOMING
            now.isBefore(end) -> ClassPhase.SCHEDULED_NOW
            else -> ClassPhase.PAST
        }
    }

    /**
     * The next class of the calendar: the one scheduled now, else the first
     * one to come. Classes without a time are skipped. [courseFilter] keeps
     * only the classes linked to one Blackboard course.
     */
    fun nextClass(data: CalendarData, now: Instant, courseFilter: String? = null): CalendarEvent? =
        upcoming(data, now, courseFilter).firstOrNull()

    /** Classes scheduled now or later, in start order. */
    fun upcoming(data: CalendarData, now: Instant, courseFilter: String? = null): List<CalendarEvent> =
        data.activeEvents.asSequence()
            .filter { it.details.startsAt != null }
            .filter { courseFilter == null || data.courseIdFor(it) == courseFilter }
            .filter { phase(it, now) == ClassPhase.UPCOMING || phase(it, now) == ClassPhase.SCHEDULED_NOW }
            .sortedBy { it.details.startsAt!!.toInstant() }
            .toList()

    /** [LiveStatus.SCHEDULED] before and during the class's printed times, else nothing. */
    fun status(event: CalendarEvent, now: Instant): LiveStatus? =
        when (phase(event, now)) {
            ClassPhase.UPCOMING, ClassPhase.SCHEDULED_NOW -> LiveStatus.SCHEDULED
            else -> null
        }

    /**
     * How to join [event] in [institution]: the class address when there is
     * one (in Lectra when it is one of the institution's own allowed pages,
     * else in the browser), else the linked Blackboard course (Learn Ultra,
     * where Collaborate's Join session is), else nothing.
     */
    fun joinTarget(event: CalendarEvent, data: CalendarData, institution: Institution, suggestedCourseId: String? = null): JoinTarget {
        val policy = BlackboardWebPolicy(institution)
        data.classUrlFor(event)?.let { link ->
            ClassLinks.normalize(link.url)?.let { url ->
                val location = policy.classify(url)
                return JoinTarget.ClassLink(url, link.origin, location == BlackboardWebPolicy.Location.BLACKBOARD || location == BlackboardWebPolicy.Location.COLLABORATE)
            }
        }
        val courseId = data.courseIdFor(event) ?: suggestedCourseId
        return courseId?.let { courseUrl(institution, it) }?.let { JoinTarget.BlackboardCourse(it, courseId) } ?: JoinTarget.None
    }

    /** The Learn Ultra page of a course of the student's catalog, or null (other Learn experiences are not tested). */
    fun courseUrl(institution: Institution, courseId: String): String? {
        if (!courseId.matches(COURSE_ID)) return null
        if (institution.platform == LearnPlatform.ORIGINAL) return null
        return "https://${institution.learnHost}/ultra/courses/$courseId/outline"
    }

    private val COURSE_ID = Regex("_[0-9]{1,12}_1")
}
