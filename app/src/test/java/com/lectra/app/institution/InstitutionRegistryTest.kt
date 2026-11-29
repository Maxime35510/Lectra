package com.lectra.app.institution

import com.lectra.app.acquisition.InstitutionPolicies
import com.lectra.app.institution.InstitutionRegistry.Change
import com.lectra.app.institution.TestInstitutions.valid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Institution Manager rules: several institutions, one active, nothing inherited. Fictitious institutions only. */
class InstitutionRegistryTest {
    private val idA = "i-00000000000000aa"
    private val idB = "i-00000000000000bb"

    private fun withPsb(): InstitutionRegistry =
        (InstitutionRegistry().addKnown(KnownInstitutions.PSB_ACADEMY, 1) as Change.Done).registry.setActive(KnownInstitutions.PSB_ACADEMY_ID)

    private fun InstitutionRegistry.other(name: String, url: String, id: String) = (addOther(name, valid(url), id, 2) as Change.Done)

    @Test
    fun psbIsTheTestedProfileWithItsReviewedHosts() {
        val psb = withPsb().active!!
        assertEquals("psbacademyedu.blackboard.com", psb.learnHost)
        assertTrue(psb.tested)
        assertEquals(LearnPlatform.ULTRA, psb.platform)
        assertEquals(setOf("au"), psb.collaborateRegions)
        assertEquals(SignInHosts.MICROSOFT, psb.signInHosts)
        assertEquals(WebProfileNames.DEFAULT, WebProfileNames.forInstitution(psb))
    }

    @Test
    fun anOtherInstitutionIsNotTestedAndHasItsOwnProfile() {
        val added = withPsb().other("Northwind University", "https://learn.northwind.test/webapps/login/?ticket=SYNTHETIC", idA)
        val n = added.institution
        assertFalse(n.tested)
        assertNull(n.knownProfile)
        assertEquals("/webapps/login/", n.entryPath)
        assertEquals("https://learn.northwind.test/webapps/login/", n.homeUrl)
        assertEquals(LearnPlatform.UNKNOWN, n.platform)
        assertEquals("lectra-$idA", WebProfileNames.forInstitution(n))
        // Adding does not change the active institution.
        assertEquals(KnownInstitutions.PSB_ACADEMY_ID, added.registry.activeId)
    }

    @Test
    fun severalInstitutionsOneActiveAtATime() {
        var r = withPsb()
        r = r.other("Northwind", "learn.northwind.test", idA).registry
        r = r.other("Contoso", "contoso.blackboard.test", idB).registry
        assertEquals(3, r.institutions.size)
        r = r.setActive(idA)
        assertEquals(idA, r.active?.id)
        r = r.setActive("i-ffffffffffffffff") // unknown: unchanged
        assertEquals(idA, r.activeId)
        r = r.setActive(KnownInstitutions.PSB_ACADEMY_ID)
        assertEquals(KnownInstitutions.PSB_ACADEMY_ID, r.activeId)
        assertEquals(3, r.institutions.size)
    }

    @Test
    fun theAddressOfATestedInstitutionCannotBeTypedAsAnOtherOne() {
        val r = InstitutionRegistry()
        val change = r.addOther("PSB Academy copy", valid("https://PSBACADEMYEDU.blackboard.com/ultra"), idA, 1)
        assertTrue(change is Change.UseKnown)
    }

    @Test
    fun theSameHostCannotBeAddedTwice() {
        val r = withPsb().other("Northwind", "learn.northwind.test", idA).registry
        val again = r.addOther("Northwind again", valid("https://LEARN.northwind.test/ultra"), idB, 3)
        assertTrue(again is Change.AlreadyAdded)
    }

    @Test
    fun namesAreCleanedAndBounded() {
        val r = InstitutionRegistry()
        assertEquals(InstitutionRegistry.NameProblem.EMPTY, (r.addOther("  \u0007 ", valid("learn.northwind.test"), idA, 1) as Change.Invalid).problem)
        assertEquals(InstitutionRegistry.NameProblem.TOO_LONG, (r.addOther("x".repeat(81), valid("learn.northwind.test"), idA, 1) as Change.Invalid).problem)
        assertEquals("Northwind University", (r.addOther("  Northwind \n University ", valid("learn.northwind.test"), idA, 1) as Change.Done).institution.name)
    }

