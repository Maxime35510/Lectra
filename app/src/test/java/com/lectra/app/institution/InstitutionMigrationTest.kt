package com.lectra.app.institution

import com.lectra.app.work.JobRecordCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

/** Migration of a single-institution (PSB Academy) install. Synthetic job files only. */
class InstitutionMigrationTest {
    @Test
    fun anEarlierInstallBecomesPsbAcademyActive() {
        listOf(
            InstitutionMigration.Evidence(catalog = true),
            InstitutionMigration.Evidence(jobs = true),
            InstitutionMigration.Evidence(personalUse = true),
            InstitutionMigration.Evidence(webViewData = true),
        ).forEach { evidence ->
            val r = InstitutionMigration.initialRegistry(evidence, now = 5)
            assertEquals(KnownInstitutions.PSB_ACADEMY_ID, r.activeId)
            assertEquals(1, r.institutions.size)
            assertTrue(r.active!!.tested)
            // The session saved by earlier builds is in the WebView's Default profile: kept.
            assertEquals(WebProfileNames.DEFAULT, WebProfileNames.forInstitution(r.active!!))
            assertEquals(KnownInstitutions.PSB_ACADEMY_ID, r.sharedSessionOwner)
            assertEquals(InstitutionMigration.FROM_SINGLE_INSTITUTION, r.migratedFrom)
        }
    }

    @Test
    fun aNewInstallStartsWithoutInstitution() {
        val r = InstitutionMigration.initialRegistry(InstitutionMigration.Evidence(), now = 5)
        assertTrue(r.institutions.isEmpty())
        assertNull(r.activeId)
        assertNull(r.migratedFrom)
    }

    private fun legacyJob(vararg extra: Pair<String, String>) = Properties().apply {
        this["version"] = "1"
        this["id"] = "00000000-0000-0000-0000-000000000001"
        this["title"] = "Synthetic lecture"
        this["sourceUri"] = "content://synthetic/1"
        this["outputs"] = "TRANSCRIPT_TXT"
        this["status"] = "COMPLETED"
        extra.forEach { (k, v) -> this[k] = v }
    }

    @Test
    fun aBlackboardJobOfAnEarlierBuildBelongsToPsbAcademy() {
        val job = JobRecordCodec.decode(legacyJob("accountKey" to "0123456789abcdef", "recordingId" to "a".repeat(32), "courseId" to "_1_1"))!!
        assertEquals(KnownInstitutions.PSB_ACADEMY_ID, job.institutionId)
        // History, outputs and identity are untouched by the migration.
        assertEquals("0123456789abcdef", job.accountKey)
        assertEquals("Synthetic lecture", job.title)
    }

    @Test
    fun aLocalFileJobHasNoInstitution() {
        assertNull(JobRecordCodec.decode(legacyJob())!!.institutionId)
    }

    @Test
    fun aNewJobKeepsItsOwnInstitution() {
        val job = JobRecordCodec.decode(legacyJob("institutionId" to "i-00000000000000aa", "recordingId" to "a".repeat(32)))!!
        assertEquals("i-00000000000000aa", job.institutionId)
        // A corrupted institution value never becomes a path or another institution.
        assertEquals(KnownInstitutions.PSB_ACADEMY_ID, JobRecordCodec.decode(legacyJob("institutionId" to "../x", "recordingId" to "a".repeat(32)))!!.institutionId)
    }
}
