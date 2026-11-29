package com.lectra.app.web

import com.lectra.app.acquisition.DownloadHosts
import com.lectra.app.acquisition.DownloadRoute
import com.lectra.app.detection.ProviderSupport
import com.lectra.app.detection.VideoProviders
import com.lectra.app.institution.InstitutionRegistry
import com.lectra.app.institution.InstitutionSwitch
import com.lectra.app.institution.KnownInstitutions
import com.lectra.app.institution.LearnPlatform
import com.lectra.app.institution.TestInstitutions.CONTOSO
import com.lectra.app.institution.TestInstitutions.NORTHWIND
import com.lectra.app.institution.TestInstitutions.PSB
import com.lectra.app.work.DuplicateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Several institutions on different domains: navigation, redirects, links,
 * downloads and job identity never cross from one institution to another.
 * Fictitious institutions on reserved domains; synthetic IDs and tokens only.
 */
class InstitutionIsolationTest {
    private val psb = BlackboardWebPolicy(PSB)
    private val northwind = BlackboardWebPolicy(NORTHWIND)
    private val contoso = BlackboardWebPolicy(CONTOSO)
    private val recording = "0123456789abcdef0123456789abcdef"

    @Test
    fun eachPolicyAllowsOnlyItsOwnInstitution() {
        assertEquals(BlackboardWebPolicy.Location.BLACKBOARD, psb.classify("https://psbacademyedu.blackboard.com/ultra/course"))
        assertEquals(BlackboardWebPolicy.Location.BLACKBOARD, northwind.classify("https://learn.northwind.example/ultra/course"))
        // Another institution's Learn host is blocked: a WebView cannot be led to it.
        assertEquals(BlackboardWebPolicy.Location.BLOCKED, northwind.classify("https://psbacademyedu.blackboard.com/ultra/course"))
        assertEquals(BlackboardWebPolicy.Location.BLOCKED, psb.classify("https://learn.northwind.example/ultra/course"))
        assertEquals(BlackboardWebPolicy.Location.BLOCKED, contoso.classify("https://learn.northwind.example/"))
    }

    @Test
    fun signInHostsBelongToOneInstitution() {
        assertEquals(BlackboardWebPolicy.Location.SIGN_IN, northwind.classify("https://sso.northwind.example/idp/profile/SAML2"))
        assertEquals(BlackboardWebPolicy.Location.BLOCKED, psb.classify("https://sso.northwind.example/idp/profile/SAML2"))
        assertEquals(BlackboardWebPolicy.Location.SIGN_IN, contoso.classify("https://idp.contoso.example/"))
        // Contoso did not keep Microsoft sign-in: blocked for it.
        assertEquals(BlackboardWebPolicy.Location.BLOCKED, contoso.classify("https://login.microsoftonline.com/common"))
        assertEquals(BlackboardWebPolicy.Location.SIGN_IN, northwind.classify("https://login.microsoftonline.com/common"))
    }

    @Test
    fun maliciousRedirectsAreBlocked() {
        listOf(
            "http://learn.northwind.example/ultra",
            "https://learn.northwind.example.evil.example/ultra",
            "https://evil-learn.northwind.example/ultra",
            "https://sub.learn.northwind.example/ultra",
            "https://user:pass@learn.northwind.example/ultra",
            "https://learn.northwind.example:8443/ultra",
            "https://sso.northwind.example.evil.example/",
            "https://login.microsoftonline.com.evil.example/",
            "javascript:location='https://evil.example'",
            "data:text/html,redirect",
            "intent://learn.northwind.example/#Intent;scheme=https;end",
            "file:///sdcard/x.html",
            "about:blank",
            "https://eu.bbcollab.com/collab/ui/session/playback/load/$recording",
            "",
        ).forEach { assertFalse(it, northwind.isAllowedTopLevelNavigation(it)) }
    }

