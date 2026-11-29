package com.lectra.app.acquisition

import java.net.URI

/*
 * Acquisition has two separate steps (Phase 7.5):
 *
 * 1. Discovery ([SourceDiscovery]) finds a source that an authority explicitly
 *    offers for download, in the student's own session. Only a discovery
 *    creates an [AuthorizedSource], and it always names its [DownloadRoute].
 * 2. Download ([ResumableDownloader] over [HttpDownloadTransport]) fetches the
 *    bytes. Every hop, redirects included, must be allowed by the host policy
 *    of that source's route ([DownloadHosts.forRoute]).
 *
 * Technical availability is never a route: a signed CDN URL seen in DevTools
 * or a link copied from another tool is not an authorized source, even on an
 * allowed host. The player's media becomes a source only through
 * [DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK], under the institution's
 * written authorization (Phase 7.6).
 */

/**
 * Why Lectra may download a source. Every authorized source has exactly one.
 * Technical availability alone is never a route.
 */
enum class DownloadRoute {
    /**
     * The provider's own download action: Collaborate's *Download recording*,
     * which exists only when the recording's `canDownload` flag (the
     * instructor's *Allow recording downloads*) is true.
     */
    PROVIDER_DOWNLOAD_ACTION,

    /**
     * A direct file that the institution itself publishes for download (for
     * example a lecture file in a course, or an official direct MP4 link),
     * allowed by that institution's [InstitutionDownloadProfile]. No discovery
     * implements it yet: it needs real evidence of such a source first.
     */
    INSTITUTION_PUBLISHED_FILE,

    /**
     * The institution's own written authorization for personal revision
     * ([PersonalUsePolicy], PSB Academy only), when the provider's download
     * option is off. The source is the media address that Collaborate's own
     * player receives for that recording, discovered live in the student's
     * signed-in session ([CollaboratePlayerSource]); every confirmation of
     * [AcquisitionEligibility] must be in place. Never for encrypted (DRM) or
     * segmented media.
     */
    INSTITUTION_AUTHORIZED_PLAYBACK,
}

/** A source found by an authorized discovery. The URL stays in memory only: never logged, saved or shown. */
class AuthorizedSource(val url: String, val route: DownloadRoute) {
    override fun toString() = "AuthorizedSource($route)"
}

/** What a discovery answered. */
sealed interface DiscoveryResult {
    class Found(val source: AuthorizedSource) : DiscoveryResult {
        override fun toString() = "Found(${source.route})"
    }

    /** The authority does not offer this file for download (for Collaborate: `canDownload` is not true). */
    data object Denied : DiscoveryResult

    /** Blackboard asked the student to sign in again. */
    data object SignedOut : DiscoveryResult

    /** The page or the action did not appear in time. */
    data object NoAnswer : DiscoveryResult

    /** A specific restriction applies (DRM, segmented media, a restricted recording, a missing confirmation). */
    class Refused(val message: String) : DiscoveryResult {
        override fun toString() = "Refused"
    }
}

/** Finds a fresh authorized source for one recording (first start, resume, expired link). */
fun interface SourceDiscovery {
    suspend fun discover(kind: OfferKind): DiscoveryResult
}

/**
 * Hosts a download may come from: exact host names, plus optional suffixes
 * (".example.net" matches "a.example.net", never "example.net" or
 * "a.example.net.evil.test"). HTTPS on the default port only, no user info.
 */
class DownloadHostPolicy(exactHosts: Set<String>, suffixes: Set<String> = emptySet()) {
    private val exact = exactHosts.map { it.lowercase() }.toSet()
    private val suffixes = suffixes.map { it.lowercase() }.toSet()

    init {
        require(this.suffixes.all { it.startsWith(".") && it.count { c -> c == '.' } >= 2 }) { "A suffix must cover a registrable domain, like .example.net" }
    }

    fun allows(url: String): Boolean = runCatching {
        val uri = URI(url)
        val host = uri.host?.lowercase() ?: return false
        uri.scheme.equals("https", true) && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            (host in exact || suffixes.any { host.endsWith(it) && host.length > it.length })
    }.getOrDefault(false)

    companion object {
        val NONE = DownloadHostPolicy(emptySet())
    }
}

/**
 * The download hosts of one institution, for [DownloadRoute.INSTITUTION_PUBLISHED_FILE]
 * (part of the institution profile). Exact hosts only.
 *
 * Collaborate hosts can never be listed: the download permission of a
 * Collaborate recording belongs to Collaborate's own setting (`canDownload`),
 * so an institution route must not become a way around it.
 */
class InstitutionDownloadProfile(val institutionId: String, hosts: Set<String>) {
    init {
        require(hosts.none(DownloadHosts::isProviderControlled)) { "Collaborate hosts follow Collaborate's own download setting" }
    }

    val policy = DownloadHostPolicy(hosts)

    companion object {
        /**
         * No institution has a confirmed institution-published recording file
         * yet (PSB Academy included), so no host is allowed for any of them.
         */
        fun forInstitution(institution: com.lectra.app.institution.Institution): InstitutionDownloadProfile =
            InstitutionDownloadProfile(institution.id, emptySet())
    }
}

object DownloadHosts {
    /**
     * Collaborate's official download action, in [institution]'s Collaborate
     * regions: the region's own hosts, its recording CDN, and CloudFront
     * distributions the offered link may redirect to. These hosts are only
     * ever reached with a URL from that action ([CollaborateOffer]); the CDN
     * also serves playback, which is never used by this route.
     */
    fun collaborateDownload(institution: com.lectra.app.institution.Institution): DownloadHostPolicy = DownloadHostPolicy(
        exactHosts = institution.regions.flatMap { listOf(it.playerHost, it.ltiHost, it.mediaCdnHost) }.toSet(),
        suffixes = if (institution.regions.isEmpty()) emptySet() else setOf(".cloudfront.net"),
    )

    /**
     * The player's recording media: the recording CDN of [institution]'s
     * Collaborate regions only, and only for an institution whose written
     * authorization ([InstitutionPolicies]) exists; nothing for any other.
     */
    fun collaboratePlayerMedia(institution: com.lectra.app.institution.Institution): DownloadHostPolicy =
        if (InstitutionPolicies.forInstitution(institution) == null) DownloadHostPolicy.NONE
        else DownloadHostPolicy(exactHosts = institution.regions.map { it.mediaCdnHost }.toSet())

    fun forRoute(route: DownloadRoute, institution: com.lectra.app.institution.Institution): DownloadHostPolicy =
        when (route) {
            DownloadRoute.PROVIDER_DOWNLOAD_ACTION -> collaborateDownload(institution)
            DownloadRoute.INSTITUTION_PUBLISHED_FILE -> InstitutionDownloadProfile.forInstitution(institution).policy
            DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK -> collaboratePlayerMedia(institution)
        }

    /** A plain MP4 on [institution]'s Collaborate recording CDN: the only player media the institution route accepts. */
    fun isPlayerMp4(src: String, institution: com.lectra.app.institution.Institution): Boolean =
        collaboratePlayerMedia(institution).allows(src) && runCatching { URI(src).path.orEmpty().lowercase().endsWith(".mp4") }.getOrDefault(false)

    /** Hosts whose files follow a provider's own download setting (Collaborate, any region). */
    fun isProviderControlled(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return h == "bbcollab.com" || h.endsWith(".bbcollab.com")
    }
}
