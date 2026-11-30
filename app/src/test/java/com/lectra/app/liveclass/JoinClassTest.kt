package com.lectra.app.liveclass

import com.lectra.app.calendar.model.CalendarData
import com.lectra.app.calendar.model.CalendarEvent
import com.lectra.app.calendar.model.ClassUrl
import com.lectra.app.calendar.model.Delivery
import com.lectra.app.calendar.model.EventDetails
import com.lectra.app.calendar.model.EventKind
import com.lectra.app.calendar.model.EventLinks
import com.lectra.app.calendar.model.EventStatus
import com.lectra.app.calendar.model.ModuleLink
import com.lectra.app.calendar.store.CalendarCodec
import com.lectra.app.institution.Institution
import com.lectra.app.institution.LearnPlatform
import com.lectra.app.institution.TestInstitutions
import com.lectra.app.model.BlackboardCourse
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Join class: class links, module ↔ course matching, next class, status and join target. Fictitious data only. */
class JoinClassTest {
    private val sg = ZoneId.of("Asia/Singapore")

    private fun event(
        id: String,
        date: LocalDate,
        start: LocalTime?,
        end: LocalTime?,
        module: String? = "901XY",
        delivery: Delivery = Delivery.ONLINE,
        status: EventStatus = EventStatus.ACTIVE,
        links: EventLinks = EventLinks(),
    ) = CalendarEvent(
        id = id,
        key = id,
        series = "s",
        source = EventDetails(date, start, end, sg, "Example Module", EventKind.LECTURE, moduleCode = module, moduleName = "Example Module", delivery = delivery),
        status = status,
        firstRevision = "r1",
        lastChangedRevision = "r1",
        links = links,
    )

