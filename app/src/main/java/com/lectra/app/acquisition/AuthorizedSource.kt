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
 * (later part of the Phase 10 institution profiles). Exact hosts only.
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
        /** PSB Academy: no institution-published direct recording file has been observed yet, so no host is allowed. */
        val PSB_ACADEMY = InstitutionDownloadProfile("psb-academy", emptySet())
    }
}

object DownloadHosts {
    /** Recording CDN of Collaborate (Australia), observed on 28 November 2026 (docs/PHASE_7.md §7.4). */
    const val COLLABORATE_AU_CDN = "ultra-au-prod-sms.cloudfront.cdn.bbcollab.com"

    /**
     * Collaborate's official download action: its own hosts, its recording
     * CDN, and CloudFront distributions the offered link may redirect to.
     * These hosts are only ever reached with a URL from that action
     * ([CollaborateOffer]); the CDN also serves playback, which is never used.
     */
    val COLLABORATE_DOWNLOAD = DownloadHostPolicy(
        exactHosts = setOf("au.bbcollab.com", "au-lti.bbcollab.com", COLLABORATE_AU_CDN),
        suffixes = setOf(".cloudfront.net"),
    )

    /** The player's recording media: Collaborate's recording CDN only, nothing else. */
    val COLLABORATE_PLAYER_MEDIA = DownloadHostPolicy(exactHosts = setOf(COLLABORATE_AU_CDN))

    fun forRoute(route: DownloadRoute, institution: InstitutionDownloadProfile = InstitutionDownloadProfile.PSB_ACADEMY): DownloadHostPolicy =
        when (route) {
            DownloadRoute.PROVIDER_DOWNLOAD_ACTION -> COLLABORATE_DOWNLOAD
            DownloadRoute.INSTITUTION_PUBLISHED_FILE -> institution.policy
            DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK -> COLLABORATE_PLAYER_MEDIA
        }

    /** A plain MP4 on Collaborate's recording CDN: the only player media the institution route accepts. */
    fun isPlayerMp4(src: String): Boolean =
        COLLABORATE_PLAYER_MEDIA.allows(src) && runCatching { URI(src).path.orEmpty().lowercase().endsWith(".mp4") }.getOrDefault(false)

    /** Hosts whose files follow a provider's own download setting (Collaborate, any region). */
    fun isProviderControlled(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return h == "bbcollab.com" || h.endsWith(".bbcollab.com")
    }
}
