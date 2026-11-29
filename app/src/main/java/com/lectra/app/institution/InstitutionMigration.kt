package com.lectra.app.institution

/**
 * Migration of an install made before multi-institution support. Such an
 * install could only use PSB Academy, so its data becomes PSB Academy's:
 *
 * - WebView session: PSB Academy keeps the WebView's Default profile, where
 *   the earlier builds stored it ([WebProfileNames]); no new sign-in is needed.
 * - Catalog cache: `files/catalog/` moves to PSB Academy's own folder.
 * - Jobs: a Blackboard job without an institution is PSB Academy's
 *   ([LegacyJobs]); job files are not rewritten.
 * - Personal-revision confirmations: already stored under PSB Academy's ID.
 * - Google accounts and folders, the Responsible Use Agreement and the
 *   preferences are not institution data and are untouched.
 *
 * Pure decisions here (unit-tested); [InstitutionManager] does the file work.
 */
object InstitutionMigration {
    const val FROM_SINGLE_INSTITUTION = "single-institution-phase-7"

    /** What the earlier install left on the phone. */
    data class Evidence(
        val catalog: Boolean = false,
        val jobs: Boolean = false,
        val personalUse: Boolean = false,
        val webViewData: Boolean = false,
    ) {
        val any: Boolean get() = catalog || jobs || personalUse || webViewData
    }

    /**
     * The registry to start with when none is stored: PSB Academy, active,
     * for an earlier install; an empty registry (the student chooses) for a
     * new install.
     */
    fun initialRegistry(evidence: Evidence, now: Long): InstitutionRegistry {
        if (!evidence.any) return InstitutionRegistry()
        val psb = KnownInstitutions.PSB_ACADEMY.create(now)
        return InstitutionRegistry(
            institutions = listOf(psb),
            activeId = psb.id,
            sharedSessionOwner = psb.id,
            migratedFrom = FROM_SINGLE_INSTITUTION,
        )
    }
}

/** Jobs written before multi-institution support carry no institution: a Blackboard one is PSB Academy's. */
object LegacyJobs {
    fun institutionOf(storedInstitution: String?, isBlackboardJob: Boolean): String? =
        storedInstitution?.takeIf(InstitutionIds::isValid) ?: if (isBlackboardJob) KnownInstitutions.PSB_ACADEMY_ID else null
}
