package com.lectra.app.acquisition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic URLs only: no real signature, token or recording path. */
class DownloadHostPolicyTest {
    private val psbInstitution = com.lectra.app.institution.TestInstitutions.PSB
    private val collaborate = DownloadHosts.forRoute(DownloadRoute.PROVIDER_DOWNLOAD_ACTION, psbInstitution)

    @Test
    fun collaborateDownloadAllowsItsHostsAndRecordingCdn() {
        assertTrue(collaborate.allows("https://au.bbcollab.com/download/synthetic"))
        assertTrue(collaborate.allows("https://au-lti.bbcollab.com/download/synthetic"))
        assertTrue(collaborate.allows("https://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/content/synthetic.mp4?Expires=1&Signature=x&Key-Pair-Id=y"))
        assertTrue(collaborate.allows("https://ULTRA-AU-PROD-SMS.cloudfront.cdn.bbcollab.com/content/synthetic.mp4"))
        assertTrue(collaborate.allows("https://d123.cloudfront.net/video.mp4?synthetic=1"))
    }

    @Test
    fun collaborateDownloadRejectsLookalikesAndUnsafeForms() {
        listOf(
            "http://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/content/a.mp4",
            "https://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com:444/content/a.mp4",
            "https://user@ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/content/a.mp4",
            "https://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com.evil.test/a.mp4",
            "https://evil-ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/a.mp4",
            "https://ultra-eu-prod-sms.cloudfront.cdn.bbcollab.com/a.mp4",
            "https://cdn.bbcollab.com/a.mp4",
            "https://eu.bbcollab.com/download/a",
            "https://cloudfront.net/video.mp4",
            "https://d123.cloudfront.net.evil.test/video.mp4",
            "https://d123.cloudfront.net:444/video.mp4",
            "https://psbacademyedu.blackboard.com/file.mp4",
            "not a url",
        ).forEach { assertFalse(it, collaborate.allows(it)) }
    }

    @Test
    fun institutionRouteAllowsOnlyItsProfileHosts() {
        // PSB has no confirmed institution-published recording file: nothing is allowed.
        val psb = DownloadHosts.forRoute(DownloadRoute.INSTITUTION_PUBLISHED_FILE, psbInstitution)
        assertFalse(psb.allows("https://psbacademyedu.blackboard.com/file.mp4"))
        assertFalse(psb.allows("https://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/content/a.mp4"))

        val profile = InstitutionDownloadProfile("example", setOf("media.example.test"))
        val policy = profile.policy
        assertTrue(policy.allows("https://media.example.test/lecture.mp4"))
        assertFalse(policy.allows("https://other.example.test/lecture.mp4"))
        assertFalse(policy.allows("https://media.example.test.evil.test/lecture.mp4"))
        // An institution profile never widens the provider route.
        assertFalse(collaborate.allows("https://media.example.test/lecture.mp4"))
    }

    @Test
    fun institutionProfileCannotListCollaborateHosts() {
        listOf("ultra-au-prod-sms.cloudfront.cdn.bbcollab.com", "au.bbcollab.com", "bbcollab.com", "AU-LTI.BBCOLLAB.COM").forEach { host ->
            assertThrows(IllegalArgumentException::class.java) { InstitutionDownloadProfile("example", setOf(host)) }
        }
    }

    @Test
    fun suffixMustCoverARegistrableDomain() {
        assertThrows(IllegalArgumentException::class.java) { DownloadHostPolicy(emptySet(), setOf(".net")) }
        assertThrows(IllegalArgumentException::class.java) { DownloadHostPolicy(emptySet(), setOf("cloudfront.net")) }
        assertFalse(DownloadHostPolicy.NONE.allows("https://au.bbcollab.com/a"))
    }

    @Test
    fun sourcesNeverPrintTheirUrl() {
        val source = AuthorizedSource("https://au.bbcollab.com/download/synthetic?token=synthetic", DownloadRoute.PROVIDER_DOWNLOAD_ACTION)
        assertEquals("AuthorizedSource(PROVIDER_DOWNLOAD_ACTION)", source.toString())
        assertEquals("Found(PROVIDER_DOWNLOAD_ACTION)", DiscoveryResult.Found(source).toString())
    }
}
