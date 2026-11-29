package com.lectra.app.institution

/**
 * A Blackboard institution the student signs in to (multi-institution support).
 *
 * Every Blackboard-dependent part of Lectra (navigation allowlist, WebView
 * session, catalog cache, jobs, acquisition rules) is resolved from the
 * institution it belongs to; nothing is tied to one institution in code.
 * Pure Kotlin so it is unit-tested on the JVM.
 *
 * An institution holds configuration only: never a cookie, token, password or
 * URL query.
 */
data class Institution(
    /** Stable ID: a tested institution's own ID ([KnownInstitutions]) or `i-` and 16 hex characters. */
    val id: String,
    /** Name shown to the student (bounded, plain text). */
    val name: String,
    /** Blackboard Learn host, exact (lowercase, no port, no user info). */
    val learnHost: String,
    /** Stable path of the sign-in or home page on [learnHost]; never a query string. */
    val entryPath: String = "/",
    /** ID of the tested profile this institution was created from, or null for an institution the student added. */
    val knownProfile: String? = null,
    /** Top-level sign-in hosts (exact): the reviewed set of the profile plus hosts the student approved for this institution. */
    val signInHosts: Set<String> = emptySet(),
    /** Collaborate regions this institution's Learn may open ([CollaborateRegions]). */
    val collaborateRegions: Set<String> = emptySet(),
    /** Blackboard Learn experience, detected from the first authenticated page. */
    val platform: LearnPlatform = LearnPlatform.UNKNOWN,
    val createdAt: Long = 0,
    /** First time an authenticated Blackboard page of this institution was seen in Lectra. */
    val verifiedAt: Long? = null,
) {
    /** Tested by the project on real recordings; anything else is "Not tested". */
    val tested: Boolean get() = knownProfile != null && KnownInstitutions.byId(knownProfile)?.tested == true

    val homeUrl: String get() = "https://$learnHost$entryPath"

    val regions: List<CollaborateRegion> get() = collaborateRegions.mapNotNull(CollaborateRegions::byCode)

    /** Hosts the student may paste links of (Learn, and Collaborate's player). */
    val linkHosts: LinkHosts get() = LinkHosts(learnHost, regions.map { it.playerHost }.toSet())
}

/** Hosts accepted in a pasted or shared lecture link for one institution. */
data class LinkHosts(val learnHost: String, val collaborateHosts: Set<String>)

/** Blackboard Learn has two experiences with different page routes. */
enum class LearnPlatform {
    /** Learn Ultra: `/ultra/...` routes. Tested (PSB Academy). */
    ULTRA,

    /** Learn Original: `/webapps/...` routes. Designed for: session detection only, no catalog yet. */
    ORIGINAL,

    /** Not observed yet: both route families are accepted as evidence, then recorded. */
    UNKNOWN,
}

/**
 * A Collaborate region (its hosts follow one naming scheme). Only regions
 * observed on real recordings are registered: an institution whose
 * Collaborate runs elsewhere has its Collaborate pages blocked until the
 * region is confirmed and reviewed.
 */
data class CollaborateRegion(val code: String, val tested: Boolean) {
    val playerHost: String get() = "$code.bbcollab.com"
    val ltiHost: String get() = "$code-lti.bbcollab.com"

    /** Collaborate's recording CDN for the region (observed for `au` on 28 November 2026). */
    val mediaCdnHost: String get() = "ultra-$code-prod-sms.cloudfront.cdn.bbcollab.com"
}

object CollaborateRegions {
    /** Asia-Pacific, observed with PSB Academy (docs/PHASE_3.md, PHASE_7.md §7.4). */
    val AU = CollaborateRegion("au", tested = true)

    private val all = listOf(AU)

    fun byCode(code: String): CollaborateRegion? = all.firstOrNull { it.code == code }

    /** Regions a new institution may use: every registered region. */
    val defaultCodes: Set<String> get() = all.map { it.code }.toSet()
}

/** Reviewed sign-in hosts of identity providers, added to a profile as a set. */
object SignInHosts {
    /**
     * Microsoft Entra ID hosts observed in the PSB Academy sign-in flow
     * (Phase 2). Exact hosts only; new ones are added after review.
     */
    val MICROSOFT = setOf(
        "login.microsoftonline.com",
        "login.microsoft.com",
        "device.login.microsoftonline.com",
        "login.live.com",
        "account.live.com",
    )

    /** At most this many hosts the student approved, per institution. */
    const val MAX_APPROVED = 12
}

/**
 * A profile the project tested on real recordings, with its reviewed hosts.
 * Only these are announced as tested. Adding one needs real tests and the
 * owner's approval (docs/MULTI_INSTITUTION.md).
 */
data class KnownInstitution(
    val id: String,
    val name: String,
    val learnHost: String,
    val signInHosts: Set<String>,
    val collaborateRegions: Set<String>,
    val platform: LearnPlatform,
    val tested: Boolean,
) {
    fun create(now: Long): Institution = Institution(
        id = id,
        name = name,
        learnHost = learnHost,
        knownProfile = id,
        signInHosts = signInHosts,
        collaborateRegions = collaborateRegions,
        platform = platform,
        createdAt = now,
    )
}

object KnownInstitutions {
    const val PSB_ACADEMY_ID = "psb-academy"

    /** PSB Academy (Coventry University programmes), Singapore: the reference institution. */
    val PSB_ACADEMY = KnownInstitution(
        id = PSB_ACADEMY_ID,
        name = "PSB Academy",
        learnHost = "psbacademyedu.blackboard.com",
        signInHosts = SignInHosts.MICROSOFT,
        collaborateRegions = setOf(CollaborateRegions.AU.code),
        platform = LearnPlatform.ULTRA,
        tested = true,
    )

    val all: List<KnownInstitution> = listOf(PSB_ACADEMY)

    fun byId(id: String?): KnownInstitution? = all.firstOrNull { it.id == id }

    fun byHost(host: String?): KnownInstitution? = all.firstOrNull { it.learnHost.equals(host, ignoreCase = true) }
}
