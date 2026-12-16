package com.lectra.app.acquisition

import android.content.Context
import android.os.StatFs
import androidx.core.net.toUri
import com.lectra.app.catalog.AccountKey
import com.lectra.app.catalog.OffscreenModuleRead
import com.lectra.app.media.MediaProbe
import com.lectra.app.model.BlackboardCourse
import com.lectra.app.model.BlackboardRecording
import com.lectra.app.storage.SharedImports
import com.lectra.app.work.JobRecord
import com.lectra.app.work.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Where a recording comes from: Collaborate itself, or (debug builds only) a
 * simulated provider. Discovery and download stay separate: [discovery] finds
 * an authorized source; [transport] only fetches bytes, and only from hosts
 * that the source's route allows.
 */
interface RecordingProvider {
    val discovery: SourceDiscovery

    /** Transport that checks every hop with [isAllowed]. */
    fun transport(isAllowed: (String) -> Boolean): DownloadTransport
}

/**
 * Debug builds only, and only while a developer switched it on over ADB: a
 * fictitious course and recording served from a synthetic file, to exercise
 * the whole acquisition flow (progress, ETA, cancel, resume, expired links)
 * without any real course. Release builds compile a stub that returns null.
 */
interface SimulatedCollaborate {
    fun owns(courseId: String): Boolean
    fun provider(recordingId: String): RecordingProvider
    fun catalog(context: Context): Pair<BlackboardCourse, List<BlackboardRecording>>

    /** Test evidence: compares the downloaded file with the synthetic source (size and SHA-256) and logs the result. */
    fun verifyDownload(file: File)
}

object AcquisitionEnvironment {
    fun simulated(context: Context): SimulatedCollaborate? = DebugAcquisitionHooks.simulated(context.applicationContext)
}

/** Collaborate: its own download action, or (institution route) its player's media in the student's session. */
private class CollaborateProvider(
    private val context: Context,
    private val institution: com.lectra.app.institution.Institution,
    private val courseId: String,
    private val recordingId: String,
    private val route: DownloadRoute,
) : RecordingProvider {
    override val discovery = SourceDiscovery { kind ->
        when (route) {
            DownloadRoute.PROVIDER_DOWNLOAD_ACTION -> CollaborateOffer.request(context, institution, courseId, recordingId, kind)
            DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK -> CollaboratePlayerSource.request(context, institution, courseId, recordingId)
            // No discovery exists for institution-published files yet.
            DownloadRoute.INSTITUTION_PUBLISHED_FILE -> DiscoveryResult.NoAnswer
        }
    }

    override fun transport(isAllowed: (String) -> Boolean): DownloadTransport = HttpDownloadTransport(isAllowed)
}

/** Result of the acquisition stage of a job. */
class AcquiredSource(val file: File, val durationUs: Long?)

/**
 * Acquisition stage of a Blackboard job, run by the processing service:
 * discovers an authorized source ([SourceDiscovery]), then downloads it with
 * [ResumableDownloader] into the job's private staging folder
 * (`files/imports/<job>/`), then checks the file. The partial download stays
 * there while the job can resume; it is deleted with the job.
 */