    @Test
    fun psbRuleIsNeverInheritedByAnotherInstitution() {
        // A student-added institution named exactly like PSB, or on another host, has no authorization.
        val sameName = InstitutionRegistry().other("PSB Academy", "psb-academy.blackboard.test", idA).institution
        assertNull(InstitutionPolicies.forInstitution(sameName))
        // A forged profile pretending to be PSB on another host or with another ID has none either.
        val psb = KnownInstitutions.PSB_ACADEMY.create(0)
        assertNull(InstitutionPolicies.forInstitution(psb.copy(learnHost = "evil.blackboard.test")))
        assertNull(InstitutionPolicies.forInstitution(psb.copy(id = idA)))
        assertNull(InstitutionPolicies.forInstitution(psb.copy(knownProfile = null)))
        assertNotNull(InstitutionPolicies.forInstitution(psb))
        // Switching active institution changes nothing about it.
        var r = withPsb().other("Northwind", "learn.northwind.test", idA).registry.setActive(idA)
        assertNull(InstitutionPolicies.forInstitution(r.active))
        r = r.setActive(KnownInstitutions.PSB_ACADEMY_ID)
        assertNotNull(InstitutionPolicies.forInstitution(r.active))
    }

    @Test
    fun editRenamesAndChangesTheAddressOfAnOtherInstitutionOnly() {
        var r = withPsb().other("Northwind", "learn.northwind.test", idA).registry
        r = r.approveSignInHost(idA, "sso.northwind.test")
        val edited = r.edit(idA, "Northwind Uni", valid("https://bb.northwind.test/ultra")) as Change.Done
        assertEquals("Northwind Uni", edited.institution.name)
        assertEquals("bb.northwind.test", edited.institution.learnHost)
        assertEquals("/ultra", edited.institution.entryPath)
        // A new Blackboard site: approved sign-in hosts and detection start again.
        assertEquals(SignInHosts.MICROSOFT, edited.institution.signInHosts)
        assertEquals(LearnPlatform.UNKNOWN, edited.institution.platform)
        assertTrue(edited.registry.hostChanged(r.find(idA)!!, edited.institution))

        assertEquals(Change.FixedAddress, withPsb().edit(KnownInstitutions.PSB_ACADEMY_ID, "PSB", valid("https://other.blackboard.test/")))
        val renamed = withPsb().edit(KnownInstitutions.PSB_ACADEMY_ID, "PSB Academy Singapore", null) as Change.Done
        assertEquals("psbacademyedu.blackboard.com", renamed.institution.learnHost)
        assertEquals("PSB Academy Singapore", renamed.institution.name)
        assertTrue(r.edit(idA, "x", valid("https://psbacademyedu.blackboard.com/")) is Change.UseKnown)
        assertEquals(Change.NotFound, r.edit(idB, "x", null))
    }

    @Test
    fun removingForgetsOnlyThatInstitution() {
        var r = withPsb().other("Northwind", "learn.northwind.test", idA).registry.copy(sharedSessionOwner = KnownInstitutions.PSB_ACADEMY_ID)
        r = r.remove(KnownInstitutions.PSB_ACADEMY_ID)
        assertNull(r.find(KnownInstitutions.PSB_ACADEMY_ID))
        assertNull(r.activeId) // the student chooses again; nothing is switched silently
        assertNull(r.sharedSessionOwner)
        assertNotNull(r.find(idA))
        assertEquals(r, r.remove("i-ffffffffffffffff"))
    }

