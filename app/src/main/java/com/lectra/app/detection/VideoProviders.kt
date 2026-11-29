package com.lectra.app.detection

import com.lectra.app.institution.Institution
import com.lectra.app.web.BlackboardWebPolicy
import com.lectra.app.web.CollaborateLaunch

/**
 * Video providers embedded in Blackboard. Each provider gets its own adapter
 * (recognition of its pages, then its own authorized discovery in
 * `acquisition/`). Only Blackboard Collaborate is implemented; the others are
 * declared so the architecture has a place for them, and are shown as not
 * supported: no detection, no host and no download code exist for them until
 * real evidence that a student's courses use them (docs/MULTI_INSTITUTION.md).
 */
enum class ProviderSupport {
    /** Recognition and authorized acquisition implemented (and tested on real recordings for one institution). */
    IMPLEMENTED,

    /** Designed for, not developed: Lectra never claims to support it. */
    PLANNED,
}

data class VideoProviderInfo(val id: String, val name: String, val support: ProviderSupport)

/** One provider's recognition rules, for one institution. */
interface VideoProviderAdapter {
    val info: VideoProviderInfo

    /** True when [url] is a recording player page of this provider for [institution]. Its query (tokens) is never read. */
    fun isPlayerPage(url: String?, institution: Institution): Boolean

    /** The provider's recording ID in a player address, or null. */
    fun recordingId(url: String?, institution: Institution): String?
}

/** Blackboard Collaborate, in the institution's Collaborate regions. */
object CollaborateAdapter : VideoProviderAdapter {
    override val info = VideoProviderInfo("collaborate", "Blackboard Collaborate", ProviderSupport.IMPLEMENTED)

    override fun isPlayerPage(url: String?, institution: Institution): Boolean =
        CollaborateLaunch.isPlayerPage(url, BlackboardWebPolicy(institution))

    override fun recordingId(url: String?, institution: Institution): String? =
        CollaborateLaunch.playerRecordingId(url, BlackboardWebPolicy(institution))
}

object VideoProviders {
    val PANOPTO = VideoProviderInfo("panopto", "Panopto", ProviderSupport.PLANNED)
    val KALTURA = VideoProviderInfo("kaltura", "Kaltura", ProviderSupport.PLANNED)
    val MICROSOFT_STREAM = VideoProviderInfo("microsoft-stream", "Microsoft Stream", ProviderSupport.PLANNED)

    /** Adapters that exist. Planned providers have none on purpose. */
    val adapters: List<VideoProviderAdapter> = listOf(CollaborateAdapter)

    val all: List<VideoProviderInfo> = adapters.map { it.info } + listOf(PANOPTO, KALTURA, MICROSOFT_STREAM)

    /** The adapter whose player page [url] is, for [institution], or null (an unknown or planned provider). */
    fun adapterFor(url: String?, institution: Institution): VideoProviderAdapter? =
        adapters.firstOrNull { it.isPlayerPage(url, institution) }
}