object RecordingAcquisition {
    suspend fun run(
        context: Context,
        job: JobRecord,
        transferAllowed: () -> Boolean,
        onOffer: () -> Unit,
        onProgress: (done: Long, total: Long?) -> Unit,
    ): AcquiredSource {
        val app = context.applicationContext
        val uri = job.sourceUri.toUri()
        if (!SharedImports.isPrivateCopy(app, uri)) throw AcquisitionException(AcquisitionException.Reason.STORAGE, "This job has no private download location.")
        val target = File(uri.path!!)
        val courseId = job.courseId ?: throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "This job has no Blackboard module.")
        val recordingId = job.recordingId ?: throw AcquisitionException(AcquisitionException.Reason.PROVIDER, "This job has no Blackboard recording.")
        val captions = job.sourceKind == SourceKind.SUBTITLES
        val kind = if (captions) OfferKind.CAPTIONS else OfferKind.RECORDING
        val jobRoute = job.acquisitionRoute ?: DownloadRoute.PROVIDER_DOWNLOAD_ACTION
        // The job's own institution (never the active one): its session, hosts and rules.
        val institution = institutionOf(app, job)
        if (jobRoute == DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK) checkInstitutionRoute(app, institution, job, courseId, recordingId)
        val simulated = AcquisitionEnvironment.simulated(app)?.takeIf { it.owns(courseId) }
        val provider = simulated?.provider(recordingId) ?: CollaborateProvider(app, institution, courseId, recordingId, jobRoute)
        // Route of the source being downloaded; every hop is checked against its hosts.
        var route: DownloadRoute? = null
        val downloader = ResumableDownloader(
            transport = provider.transport { url -> route?.let { DownloadHosts.forRoute(it, institution).allows(url) } == true },
            environment = DownloadEnvironment(
                freeBytes = { runCatching { StatFs(SharedImports.dir(app).apply { mkdirs() }.absolutePath).availableBytes }.getOrDefault(0L) },
                transferAllowed = transferAllowed,
            ),
            maxBytes = if (captions) AcquisitionRules.MAX_CAPTION_BYTES else ResumableDownloader.MAX_BYTES,
            reserveBytes = if (captions) 0 else ResumableDownloader.RESERVE_BYTES,
        )
        downloader.download(
            target = target,
            offer = {
                onOffer()
                val account = job.accountKey?.takeIf(AccountKey::isKnown)
                if (simulated == null && account != null && !OffscreenModuleRead.verify(app, institution, account)) {
                    throw AcquisitionException(
                        AcquisitionException.Reason.SIGNED_OUT,
                        "Lectra could not verify the Blackboard account that queued this recording. Sign in to that account from Courses, then retry.",
                    )
                }
                when (val result = provider.discovery.discover(kind)) {
                    is DiscoveryResult.Found -> {
                        route = result.source.route
                        AcquisitionLog.found(result.source)
                        result.source.url
                    }
                    DiscoveryResult.Denied -> throw AcquisitionException(
                        AcquisitionException.Reason.NOT_ALLOWED,
                        if (captions) "Collaborate does not offer the captions of this recording for download."
                        else "Collaborate's download option is now off for this recording.",
                    )
                    DiscoveryResult.SignedOut -> throw AcquisitionException(
                        AcquisitionException.Reason.SIGNED_OUT,
                        "Your Blackboard session expired. Sign in again from Courses, then retry.",
                    )
                    is DiscoveryResult.Refused -> throw AcquisitionException(AcquisitionException.Reason.NOT_ALLOWED, result.message)
                    DiscoveryResult.NoAnswer -> throw AcquisitionException(
                        AcquisitionException.Reason.PROVIDER,
                        if (jobRoute == DownloadRoute.INSTITUTION_AUTHORIZED_PLAYBACK) {
                            "Collaborate's player did not open this recording in time. Check your connection, then retry."
                        } else {
                            "Collaborate did not show its download option. Check your connection, then retry."
                        },
                    )
                }
            },
            expectMedia = !captions,
            onProgress = onProgress,
        )
        // Debug builds with the simulated provider only: byte-for-byte check against the synthetic source.
        simulated?.verifyDownload(target)
        if (captions) return AcquiredSource(target, null)
        val probe = withContext(Dispatchers.IO) { runCatching { MediaProbe.probe(app, target.toUri()) }.getOrNull() }
        val durationUs = probe?.durationUs ?: 0L
        if (probe == null || !AcquisitionRules.durationMatches(job.durationUs.takeIf { it > 0 }?.div(1000), durationUs / 1000)) {
            // Not the expected recording (or unreadable): never process or keep it.
            target.delete()
            throw AcquisitionException(AcquisitionException.Reason.INVALID_FILE, "The downloaded file does not match this recording.")
        }
        return AcquiredSource(target, durationUs)
    }

    /**
     * The institution route needs, when the job runs as when it was created:
     * the institution's policy, the module confirmation and the accepted
     * personal-use conditions (withdrawn in Settings: the job stops here).
     */
    private fun checkInstitutionRoute(
        context: Context,
        institution: com.lectra.app.institution.Institution,
        job: JobRecord,
        courseId: String,
        recordingId: String,
    ) {
        val policy = InstitutionPolicies.forInstitution(institution)
        val access = PersonalUseStore.access(context, policy, job.accountKey)
        val recording = com.lectra.app.model.BlackboardRecording(
            id = recordingId, courseId = courseId, courseName = job.courseName.orEmpty(), title = job.title, date = "", duration = "",
            captions = com.lectra.app.model.Availability.UNKNOWN, authorizedDownload = com.lectra.app.model.Availability.UNAVAILABLE, sourcePath = "",
        )
        val eligibility = AcquisitionEligibility.of(recording, access)
        if (eligibility != Eligibility.INSTITUTION) {
            throw AcquisitionException(AcquisitionException.Reason.NOT_ALLOWED, AcquisitionEligibility.explanation(eligibility, policy))
        }
    }

    /**
     * The institution a Blackboard job belongs to. A job whose institution was
     * removed, or whose session is not on the phone because the WebView keeps
     * a single shared session (another institution is signed in), stops here.
     */
    private suspend fun institutionOf(context: Context, job: JobRecord): com.lectra.app.institution.Institution {
        val registry = com.lectra.app.institution.InstitutionManager.ensureLoaded(context)
        val institution = registry.find(job.institutionId) ?: throw AcquisitionException(
            AcquisitionException.Reason.NOT_ALLOWED,
            "The institution of this recording was removed from Lectra. Add it again in Settings, then retry.",
        )
        val shared = withContext(Dispatchers.Main) { com.lectra.app.web.WebSessions.mode() } == com.lectra.app.web.WebSessions.Mode.SHARED
        if (shared && registry.sharedSessionOwner != institution.id) {
            throw AcquisitionException(
                AcquisitionException.Reason.SIGNED_OUT,
                "Switch to ${institution.name} in Settings and sign in, then retry.",
            )
        }
        return institution
    }

    /** True when [job] has a resumable partial download on the phone. */
    fun hasPartial(job: JobRecord): Boolean = runCatching {
        job.awaitingAcquisition && ResumableDownloader.hasPartial(File(java.net.URI(job.sourceUri).path).parentFile!!)
    }.getOrDefault(false)
}

/** Debug builds only: which route an authorized source came from. Never a URL, host or token. */
private object AcquisitionLog {
    fun found(source: AuthorizedSource) {
        if (com.lectra.app.BuildConfig.DEBUG) android.util.Log.i("LectraAcquisition", "authorized source found: route ${source.route}")
    }
}