    @Test
    fun aSignInHostIsOfferedOnlyDuringSignInFromTheInstitutionsOwnPages() {
        val login = "https://learn.northwind.example/webapps/login/"
        val idp = "https://idp.northwind-sso.org/idp/profile/SAML2/Redirect/SSO?SAMLRequest=synthetic"
        assertEquals("idp.northwind-sso.org", northwind.signInHostToApprove(idp, login, signedIn = false))
        // From an approved sign-in page too (multi-step identity providers).
        assertEquals("idp.northwind-sso.org", northwind.signInHostToApprove(idp, "https://sso.northwind.example/login", signedIn = false))
        // Never once signed in: a link in a course is not a sign-in page.
        assertNull(northwind.signInHostToApprove(idp, "https://learn.northwind.example/ultra/course", signedIn = true))
        // Never from an unknown page, a blank page or no page.
        assertNull(northwind.signInHostToApprove(idp, "https://evil.example/", signedIn = false))
        assertNull(northwind.signInHostToApprove(idp, "about:blank", signedIn = false))
        assertNull(northwind.signInHostToApprove(idp, null, signedIn = false))
        // Never for a tested profile: PSB keeps its reviewed hosts.
        assertNull(psb.signInHostToApprove(idp, "https://psbacademyedu.blackboard.com/", signedIn = false))
        // Never for an unsafe target, an already allowed host, Collaborate or Blackboard's website.
        listOf(
            "http://idp.northwind-sso.org/",
            "https://10.0.0.5/sso",
            "https://user@idp.northwind-sso.org/",
            "https://idp.northwind-sso.org:8443/",
            "https://xn--idp-northwnd-9db.org/",
            "https://login.microsoftonline.com/common",
            "https://eu.bbcollab.com/collab/ui",
            "https://www.blackboard.com/",
            "javascript:alert(1)",
        ).forEach { assertNull(it, northwind.signInHostToApprove(it, login, signedIn = false)) }
    }

    @Test
    fun collaborateOnlyInTheInstitutionsRegistredRegions() {
        assertEquals(BlackboardWebPolicy.Location.COLLABORATE, northwind.classify("https://au-lti.bbcollab.com/collab/ui/scheduler/recording"))
        // Contoso has no Collaborate region: Collaborate is blocked for it.
        assertEquals(BlackboardWebPolicy.Location.BLOCKED, contoso.classify("https://au.bbcollab.com/collab/ui/session/playback/load/$recording"))
        assertEquals(CollaborateLaunch.PageKind.OTHER, CollaborateLaunch.kind("https://au-lti.bbcollab.com/collab/ui/scheduler/recording", contoso))
        assertNull(CollaborateLaunch.playerRecordingId("https://au.bbcollab.com/collab/ui/session/playback/load/$recording", contoso))
        // A Learn launch page belongs to its own institution only.
        val launch = "https://learn.northwind.example/ultra/courses/_1_1/outline/collab/launchRecordings"
        assertEquals("_1_1", CollaborateLaunch.launchCourse(launch, northwind))
        assertNull(CollaborateLaunch.launchCourse(launch, psb))
        assertEquals(CollaborateLaunch.PageKind.OTHER, CollaborateLaunch.kind(launch, psb))
        assertEquals(launch, CollaborateLaunch.learnLaunchUrl(northwind, "_1_1"))
    }

    @Test
    fun ultraAndOriginalEvidence() {
        // PSB is known to use Ultra: an Original page is not evidence for it.
        assertEquals(LearnPlatform.ULTRA, psb.authenticatedPlatform("https://psbacademyedu.blackboard.com/ultra/stream"))
        assertNull(psb.authenticatedPlatform("https://psbacademyedu.blackboard.com/webapps/portal/execute/tabs/tabAction"))
        // An institution not observed yet: either experience, never the sign-in page.
        assertEquals(LearnPlatform.ULTRA, northwind.authenticatedPlatform("https://learn.northwind.example/ultra/course"))
        assertEquals(LearnPlatform.ORIGINAL, northwind.authenticatedPlatform("https://learn.northwind.example/webapps/portal/execute/defaultTab"))
        assertNull(northwind.authenticatedPlatform("https://learn.northwind.example/webapps/login/"))
        assertNull(northwind.authenticatedPlatform("https://learn.northwind.example/"))
        assertNull(northwind.authenticatedPlatform("https://psbacademyedu.blackboard.com/ultra/course"))
        val original = BlackboardWebPolicy(NORTHWIND.copy(platform = LearnPlatform.ORIGINAL))
        assertNull(original.authenticatedPlatform("https://learn.northwind.example/ultra/course"))
        assertEquals("https://learn.northwind.example/webapps/portal/execute/defaultTab", original.probeUrl)
        assertEquals("https://psbacademyedu.blackboard.com/ultra/course", psb.probeUrl)
        assertEquals("https://learn.northwind.example/", northwind.probeUrl)
    }

