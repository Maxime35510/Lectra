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
 * What the student can verify about an online session. [SCHEDULED] comes
 * from the timetable; [JOIN_OPEN] and [ENDED] only from Collaborate's own
 * session list, read in the student's session ([SessionObservation]).
 * Nothing else is ever claimed.
 */
enum class LiveStatus(val label: String) {
    SCHEDULED("Scheduled"),
    JOIN_OPEN("Join open on Collaborate"),
    ENDED("Ended on Collaborate"),
}

/** What Collaborate itself showed for a course's session at [observedAt] (epoch ms). */
data class SessionObservation(val courseId: String, val state: State, val observedAt: Long) {
    enum class State { JOIN_OPEN, ENDED, NOT_OPEN_YET }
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
    /** A Collaborate observation is shown only while it is this recent. */
    const val OBSERVATION_VALID_MS = 10 * 60 * 1000L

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

    /**
     * Status that may be shown for [event]: what Collaborate showed for its
     * course recently and while the class is scheduled, else [LiveStatus.SCHEDULED]
     * (the timetable) before and during the class, else nothing.
     */
    fun status(event: CalendarEvent, courseId: String?, observation: SessionObservation?, now: Instant): LiveStatus? {
        val phase = phase(event, now)
        val fresh = observation?.takeIf {
            courseId != null && it.courseId == courseId && now.toEpochMilli() - it.observedAt in 0..OBSERVATION_VALID_MS
        }
        // A Collaborate observation counts only around the class's own time (an hour before to the end).
        val near = phase == ClassPhase.SCHEDULED_NOW ||
            (phase == ClassPhase.UPCOMING && Duration.between(now, event.details.startsAt!!.toInstant()) <= Duration.ofHours(1))
        if (fresh != null && near) {
            when (fresh.state) {
                SessionObservation.State.JOIN_OPEN -> return LiveStatus.JOIN_OPEN
                SessionObservation.State.ENDED -> return LiveStatus.ENDED
                SessionObservation.State.NOT_OPEN_YET -> Unit
            }
        }
        return if (phase == ClassPhase.UPCOMING || phase == ClassPhase.SCHEDULED_NOW) LiveStatus.SCHEDULED else null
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
            val inLectra = policy.classify(link.url).let { it == BlackboardWebPolicy.Location.BLACKBOARD || it == BlackboardWebPolicy.Location.COLLABORATE }
            return JoinTarget.ClassLink(link.url, link.origin, inLectra)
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
