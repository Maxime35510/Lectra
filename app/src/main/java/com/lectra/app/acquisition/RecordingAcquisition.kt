package com.lectra.app.acquisition

import android.content.Context
import android.os.StatFs
import androidx.core.net.toUri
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

    fun provider(context: Context, courseId: String, recordingId: String): RecordingProvider =
        simulated(context)?.takeIf { it.owns(courseId) }?.provider(recordingId)
            ?: CollaborateProvider(context.applicationContext, courseId, recordingId)
}

private class CollaborateProvider(private val context: Context, private val courseId: String, private val recordingId: String) : RecordingProvider {
    override val discovery = SourceDiscovery { kind -> CollaborateOffer.request(context, courseId, recordingId, kind) }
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
        val provider = AcquisitionEnvironment.provider(app, courseId, recordingId)
        // Route of the source being downloaded; every hop is checked against its hosts.
        var route: DownloadRoute? = null
        val downloader = ResumableDownloader(
            transport = provider.transport { url -> route?.let { DownloadHosts.forRoute(it).allows(url) } == true },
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
                when (val result = provider.discovery.discover(kind)) {
                    is DiscoveryResult.Found -> {
                        route = result.source.route
                        AcquisitionLog.found(result.source)
                        result.source.url
                    }
                    DiscoveryResult.Denied -> throw AcquisitionException(
                        AcquisitionException.Reason.NOT_ALLOWED,
                        if (captions) "Collaborate does not offer the captions of this recording for download."
                        else "Collaborate no longer allows this recording to be downloaded.",
                    )
                    DiscoveryResult.SignedOut -> throw AcquisitionException(
                        AcquisitionException.Reason.SIGNED_OUT,
                        "Your Blackboard session expired. Sign in again from Courses, then retry.",
                    )
                    DiscoveryResult.NoAnswer -> throw AcquisitionException(
                        AcquisitionException.Reason.PROVIDER,
                        "Collaborate did not show its download option. Check your connection, then retry.",
                    )
                }
            },
            expectMedia = !captions,
            onProgress = onProgress,
        )
        // Debug builds with the simulated provider only: byte-for-byte check against the synthetic source.
        AcquisitionEnvironment.simulated(app)?.takeIf { it.owns(courseId) }?.verifyDownload(target)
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