    @Test
    fun signInHostsAreApprovedPerInstitutionAndBounded() {
        var r = withPsb().other("Northwind", "learn.northwind.test", idA).registry
        r = r.approveSignInHost(idA, "sso.northwind.test")
        assertTrue("sso.northwind.test" in r.find(idA)!!.signInHosts)
        // Never added to another institution, never to a tested profile.
        assertFalse("sso.northwind.test" in r.find(KnownInstitutions.PSB_ACADEMY_ID)!!.signInHosts)
        assertEquals(r, r.approveSignInHost(KnownInstitutions.PSB_ACADEMY_ID, "sso.northwind.test"))
        repeat(30) { r = r.approveSignInHost(idA, "idp$it.northwind.test") }
        assertEquals(SignInHosts.MAX_APPROVED, (r.find(idA)!!.signInHosts - SignInHosts.MICROSOFT).size)
        r = r.resetSignInHosts(idA)
        assertEquals(SignInHosts.MICROSOFT, r.find(idA)!!.signInHosts)
    }

    @Test
    fun verificationRecordsThePlatformOnce() {
        var r = withPsb().other("Northwind", "learn.northwind.test", idA).registry
        r = r.recordVerified(idA, LearnPlatform.ORIGINAL, 50)
        assertEquals(LearnPlatform.ORIGINAL, r.find(idA)!!.platform)
        assertEquals(50L, r.find(idA)!!.verifiedAt)
        r = r.recordVerified(idA, LearnPlatform.ULTRA, 60)
        assertEquals(LearnPlatform.ORIGINAL, r.find(idA)!!.platform)
        assertEquals(50L, r.find(idA)!!.verifiedAt)
    }

    @Test
    fun theRegistrySurvivesEncoding() {
        var r = withPsb().other("Northwind", "learn.northwind.test/webapps/login/", idA).registry
        r = r.approveSignInHost(idA, "sso.northwind.test").recordVerified(idA, LearnPlatform.ULTRA, 9)
            .copy(sharedSessionOwner = idA, pendingProfileDeletions = setOf("lectra-$idB"), migratedFrom = InstitutionMigration.FROM_SINGLE_INSTITUTION)
        assertEquals(r, InstitutionRegistryCodec.decode(InstitutionRegistryCodec.encode(r)))
        assertNull(InstitutionRegistryCodec.decode(java.util.Properties()))
    }

    @Test
    fun aTamperedRegistryEntryIsDropped() {
        val p = InstitutionRegistryCodec.encode(withPsb().other("Northwind", "learn.northwind.test", idA).registry)
        // A forged "tested" flag on another host, an unsafe host, a bad ID, an unsafe path, a bad sign-in host.
        val forged = p.clone() as java.util.Properties
        forged["i.1.known"] = KnownInstitutions.PSB_ACADEMY_ID
        assertEquals(1, InstitutionRegistryCodec.decode(forged)!!.institutions.size)
        listOf(
            "i.1.host" to "192.168.0.1",
            "i.1.host" to "evil.test:8443",
            "i.1.id" to "../../etc",
            "i.1.path" to "/a/../b",
        ).forEach { (key, value) ->
            val t = p.clone() as java.util.Properties
            t[key] = value
            assertEquals("$key=$value", 1, InstitutionRegistryCodec.decode(t)!!.institutions.size)
        }
        val badSignIn = p.clone() as java.util.Properties
        badSignIn["i.1.signIn"] = "au.bbcollab.com,10.0.0.1,sso.northwind.test"
        assertEquals(setOf("sso.northwind.test"), InstitutionRegistryCodec.decode(badSignIn)!!.find(idA)!!.signInHosts)
        // The active ID must exist.
        val badActive = p.clone() as java.util.Properties
        badActive["active"] = "i-ffffffffffffffff"
        assertNull(InstitutionRegistryCodec.decode(badActive)!!.activeId)
    }

    @Test
    fun newIdsAreWellFormedAndDistinct() {
        val random = java.security.SecureRandom()
        val ids = (1..200).map { InstitutionIds.create(random) }
        assertTrue(ids.all { it.matches(Regex("i-[0-9a-f]{16}")) && InstitutionIds.isValid(it) })
        assertEquals(ids.size, ids.toSet().size)
        assertFalse(InstitutionIds.isValid("../x"))
        assertFalse(InstitutionIds.isValid(null))
    }
}