    @Test
    fun pastedLinksAreCheckedAgainstTheActiveInstitution() {
        val psbLink = "https://psbacademyedu.blackboard.com/ultra/courses/_1_1/outline"
        assertTrue(LectureLinks.validate(psbLink, PSB.linkHosts) is LectureLinks.Result.Valid)
        assertEquals(LectureLinks.Result.Invalid(LectureLinks.Problem.WRONG_HOST), LectureLinks.validate(psbLink, NORTHWIND.linkHosts))
        assertEquals(LectureLinks.Result.Invalid(LectureLinks.Problem.WRONG_HOST), LectureLinks.validate(psbLink, null))
        val collab = "https://au.bbcollab.com/collab/ui/session/playback/load/$recording?authToken=synthetic.token.value"
        val valid = LectureLinks.validate(collab, NORTHWIND.linkHosts) as LectureLinks.Result.Valid
        assertTrue(valid.removedSensitiveData)
        assertFalse(valid.toString().contains("synthetic.token"))
        assertEquals(LectureLinks.Result.Invalid(LectureLinks.Problem.WRONG_HOST), LectureLinks.validate(collab, CONTOSO.linkHosts))
    }

    @Test
    fun downloadHostsFollowTheJobsInstitution() {
        val cdn = "https://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/content/synthetic.mp4"
        // PSB's written authorization: its Collaborate CDN for the player route.
        assertTrue(DownloadHosts.forRoute(DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK, PSB).allows(cdn))
        assertTrue(DownloadHosts.isPlayerMp4(cdn, PSB))
        // No other institution inherits it, even in the same Collaborate region.
        assertFalse(DownloadHosts.forRoute(DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK, NORTHWIND).allows(cdn))
        assertFalse(DownloadHosts.isPlayerMp4(cdn, NORTHWIND))
        // Collaborate's own download action stays available where Collaborate allows it (canDownload).
        assertTrue(DownloadHosts.forRoute(DownloadRoute.PROVIDER_DOWNLOAD_ACTION, NORTHWIND).allows(cdn))
        // An institution without a Collaborate region has no download host at all.
        DownloadRoute.entries.forEach { assertFalse(it.name, DownloadHosts.forRoute(it, CONTOSO).allows(cdn)) }
        assertFalse(DownloadHosts.forRoute(DownloadRoute.PROVIDER_DOWNLOAD_ACTION, CONTOSO).allows("https://d1.cloudfront.net/a.mp4"))
        // Institution-published files: no institution has a confirmed host.
        DownloadHosts.forRoute(DownloadRoute.INSTITUTION_PUBLISHED_FILE, NORTHWIND).let { assertFalse(it.allows("https://learn.northwind.example/a.mp4")) }
    }

    @Test
    fun jobsAreIdentifiedByInstitutionAccountAndRecording() {
        val account = "0123456789abcdef"
        val a = DuplicateCheck.recording(NORTHWIND.id, account, recording)
        val b = DuplicateCheck.recording(CONTOSO.id, account, recording)
        val p = DuplicateCheck.recording(KnownInstitutions.PSB_ACADEMY_ID, account, recording)
        assertNotEquals(a, b)
        assertNotEquals(a, p)
        // PSB Academy keeps its earlier format, so its existing history still prevents duplicates.
        assertEquals("recording:$account:$recording", p)
        assertEquals("recording:${NORTHWIND.id}:$account:$recording", a)
    }

    @Test
    fun aSharedWebViewIsClearedBeforeAnotherInstitutionSignsIn() {
        val registry = InstitutionRegistry(listOf(PSB, NORTHWIND), activeId = PSB.id, sharedSessionOwner = PSB.id)
        assertTrue(InstitutionSwitch.clearsSharedSession(WebSessions.Mode.SHARED, registry, NORTHWIND.id))
        assertFalse(InstitutionSwitch.clearsSharedSession(WebSessions.Mode.SHARED, registry, PSB.id))
        assertFalse(InstitutionSwitch.clearsSharedSession(WebSessions.Mode.SHARED, registry.copy(sharedSessionOwner = null), NORTHWIND.id))
        // Separate profiles: nothing to clear, each institution keeps its session.
        assertFalse(InstitutionSwitch.clearsSharedSession(WebSessions.Mode.PROFILES, registry, NORTHWIND.id))
    }

    @Test
    fun onlyCollaborateIsSupported() {
        assertEquals(listOf("collaborate"), VideoProviders.adapters.map { it.info.id })
        assertEquals(ProviderSupport.IMPLEMENTED, VideoProviders.all.first { it.id == "collaborate" }.support)
        listOf("panopto", "kaltura", "microsoft-stream").forEach { id ->
            assertEquals(ProviderSupport.PLANNED, VideoProviders.all.first { it.id == id }.support)
        }
        val player = "https://au.bbcollab.com/collab/ui/session/playback/load/$recording"
        assertEquals("collaborate", VideoProviders.adapterFor(player, PSB)?.info?.id)
        assertNull(VideoProviders.adapterFor(player, CONTOSO))
        assertNull(VideoProviders.adapterFor("https://university.hosted.panopto.com/Panopto/Pages/Viewer.aspx?id=synthetic", PSB))
    }
}
