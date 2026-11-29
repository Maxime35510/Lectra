package com.lectra.app.acquisition

import com.lectra.app.model.Availability
import com.lectra.app.model.BlackboardRecording
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic recordings and modules only. */
class InstitutionAcquisitionPolicyTest {
    private val psb = InstitutionPolicies.PSB_ACADEMY
    private val course = "_111_1"

    private fun rec(
        download: Availability = Availability.UNAVAILABLE,
        title: String = "Synthetic lecture",
        courseId: String = course,
    ) = BlackboardRecording(
        id = "0123456789abcdef0123456789abcdef", courseId = courseId, courseName = "Synthetic module", title = title,
        date = "", duration = "01:00:00", captions = Availability.UNAVAILABLE, authorizedDownload = download, sourcePath = "/x",
    )

    private fun access(modules: Set<String> = setOf(course), accepted: Boolean = true) = InstitutionAccess(psb, modules, accepted)

    @Test
    fun policyOnlyForPsbLearnHost() {
        assertNotNull(InstitutionPolicies.forInstitution(com.lectra.app.institution.TestInstitutions.PSB))
        assertNull(InstitutionPolicies.forInstitution(com.lectra.app.institution.TestInstitutions.NORTHWIND))
        assertNull(InstitutionPolicies.forInstitution(null))
        assertTrue(psb.partnerCaveat)
        assertTrue(psb.statement.contains("only for their personal revision"))
    }

    @Test
    fun providerDownloadAlwaysPreferred() {
        assertEquals(Eligibility.PROVIDER, AcquisitionEligibility.of(rec(Availability.AVAILABLE), InstitutionAccess.NONE))
        assertEquals(Eligibility.PROVIDER, AcquisitionEligibility.of(rec(Availability.AVAILABLE), access()))
    }

    @Test
    fun noInstitutionPolicyMeansOptionOff() {
        assertEquals(Eligibility.OFF, AcquisitionEligibility.of(rec(), InstitutionAccess.NONE))
        // Confirmations without an institution policy never make a recording downloadable.
        assertEquals(Eligibility.OFF, AcquisitionEligibility.of(rec(), InstitutionAccess(null, setOf(course), true)))
    }

    @Test
    fun unknownFlagIsNeverAssumed() {
        assertEquals(Eligibility.UNKNOWN, AcquisitionEligibility.of(rec(Availability.UNKNOWN), access()))
    }

    @Test
    fun institutionRouteNeedsModuleThenConditions() {
        assertEquals(Eligibility.CONFIRM_MODULE, AcquisitionEligibility.of(rec(), access(modules = emptySet(), accepted = true)))
        assertEquals(Eligibility.CONFIRM_MODULE, AcquisitionEligibility.of(rec(courseId = "_222_1"), access()))
        assertEquals(Eligibility.ACCEPT_CONDITIONS, AcquisitionEligibility.of(rec(), access(accepted = false)))
        val ok = AcquisitionEligibility.of(rec(), access())
        assertEquals(Eligibility.INSTITUTION, ok)
        assertEquals(DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK, ok.route)
        assertTrue(ok.queueable)
    }

    @Test
    fun restrictionInTitleWinsOverConfirmations() {
        listOf("Week 3 (do not download)", "CONFIDENTIAL review", "Partner session - not for distribution", "Restricted recording", "No download please")
            .forEach { assertEquals(it, Eligibility.RESTRICTED, AcquisitionEligibility.of(rec(title = it), access())) }
        listOf("Lecture 4: downloading files in Java", "Data structures review", "Unrestricted access patterns? no", "Restrictions of arrays")
            .forEach { assertFalse(it, psb.restrictedByTitle(it)) }
    }

    @Test
    fun permissionRequestListsWhatToConfirm() {
        val other = rec(courseId = "_222_1").copy(id = "fedcba9876543210fedcba9876543210", courseName = "Other module")
        val request = PermissionRequest.of(listOf(rec(), other), access(modules = setOf(course), accepted = false))
        assertEquals(mapOf("_222_1" to "Other module"), request.modulesToConfirm)
        assertTrue(request.conditionsNeeded)
        assertNull(request.problem)
        assertTrue(request.institutionRoute)
        assertFalse(request.ready)

        val ready = PermissionRequest.of(listOf(rec()), access())
        assertTrue(ready.ready)
    }

    @Test
    fun permissionRequestReportsBlockingRecording() {
        val request = PermissionRequest.of(listOf(rec(), rec(title = "Do not download")), access())
        assertNotNull(request.problem)
        assertFalse(request.ready)
        val off = PermissionRequest.of(listOf(rec()), InstitutionAccess.NONE)
        assertTrue(off.problem!!.contains("download option"))
        assertFalse(off.institutionRoute)
    }

    @Test
    fun providerRecordingsNeedNoConfirmation() {
        val request = PermissionRequest.of(listOf(rec(Availability.AVAILABLE)), InstitutionAccess.NONE)
        assertTrue(request.ready)
        assertFalse(request.conditionsNeeded)
        assertFalse(request.institutionRoute)
    }

    @Test
    fun conditionsTextForbidsSaleAndRedistribution() {
        assertTrue(PersonalUseTerms.TEXT.contains("personal revision"))
        assertTrue(PersonalUseTerms.TEXT.contains("not sell"))
        assertTrue(PersonalUseTerms.TEXT.contains("redistribute"))
        assertTrue(PersonalUseTerms.TEXT.contains("does not replace"))
    }

    @Test
    fun playerMediaMustBeAPlainMp4OnTheRecordingCdn() {
        assertTrue(DownloadHosts.isPlayerMp4("https://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/content/a/b.mp4?Expires=1&Signature=x&Key-Pair-Id=y", com.lectra.app.institution.TestInstitutions.PSB))
        assertFalse(DownloadHosts.isPlayerMp4("https://ultra-au-prod-sms.cloudfront.cdn.bbcollab.com/content/a/b.m3u8", com.lectra.app.institution.TestInstitutions.PSB))
        assertFalse(DownloadHosts.isPlayerMp4("https://d123.cloudfront.net/b.mp4", com.lectra.app.institution.TestInstitutions.PSB))
        assertFalse(DownloadHosts.isPlayerMp4("https://au.bbcollab.com/b.mp4", com.lectra.app.institution.TestInstitutions.PSB))
        assertFalse(DownloadHosts.isPlayerMp4("blob:https://au.bbcollab.com/1234", com.lectra.app.institution.TestInstitutions.PSB))
        val route = DownloadHosts.forRoute(DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK, com.lectra.app.institution.TestInstitutions.PSB)
        assertFalse(route.allows("https://d123.cloudfront.net/b.mp4"))
    }
}
