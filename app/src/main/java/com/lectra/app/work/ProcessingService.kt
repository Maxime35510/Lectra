package com.lectra.app.work

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.lectra.app.acquisition.AcquisitionException
import com.lectra.app.acquisition.RecordingAcquisition
import com.lectra.app.media.MediaException
import com.lectra.app.media.MediaJobSpec
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.MediaOutputFile
import com.lectra.app.media.MediaPipeline
import com.lectra.app.media.MediaProbe
import com.lectra.app.media.SystemInterruption
import com.lectra.app.drive.AuthRequired
import com.lectra.app.drive.DriveAccountsStore
import com.lectra.app.drive.DriveEnvironment
import com.lectra.app.drive.DriveUploader
import com.lectra.app.drive.UploadInterrupted
import com.lectra.app.drive.UploadStop
import com.lectra.app.drive.WaitingForWifi
import com.lectra.app.model.StorageDestination
import com.lectra.app.settings.DataStorePreferencesStore
import com.lectra.app.storage.OutputFolder
import com.lectra.app.transcription.DevicePolicy
import com.lectra.app.transcription.ModelException
import com.lectra.app.transcription.ModelManager
import com.lectra.app.transcription.TranscriptFormat
import com.lectra.app.transcription.TranscriptionSpec
import com.lectra.app.transcription.TranscriptMetadata
import com.lectra.app.storage.SharedImports
import com.lectra.app.transcription.WhisperModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that works through the persistent queue, one job at a
 * time (one CPU-heavy job is enough for any phone): model download, audio
 * preparation, remux, Whisper, publication. Type `mediaProcessing` on
 * Android 15+, `dataSync` before. It runs independently of any screen.
 *
 * Android may still stop it (time limit, low memory, task manager). The
 * running job's checkpoint is then kept and the job is shown as interrupted;
 * queued jobs stay queued.
 */
class ProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private var current: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotified = 0L

    @Volatile
    private var stopRequest: SystemInterruption? = null

    /** The user chose "Start now" although "Process while charging only" is on. */
    @Volatile
    private var ignoreCharging = false

    private val estimator = RateEstimator()
    private var currentStep: Any? = null

    /** Latest state of the running job; published to the screens at most once per second. */
    private var latest = JobState()
    private var lastPublished = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_JOB_ID)
                if (id == null || id == ProcessingJobs.state.value.jobId) current?.cancel(CancellationException(USER_CANCEL))
                if (loop == null) stopSelf()
            }
            ACTION_START -> {
                if (intent.getBooleanExtra(EXTRA_IGNORE_CHARGING, false)) ignoreCharging = true
                start()
            }
            else -> if (loop == null) stopSelf()
        }
        // A restarted service would have no user decision behind it: an
        // interrupted job is resumed by the user instead.
        return START_NOT_STICKY
    }

    private fun start() {
        ProcessingNotifications.createChannels(this)
        val notification = ProcessingNotifications.progress(this, ProcessingJobs.state.value.copy(stage = JobStage.STARTING))
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        try {
            // Platform call (API 29+) with an explicit type declared in the manifest.
            startForeground(ProcessingNotifications.PROGRESS_ID, notification, type)
        } catch (e: Exception) {
            // For example ForegroundServiceStartNotAllowedException or a used-up time quota.
            // Queued jobs stay queued; the user can start them again from Downloads.
            ProcessingJobs.update {
                JobState(outcome = JobOutcome.FAILED, message = "Android did not allow background processing to start (${e.javaClass.simpleName}).")
            }
            stopSelf()
            return
        }
        if (loop != null) return
        stopRequest = null
        acquireWakeLock()
        ProcessingNotifications.cancelFinished(this)
        loop = scope.launch { runQueue() }
    }

    private suspend fun runQueue() {
        val repository = JobRepository.get(applicationContext)
        val preferences = DataStorePreferencesStore(applicationContext)
        val heartbeat = scope.launch {
            while (isActive) {
                InterruptionWatchdog.arm(applicationContext)
                delay(InterruptionWatchdog.HEARTBEAT_MS)
            }
        }
        var waiting = false
        try {
            while (stopRequest == null) {
                val next = JobQueue.next(repository.jobs.value) ?: break
                if (preferences.preferences.first().chargingOnly && !ignoreCharging && !isCharging()) {
                    waiting = true
                    break
                }
                val child = scope.launch { runOne(repository, next) }
                current = child
                child.join()
                current = null
            }
        } finally {
            heartbeat.cancel()
            InterruptionWatchdog.disarm(applicationContext)
            ProcessingJobs.setWaitingForCharger(waiting)
            withContext(NonCancellable + Dispatchers.Main) {
                // A job added while the last one was finishing: keep going.
                val more = stopRequest == null && !waiting && JobQueue.next(repository.jobs.value) != null
                if (more) {
                    loop = scope.launch { runQueue() }
                } else {
                    loop = null
                    ignoreCharging = false
                    releaseWakeLock()
                    ServiceCompat.stopForeground(this@ProcessingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private suspend fun runOne(repository: JobRepository, queued: JobRecord) {
        val pipeline = MediaPipeline(applicationContext)
        val preferences = DataStorePreferencesStore(applicationContext)
        var record = repository.update(queued.id) {
            it.copy(status = JobStatus.RUNNING, startedAt = it.startedAt ?: System.currentTimeMillis(), message = null)
        } ?: return
        val resume = withContext(Dispatchers.IO) { pipeline.checkpoint(record.id) }
        currentStep = null
        latest = JobState(
            jobId = record.id, title = record.title, running = true, stage = JobStage.STARTING,
            startedAtMs = record.startedAt ?: System.currentTimeMillis(), audioTotalMs = record.durationUs / 1000,
            queuedAfter = JobQueue.queued(repository.jobs.value).size,
        )
        ProcessingJobs.update { latest }
        notifyProgress()
        if (record.processed) {
            // Processing already succeeded: only the Google Drive upload is left (no new Whisper run).
            uploadStage(repository, record)
            return
        }
        if (record.awaitingAcquisition) {
            // Phase 7.2: download the recording Blackboard offers before processing it.
            record = acquire(repository, record) ?: return
        }
        setForegroundType(processingType())
        try {
            if (record.folderUri != null) {
                val folder = withContext(Dispatchers.IO) { OutputFolder.state(applicationContext, record.folderUri) }
                if (folder != OutputFolder.State.OK) {
                    throw MediaException(
                        "The folder chosen in Settings is no longer available. Choose it again or use " +
                            "${OutputFolder.DEFAULT_LABEL} in Settings, then retry.",
                    )
                }
            }
            val metadata = TranscriptMetadata(
                title = record.title, module = record.courseName, recorded = record.recordedAt,
                durationMs = record.durationUs.takeIf { it > 0 }?.let { it / 1000 },
            )
            if (record.sourceKind == SourceKind.SUBTITLES) {
                // Captions are converted, not transcribed: no speech model, no audio.
                val results = pipeline.convertSubtitles(record.id, record.sourceUri, record.displayName, metadata, record.folderUri) { f ->
                    publish { it.copy(stage = JobStage.TRANSCRIBING, stageProgress = f, overallProgress = f) }
                }
                afterProcessing(repository, record, results)
                return
            }
            val transcribe = MediaOutput.TRANSCRIPT_TXT in record.outputs
            if (transcribe) downloadModelIfNeeded(record.allowModelDownload, preferences.preferences.first().wifiOnly)
            val probe = withContext(Dispatchers.IO) { runCatching { MediaProbe.probe(applicationContext, record.sourceUri.toUri()) }.getOrNull() }
            val durationUs = probe?.durationUs ?: record.durationUs
            val totalMs = durationUs / 1000
            val speeds = preferences.preferences.first().speeds
            val steps = MediaOutput.entries.filter { it in record.outputs || (transcribe && it == MediaOutput.WHISPER_WAV) }
                .filter { it !in resume?.completed.orEmpty() }
            val spec = MediaJobSpec(
                id = record.id, sourceUri = record.sourceUri, displayName = record.displayName, outputs = record.outputs,
                transcription = if (transcribe) {
                    TranscriptionSpec(
                        DevicePolicy.DEFAULT_MODEL_ID, DevicePolicy.LANGUAGE, TranscriptionSpec.DEFAULT_PROMPT, DevicePolicy.threads(),
                        metadata = metadata.copy(durationMs = durationUs / 1000),
                    )
                } else {
                    null
                },
            )
            val results = pipeline.run(
                spec = spec,
                title = record.title,
                probe = probe,
                durationUs = durationUs,
                resume = resume,
                folderUri = record.folderUri,
                onProgress = { p ->
                    val stage = when (p.output) {
                        MediaOutput.WHISPER_WAV -> JobStage.PREPARING_AUDIO
                        MediaOutput.TRANSCRIPT_TXT -> JobStage.TRANSCRIBING
                        else -> JobStage.COPYING_MEDIA
                    }
                    val stageRemaining = estimate(p.output, p.fraction)
                    val later = steps.drop(steps.indexOf(p.output) + 1).map(::kindOf)
                    publish {
                        it.copy(
                            stage = stage, stageProgress = p.fraction, overallProgress = p.overall,
                            audioDoneMs = if (stage == JobStage.TRANSCRIBING) (totalMs * p.fraction).toLong() else it.audioDoneMs,
                            audioTotalMs = totalMs,
                            stageRemainingMs = stageRemaining,
                            totalRemainingMs = EtaPlanner.globalRemainingMs(stageRemaining, later, totalMs, speeds),
                        )
                    }
                },
                onTranscriptSegment = { segment ->
                    publish { it.copy(liveLines = (it.liveLines + TranscriptFormat.line(segment)).takeLast(LIVE_LINES)) }
                },
                onStepTimed = { output, elapsedMs ->
                    if (elapsedMs > 0 && totalMs > 0) {
                        scope.launch { preferences.update { it.copy(speeds = it.speeds.with(kindOf(output), totalMs.toDouble() / elapsedMs)) } }
                    }
                },
            )
            afterProcessing(repository, record, results)
        } catch (e: SystemInterruption) {
            finish(repository, record, JobOutcome.INTERRUPTED, e.message, emptyList())
        } catch (e: CancellationException) {
            releaseSource(record.sourceUri)
            finish(repository, record, JobOutcome.CANCELLED, null, listOfNotNull(pipeline.lastPartialTranscript))
        } catch (e: MediaException) {
            // The source stays readable so that the user can retry.
            finish(repository, record, JobOutcome.FAILED, e.message, listOfNotNull(pipeline.lastPartialTranscript))
        } catch (e: ModelException) {
            finish(repository, record, JobOutcome.FAILED, e.message, emptyList())
        } catch (e: Exception) {
            finish(repository, record, JobOutcome.FAILED, "Processing failed (${e.javaClass.simpleName}).", listOfNotNull(pipeline.lastPartialTranscript))
        }
    }

    /**
     * Acquisition stage (Phase 7.2): obtains the recording (or its captions)
     * through the provider's own download offer, with resume after a cut.
     * Returns the updated job, or null when the job stopped here (its status
     * and message are then saved).
     */
    private suspend fun acquire(repository: JobRepository, record: JobRecord): JobRecord? {
        setForegroundType(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val preferences = DataStorePreferencesStore(applicationContext).preferences.first()
        val totalMs = record.durationUs / 1000
        val transcribe = MediaOutput.TRANSCRIPT_TXT in record.outputs && record.sourceKind == SourceKind.MEDIA
        val later = MediaOutput.entries.filter { it in record.outputs || (transcribe && it == MediaOutput.WHISPER_WAV) }.map(::kindOf)
        currentStep = null
        publish {
            it.copy(
                stage = JobStage.DOWNLOADING_RECORDING, stageProgress = 0f, overallProgress = 0f,
                stageRemainingMs = null, totalRemainingMs = null, bytesDone = 0, bytesTotal = 0,
            )
        }
        try {
            val acquired = RecordingAcquisition.run(
                context = applicationContext,
                job = record,
                transferAllowed = { !preferences.wifiOnly || !isMeteredNetwork() },
                onOffer = { publish { it.copy(stage = JobStage.DOWNLOADING_RECORDING, stageRemainingMs = null) } },
                onProgress = { done, total ->
                    val fraction = if (total != null && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                    val remaining = if (total != null && total > 0) estimate(StageKind.RECORDING_DOWNLOAD, fraction) else null
                    publish {
                        it.copy(
                            stage = JobStage.DOWNLOADING_RECORDING, stageProgress = fraction, overallProgress = fraction,
                            bytesDone = done, bytesTotal = total ?: 0, stageRemainingMs = remaining,
                            totalRemainingMs = EtaPlanner.globalRemainingMs(remaining, later, totalMs, preferences.speeds),
                        )
                    }
                },
            )
            return withContext(NonCancellable) {
                repository.update(record.id) {
                    it.copy(acquisition = AcquisitionState.DONE, durationUs = acquired.durationUs ?: it.durationUs)
                }
            }
        } catch (e: Throwable) {
            // One NonCancellable block for all cleanup: after a cancellation, any
            // dispatcher switch would otherwise throw again on its way back and
            // skip saving the job's outcome.
            withContext(NonCancellable) {
                when {
                    e is SystemInterruption ->
                        finish(repository, record, JobOutcome.INTERRUPTED, "${e.message} The download continues where it stopped.", emptyList())
                    e is CancellationException -> {
                        // Cancel means stop and clean up: the partial download is deleted; Retry downloads again.
                        withContext(Dispatchers.IO) { SharedImports.delete(applicationContext, record.sourceUri) }
                        finish(repository, record, JobOutcome.CANCELLED, null, emptyList())
                    }
                    e is AcquisitionException && e.reason == AcquisitionException.Reason.WAITING_FOR_WIFI ->
                        waitForWifi(repository, record, e.message)
                    e is AcquisitionException && e.reason == AcquisitionException.Reason.NETWORK ->
                        finish(repository, record, JobOutcome.INTERRUPTED, e.message, emptyList())
                    e is AcquisitionException -> {
                        if (e.reason == AcquisitionException.Reason.INVALID_FILE || e.reason == AcquisitionException.Reason.NOT_ALLOWED) {
                            withContext(Dispatchers.IO) { SharedImports.delete(applicationContext, record.sourceUri) }
                        }
                        finish(repository, record, JobOutcome.FAILED, e.message, emptyList())
                    }
                    e is Exception ->
                        finish(repository, record, JobOutcome.FAILED, "The recording could not be downloaded (${e.javaClass.simpleName}).", emptyList())
                    else -> throw e
                }
            }
        }
        return null
    }

    /** "Wi-Fi only" and a metered network: the job waits; it starts again on Wi-Fi (Downloads) with its partial file. */
    private suspend fun waitForWifi(repository: JobRepository, record: JobRecord, message: String?) = withContext(NonCancellable) {
        repository.update(record.id) { it.copy(status = JobStatus.WAITING_FOR_WIFI, message = message, finishedAt = null) }
        latest = latest.copy(running = false, outcome = JobOutcome.INTERRUPTED, message = message, stageRemainingMs = null, totalRemainingMs = null)
        val final = latest
        ProcessingJobs.update { final }
        notifyFinished()
    }

    /** Processing succeeded: the source is no longer needed; upload to Drive or finish. */
    private suspend fun afterProcessing(repository: JobRepository, record: JobRecord, results: List<MediaOutputFile>) {
        releaseSource(record.sourceUri)
        if (record.privateSource) withContext(Dispatchers.IO) { SharedImports.delete(applicationContext, record.sourceUri) }
        if (record.usesDrive) {
            val refs = results.mapNotNull { r -> r.contentUri?.let { JobOutputRef(r.output, r.fileName, r.sizeBytes, it, r.partial) } }
            val processed = withContext(NonCancellable) {
                repository.update(record.id) { it.copy(processed = true, results = refs, status = JobStatus.UPLOADING) }
            } ?: return
            uploadStage(repository, processed)
            return
        }
        finish(repository, record, JobOutcome.COMPLETED, null, results)
    }

    /**
     * Google Drive stage, separate from processing: the files already exist on
     * the phone. A failure here never re-runs Whisper; Retry starts again here.
     */
    private suspend fun uploadStage(repository: JobRepository, start: JobRecord) {
        val preferences = DataStorePreferencesStore(applicationContext).preferences.first()
        val accounts = DriveAccountsStore.get(applicationContext).state.value
        val account = accounts.find(start.googleAccount)
        if (account == null) {
            endUpload(repository, start.id, JobStatus.AUTH_REQUIRED, "The Google account of this lecture is not connected. Connect it in Settings, then retry.")
            return
        }
        var job = repository.update(start.id) { it.copy(status = JobStatus.UPLOADING, message = null) } ?: return
        setForegroundType(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        currentStep = null
        val uploadTotal = job.results.sumOf { it.sizeBytes }
        val uploadDone = job.results.filter { it.driveVerified }.sumOf { it.sizeBytes }
        publish {
            it.copy(
                stage = JobStage.UPLOADING, stageProgress = 0f, stageRemainingMs = null, totalRemainingMs = null,
                overallProgress = if (uploadTotal > 0) uploadDone.toFloat() / uploadTotal else 0f,
                bytesDone = uploadDone, bytesTotal = uploadTotal,
            )
        }
        try {
            val uploader = DriveUploader(
                account = account,
                tokens = DriveEnvironment.tokens(applicationContext),
                files = DriveEnvironment.localFiles(applicationContext),
                transport = DriveEnvironment.transport(applicationContext),
                wifiOnly = preferences.wifiOnly,
                isMetered = ::isMeteredNetwork,
                saveDefaultRoot = { email, id -> DriveAccountsStore.get(applicationContext).setDefaultFolder(email, id) },
                persist = { j -> withContext(NonCancellable) { repository.update(j.id) { j.copy(status = it.status) } } ?: j },
                onProgress = { sent, total ->
                    val fraction = if (total > 0) sent.toFloat() / total else 1f
                    val remaining = estimate(StageKind.UPLOAD, fraction)
                    publish {
                        it.copy(
                            stage = JobStage.UPLOADING, stageProgress = fraction, overallProgress = fraction,
                            bytesDone = sent, bytesTotal = total, stageRemainingMs = remaining, totalRemainingMs = remaining,
                        )
                    }
                },
            )
            job = uploader.upload(job)
            if (job.destination == StorageDestination.GOOGLE_DRIVE && job.deleteLocalAfterUpload && job.allUploaded) {
                job = deleteLocalCopies(repository, uploader, job)
            }
            withContext(NonCancellable) {
                repository.update(job.id) { job.copy(status = JobStatus.COMPLETED, finishedAt = System.currentTimeMillis(), message = null) }
            }
            latest = latest.copy(
                running = false, outcome = JobOutcome.COMPLETED, message = null, stageRemainingMs = null, totalRemainingMs = null,
                driveFolderLink = job.driveFolderLink, driveReady = true, transcriptOnDrive = job.transcript?.driveVerified == true,
                results = job.results.filter { !it.localDeleted }.map { MediaOutputFile(it.output, it.fileName, it.sizeBytes, contentUri = it.contentUri, partial = it.partial) },
            )
            ProcessingJobs.update { latest }
            notifyFinished()
        } catch (e: SystemInterruption) {
            endUpload(repository, job.id, JobStatus.UPLOAD_INTERRUPTED, "Android stopped the upload. It continues where it stopped.")
        } catch (e: CancellationException) {
            endUpload(repository, job.id, JobStatus.CANCELLED, "Upload cancelled. The files stay on the phone; Retry uploads them.")
        } catch (e: WaitingForWifi) {
            endUpload(repository, job.id, JobStatus.WAITING_FOR_WIFI, e.message)
        } catch (e: AuthRequired) {
            endUpload(repository, job.id, JobStatus.AUTH_REQUIRED, e.message)
        } catch (e: UploadInterrupted) {
            endUpload(repository, job.id, JobStatus.UPLOAD_INTERRUPTED, e.message)
        } catch (e: UploadStop) {
            endUpload(repository, job.id, JobStatus.UPLOAD_FAILED, e.message)
        } catch (e: Exception) {
            endUpload(repository, job.id, JobStatus.UPLOAD_FAILED, "The upload failed (${e.javaClass.simpleName}). The files stay on the phone.")
        }
    }

    /**
     * "Google Drive" only: removes the phone copy of each file Drive confirmed
     * (MD5 and size), after checking the remote file once more. The Drive ID
     * is already saved. Any doubt keeps the local file. Never the original.
     */
    private suspend fun deleteLocalCopies(repository: JobRepository, uploader: DriveUploader, job: JobRecord): JobRecord {
        var current = job
        for (ref in job.results) {
            if (!LocalCopyPolicy.mayDelete(job, ref)) continue
            if (!uploader.stillOnDrive(ref)) continue
            val deleted = withContext(Dispatchers.IO) { OutputFolder.delete(applicationContext, ref.contentUri.toUri()) }
            if (!deleted) continue
            current = current.copy(results = current.results.map { if (it.output == ref.output) it.copy(localDeleted = true) else it })
            current = withContext(NonCancellable) { repository.update(current.id) { current.copy(status = it.status) } } ?: current
        }
        return current
    }

    private suspend fun endUpload(repository: JobRepository, id: String, status: JobStatus, message: String?) = withContext(NonCancellable) {
        repository.update(id) { it.copy(status = status, message = message, finishedAt = if (status == JobStatus.CANCELLED || status == JobStatus.UPLOAD_FAILED) System.currentTimeMillis() else null) }
        latest = latest.copy(
            running = false,
            outcome = if (status == JobStatus.CANCELLED) JobOutcome.CANCELLED else JobOutcome.FAILED,
            message = message, uploadStatus = status, stageRemainingMs = null, totalRemainingMs = null,
        )
        val final = latest
        ProcessingJobs.update { final }
        notifyFinished()
    }

    private suspend fun notifyFinished() {
        if (canNotify(this@ProcessingService)) {
            val sound = DataStorePreferencesStore(applicationContext).preferences.first().notificationSound
            ProcessingNotifications.showFinished(this@ProcessingService, ProcessingJobs.state.value, sound)
        }
    }

    /** Smoothed remaining time of the current step, restarted for every new step. */
    private fun estimate(step: Any, fraction: Float): Long? {
        val now = SystemClock.elapsedRealtime()
        if (step != currentStep) {
            currentStep = step
            estimator.start(now, fraction)
        } else {
            estimator.update(now, fraction)
        }
        return estimator.remainingMs(fraction)
    }

    private fun kindOf(output: MediaOutput) = when (output) {
        MediaOutput.VIDEO_MP4 -> StageKind.VIDEO_COPY
        MediaOutput.AUDIO_M4A -> StageKind.AUDIO_COPY
        MediaOutput.WHISPER_WAV -> StageKind.AUDIO_PREPARATION
        MediaOutput.TRANSCRIPT_TXT -> StageKind.TRANSCRIPTION
    }

    private suspend fun downloadModelIfNeeded(allowed: Boolean, wifiOnly: Boolean) {
        val model = WhisperModels.byId(DevicePolicy.DEFAULT_MODEL_ID) ?: throw MediaException("Unknown speech model.")
        val manager = ModelManager(applicationContext)
        if (manager.isInstalled(model)) return
        if (!allowed) throw MediaException("The speech model needs to be downloaded first. Retry and accept the download.")
        if (wifiOnly && isMeteredNetwork()) {
            throw MediaException("The speech model is downloaded on Wi-Fi only (Settings). Connect to Wi-Fi, then retry.")
        }
        publish { it.copy(stage = JobStage.DOWNLOADING_MODEL, stageProgress = 0f, stageRemainingMs = null, totalRemainingMs = null) }
        manager.download(model) { done, total ->
            val fraction = done.toFloat() / total
            val remaining = estimate(StageKind.MODEL_DOWNLOAD, fraction)
            publish { it.copy(stage = JobStage.DOWNLOADING_MODEL, stageProgress = fraction, stageRemainingMs = remaining, totalRemainingMs = null) }
        }
    }

    /**
     * Updates the shared state at most once per second, and the notification
     * at most every 2 seconds, both at once when a new stage starts: often
     * enough for a real percentage, without redrawing the screen or the
     * notification shade many times per second.
     */
    @Synchronized
    private fun publish(transform: (JobState) -> JobState) {
        val previousStage = ProcessingJobs.state.value.stage
        latest = transform(latest)
        val now = SystemClock.elapsedRealtime()
        val newStage = latest.stage != previousStage
        if (newStage || now - lastPublished >= PUBLISH_INTERVAL_MS) {
            lastPublished = now
            val snapshot = latest
            ProcessingJobs.update { snapshot }
        }
        if (newStage || now - lastNotified >= NOTIFY_INTERVAL_MS) {
            lastNotified = now
            notifyProgress()
        }
    }

    private fun notifyProgress() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(ProcessingNotifications.PROGRESS_ID, ProcessingNotifications.progress(this, latest))
        }
    }

    /**
     * Saves the outcome even when the job was cancelled: in a cancelled
     * coroutine every suspending call would throw at once, and the service
     * would stay in the foreground with a frozen notification.
     */
    private suspend fun finish(
        repository: JobRepository,
        record: JobRecord,
        outcome: JobOutcome,
        message: String?,
        results: List<MediaOutputFile>,
    ) = withContext(NonCancellable) {
        val refs = results.mapNotNull { r -> r.contentUri?.let { JobOutputRef(r.output, r.fileName, r.sizeBytes, it, r.partial) } }
        repository.update(record.id) {
            it.copy(
                status = when (outcome) {
                    JobOutcome.COMPLETED -> JobStatus.COMPLETED
                    JobOutcome.CANCELLED -> JobStatus.CANCELLED
                    JobOutcome.INTERRUPTED -> JobStatus.INTERRUPTED
                    JobOutcome.FAILED -> JobStatus.FAILED
                },
                finishedAt = if (outcome == JobOutcome.INTERRUPTED) null else System.currentTimeMillis(),
                message = message,
                results = refs,
            )
        }
        latest = latest.copy(running = false, outcome = outcome, message = message, results = results, stageRemainingMs = null, totalRemainingMs = null)
        val final = latest
        ProcessingJobs.update { final }
        if (canNotify(this@ProcessingService)) {
            val sound = DataStorePreferencesStore(applicationContext).preferences.first().notificationSound
            ProcessingNotifications.showFinished(this@ProcessingService, ProcessingJobs.state.value, sound)
        }
    }

    private fun processingType() = if (Build.VERSION.SDK_INT >= 35) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
    } else {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    }

    /** Media work runs as mediaProcessing (Android 15+), transfers as dataSync. */
    private fun setForegroundType(type: Int) {
        runCatching { startForeground(ProcessingNotifications.PROGRESS_ID, ProcessingNotifications.progress(this, latest), type) }
    }

    private fun releaseSource(uri: String) {
        runCatching { contentResolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun isCharging(): Boolean = getSystemService(BatteryManager::class.java)?.isCharging == true

    private fun isMeteredNetwork(): Boolean =
        getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    private fun acquireWakeLock() {
        // Keeps the CPU running while the screen is off. Bounded so that a bug
        // can never keep the phone awake forever.
        val power = getSystemService(PowerManager::class.java) ?: return
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Lectra:processing").apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun interrupt(message: String) {
        val interruption = SystemInterruption(message)
        stopRequest = interruption
        current?.cancel(interruption)
    }

    /** Android 15+: the mediaProcessing time limit was reached. Keep the work for resuming. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        interrupt("Android's background time limit was reached. Open Lectra to resume.")
    }

    override fun onDestroy() {
        interrupt("Processing was stopped by Android. Open Lectra to resume.")
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.lectra.app.action.START_PROCESSING"
        const val ACTION_CANCEL = "com.lectra.app.action.CANCEL_PROCESSING"
        const val EXTRA_JOB_ID = "com.lectra.app.extra.JOB_ID"
        const val EXTRA_IGNORE_CHARGING = "com.lectra.app.extra.IGNORE_CHARGING"
        private const val USER_CANCEL = "Cancelled by the user"
        private const val LIVE_LINES = 12
        private const val NOTIFY_INTERVAL_MS = 2_000L
        private const val PUBLISH_INTERVAL_MS = 1_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 10L * 60 * 60 * 1000

        /** Works through the queue in the foreground. Call while Lectra is visible. */
        fun startQueue(context: Context, ignoreCharging: Boolean = false) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ProcessingService::class.java).setAction(ACTION_START).putExtra(EXTRA_IGNORE_CHARGING, ignoreCharging),
            )
        }

        /** Cancels the running job [jobId] (the next queued job then starts). */
        fun cancel(context: Context, jobId: String?) {
            context.startService(Intent(context, ProcessingService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB_ID, jobId))
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