    private fun at(date: String, time: String) = ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), sg).toInstant()

    // --- Class links -----------------------------------------------------------------------

    @Test
    fun acceptsHttpsLinksAndDropsTheFragment() {
        val r = ClassLinks.validate("  https://Teams.Example.COM/l/meetup-join/19%3ameeting_x/0?context=%7b%22Tid%22%3a%221%22%7d#frag ")
        r as ClassLinks.Result.Valid
        assertEquals("https://teams.example.com/l/meetup-join/19%3ameeting_x/0?context=%7b%22Tid%22%3a%221%22%7d", r.url)
        assertEquals("teams.example.com", r.host)
        assertEquals("https://au.bbcollab.com/guest/0123456789abcdef", ClassLinks.normalize("https://au.bbcollab.com/guest/0123456789abcdef"))
    }

    @Test
    fun refusesUnsafeOrMalformedLinks() {
        listOf(
            "", "   ", "http://meet.example.com/x", "ftp://meet.example.com/x", "javascript:alert(1)", "file:///sdcard/x",
            "content://x/y", "meet.example.com/x", "https://user:pw@meet.example.com/x", "https://meet.example.com:8443/x",
            "https://192.168.1.10/x", "https://localhost/x", "https://meet example.com", "https://meet.example.com/a b",
            "https://" + "a".repeat(2050) + ".com",
        ).forEach { assertTrue(it, ClassLinks.validate(it) is ClassLinks.Result.Invalid) }
    }

    @Test
    fun refusesCredentialsInTheQuery() {
        listOf(
            "https://au.bbcollab.com/collab/ui/session/playback/load/0123456789abcdef0123456789abcdef?authToken=synthetic.jwt.value",
            "https://zoom.example.com/j/123?pwd=synthetic",
            "https://meet.example.com/x?access_token=a",
            "https://meet.example.com/x?Signature=a&Expires=1",
            "https://meet.example.com/x?sessionId=a",
            "https://meet.example.com/x?a=1&passcode=2",
            "https://meet.example.com/x?api%5Fkey=2",
        ).forEach { assertTrue(it, ClassLinks.validate(it) is ClassLinks.Result.Invalid) }
        assertNull(ClassLinks.credentialParameter("context=1&lang=en"))
        val message = (ClassLinks.validate("https://zoom.example.com/j/1?pwd=x") as ClassLinks.Result.Invalid).message
        assertFalse("the value is never echoed", message.contains("=x"))
    }

    // --- Course matching -------------------------------------------------------------------

    private val courses = listOf(
        BlackboardCourse("_101_1", "CU T999 PSB901XY Example Module FT"),
        BlackboardCourse("_102_1", "CU T999 PSB902XY Another Module FT"),
        BlackboardCourse("_103_1", "Student Orientation 2026"),
    )

    @Test
    fun suggestsTheSingleCourseCarryingTheModuleCode() {
        val s = CourseMatcher.suggest("901XY", "Example Module", courses)!!
        assertEquals("_101_1", s.course.id)
        assertEquals(CourseMatcher.Reason.MODULE_CODE, s.reason)
        assertTrue(CourseMatcher.hasCode("CU T999 PSB901XY Example", "901xy"))
        assertFalse("a longer number is another code", CourseMatcher.hasCode("CU T999 PSB1901XY Example", "901XY"))
        assertFalse(CourseMatcher.hasCode("CU T999 PSB901XYX Example", "901XY"))
        assertFalse("a code needs a digit", CourseMatcher.hasCode("Study Skills", "IT"))
    }

    @Test
    fun suggestsNothingWhenAmbiguousOrUnknown() {
        val twice = courses + BlackboardCourse("_104_1", "CU T998 PSB901XY Example Module Resit FT")
        // Two courses carry the code; only one has exactly the module's name.
        assertEquals("_101_1", CourseMatcher.suggest("901XY", "Example Module", twice)!!.course.id)
        assertNull(CourseMatcher.suggest("901XY", null, twice))
        assertNull(CourseMatcher.suggest("999XX", null, courses))
        assertNull(CourseMatcher.suggest(null, null, courses))
        // By name only when no course has the code.
        val byName = CourseMatcher.suggest("777ZZ", "Another Module", courses)!!
        assertEquals("_102_1", byName.course.id)
        assertEquals(CourseMatcher.Reason.MODULE_NAME, byName.reason)
    }

    // --- Next class and status -------------------------------------------------------------

    private val day = LocalDate.parse("2026-12-01")
    private val data = CalendarData(
        institutionId = "psb-academy",
        owner = "local",
        events = listOf(
            event("a", day, LocalTime.of(9, 0), LocalTime.of(12, 0), module = "902XY", delivery = Delivery.IN_PERSON),
            event("b", day, LocalTime.of(15, 30), LocalTime.of(18, 30)),
            event("c", day, null, null),
            event("d", day.plusDays(1), LocalTime.of(9, 0), LocalTime.of(12, 0), status = EventStatus.REMOVED),
            event("e", day.plusDays(2), LocalTime.of(12, 0), LocalTime.of(15, 0)),
        ),
    )

    @Test
    fun nextClassIsTheOneNowElseTheFirstToCome() {
        assertEquals("a", LiveClasses.nextClass(data, at("2026-12-01", "08:00"))!!.id)
        assertEquals("a", LiveClasses.nextClass(data, at("2026-12-01", "11:59"))!!.id)
        assertEquals("b", LiveClasses.nextClass(data, at("2026-12-01", "12:00"))!!.id)
        // Removed classes and classes without a time are never "next".
        assertEquals("e", LiveClasses.nextClass(data, at("2026-12-02", "00:00"))!!.id)
        assertNull(LiveClasses.nextClass(data, at("2026-12-04", "00:00")))
    }

    @Test
    fun nextClassOfOneCourseUsesTheModuleLink() {
        val linked = data.withModuleLink(ModuleLink("901XY", courseId = "_101_1"))
        assertEquals("b", LiveClasses.nextClass(linked, at("2026-12-01", "08:00"), courseFilter = "_101_1")!!.id)
        assertNull(LiveClasses.nextClass(data, at("2026-12-01", "08:00"), courseFilter = "_101_1"))
    }

    @Test
    fun statusIsTheTimetableUnlessCollaborateShowedMoreRecently() {
        val b = data.events.first { it.id == "b" }
        val before = at("2026-12-01", "15:10")
        assertEquals(LiveStatus.SCHEDULED, LiveClasses.status(b, "_101_1", null, before))
        val open = SessionObservation("_101_1", SessionObservation.State.JOIN_OPEN, before.toEpochMilli() - 60_000)
        assertEquals(LiveStatus.JOIN_OPEN, LiveClasses.status(b, "_101_1", open, before))
        // Another course, an old observation, or a class far away: the observation is not used.
        assertEquals(LiveStatus.SCHEDULED, LiveClasses.status(b, "_102_1", open, before))
        assertEquals(LiveStatus.SCHEDULED, LiveClasses.status(b, "_101_1", open, before.plusSeconds(11 * 60)))
        val morning = at("2026-12-01", "08:00")
        assertEquals(LiveStatus.SCHEDULED, LiveClasses.status(b, "_101_1", open.copy(observedAt = morning.toEpochMilli()), morning))
        val ended = SessionObservation("_101_1", SessionObservation.State.ENDED, at("2026-12-01", "18:20").toEpochMilli())
        assertEquals(LiveStatus.ENDED, LiveClasses.status(b, "_101_1", ended, at("2026-12-01", "18:21")))
        // After the class, nothing is claimed.
        assertNull(LiveClasses.status(b, "_101_1", null, at("2026-12-01", "19:00")))
        assertEquals(ClassPhase.NO_TIME, LiveClasses.phase(data.events.first { it.id == "c" }, before))
    }

    // --- Join target -----------------------------------------------------------------------

    @Test
    fun joinTargetPrefersTheClassLinkThenTheCourse() {
        val psb = TestInstitutions.PSB
        val b = data.events.first { it.id == "b" }
        assertEquals(JoinTarget.None, LiveClasses.joinTarget(b, data, psb))

        val course = LiveClasses.joinTarget(b, data.withModuleLink(ModuleLink("901XY", courseId = "_101_1")), psb) as JoinTarget.BlackboardCourse
        assertEquals("https://psbacademyedu.blackboard.com/ultra/courses/_101_1/outline", course.url)
        // A suggestion is usable before it is confirmed (it is the student's own course).
        assertEquals(course, LiveClasses.joinTarget(b, data, psb, suggestedCourseId = "_101_1"))

        val external = data.withModuleLink(ModuleLink("901XY", courseId = "_101_1", classUrl = ClassUrl("https://meet.example.com/x", ClassUrl.Origin.ENTERED_BY_STUDENT)))
        val link = LiveClasses.joinTarget(b, external, psb) as JoinTarget.ClassLink
        assertFalse("another site opens in the browser", link.opensInLectra)
        val collab = data.withModuleLink(ModuleLink("901XY", classUrl = ClassUrl("https://au.bbcollab.com/guest/0123456789abcdef", ClassUrl.Origin.ENTERED_BY_STUDENT)))
        assertTrue("the institution's Collaborate opens in Lectra", (LiveClasses.joinTarget(b, collab, psb) as JoinTarget.ClassLink).opensInLectra)
        // Another institution's policy never opens PSB's pages in Lectra.
        val other = TestInstitutions.CONTOSO
        val psbLink = data.withModuleLink(ModuleLink("901XY", classUrl = ClassUrl("https://psbacademyedu.blackboard.com/ultra/course", ClassUrl.Origin.ENTERED_BY_STUDENT)))
        assertFalse((LiveClasses.joinTarget(b, psbLink, other) as JoinTarget.ClassLink).opensInLectra)
        // Learn Original is not tested: no course page is built for it.
        val original: Institution = TestInstitutions.NORTHWIND.copy(platform = LearnPlatform.ORIGINAL)
        assertNull(LiveClasses.courseUrl(original, "_101_1"))
        assertNull(LiveClasses.courseUrl(psb, "../x"))
    }

    @Test
    fun moduleLinksSurviveStorageAndAreValidatedOnReading() {
        val linked = data.withModuleLink(
            ModuleLink("901XY", courseId = "_101_1", courseName = "CU T999 PSB901XY Example Module FT", classUrl = ClassUrl("https://meet.example.com/x", ClassUrl.Origin.ENTERED_BY_STUDENT), updatedAt = 5),
        )
        val json = CalendarCodec.encode(linked)
        assertEquals(linked.moduleLinks, CalendarCodec.decode(JSONObject(json.toString()))!!.moduleLinks)
        // A tampered file: an unsafe address and a malformed course ID are dropped, never trusted.
        val tampered = JSONObject(json.toString())
        tampered.getJSONArray("moduleLinks").getJSONObject(0).put("classUrl", "https://zoom.example.com/j/1?pwd=x").put("courseId", "../x")
        assertTrue(CalendarCodec.decode(tampered)!!.moduleLinks.isEmpty())
        // Removing both links removes the module's entry.
        assertTrue(linked.withModuleLink(ModuleLink("901XY")).moduleLinks.isEmpty())
        // Files written before Join class (no moduleLinks key) still load.
        val old = CalendarCodec.encode(data).apply { remove("moduleLinks") }
        assertTrue(CalendarCodec.decode(old)!!.moduleLinks.isEmpty())
    }
}
