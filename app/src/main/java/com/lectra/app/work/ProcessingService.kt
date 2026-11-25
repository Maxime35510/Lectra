package com.lectra.app.work

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.lectra.app.media.MediaException
import com.lectra.app.media.MediaOutput
import com.lectra.app.media.MediaOutputFile
import com.lectra.app.media.MediaPipeline
import com.lectra.app.media.SystemInterruption
import com.lectra.app.transcription.ModelException
import com.lectra.app.transcription.ModelManager
import com.lectra.app.transcription.TranscriptFormat
import com.lectra.app.transcription.WhisperModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that runs one processing job (model download, audio
 * preparation, remux, Whisper transcription, publication) independently of
 * any screen. Type `mediaProcessing` on Android 15+, `dataSync` before.
 *
 * Android may still stop it (time limit, low memory, user "Stop" in the task
 * manager). The job's checkpoint is kept on disk in that case, and Lectra
 * offers to resume it.
 */
class ProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotified = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                job?.cancel(CancellationException(USER_CANCEL))
                if (job == null) stopSelf()
            }
            ACTION_START -> start()
            else -> if (job == null) stopSelf()
        }
        // A restarted service would have no job to run: the checkpoint is
        // resumed explicitly by the user instead.
        return START_NOT_STICKY
    }

    private fun start() {
        ProcessingNotifications.createChannels(this)
        val notification = ProcessingNotifications.progress(this, ProcessingJobs.state.value)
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
            ProcessingJobs.takePending()
            ProcessingJobs.update {
                it.copy(
                    running = false, outcome = JobOutcome.FAILED,
                    message = "Android did not allow background processing to start (${e.javaClass.simpleName}).",
                )
            }
            if (canNotify(this)) ProcessingNotifications.showFinished(this, ProcessingJobs.state.value)
            stopSelf()
            return
        }
        if (job != null) return
        val request = ProcessingJobs.takePending() ?: run {
            stopSelf()
            return
        }
        acquireWakeLock()
        ProcessingNotifications.cancelFinished(this)
        job = scope.launch { run(request) }
    }

    private suspend fun run(request: ProcessingRequest) {
        val pipeline = MediaPipeline(applicationContext)
        val totalMs = request.durationUs / 1000
        val heartbeat = scope.launch {
            while (isActive) {
                InterruptionWatchdog.arm(applicationContext)
                delay(InterruptionWatchdog.HEARTBEAT_MS)
            }
        }
        try {
            val transcription = request.spec.transcription
            if (MediaOutput.TRANSCRIPT_TXT in request.spec.outputs && transcription != null) {
                downloadModelIfNeeded(transcription.modelId, request.allowModelDownload)
            }
            val results = pipeline.run(
                spec = request.spec,
                title = request.title,
                probe = request.probe,
                durationUs = request.durationUs,
                resume = request.resume,
                onProgress = { p ->
                    val stage = when (p.output) {
                        MediaOutput.WHISPER_WAV -> JobStage.PREPARING_AUDIO
                        MediaOutput.TRANSCRIPT_TXT -> JobStage.TRANSCRIBING
                        else -> JobStage.COPYING_MEDIA
                    }
                    publish {
                        it.copy(
                            stage = stage, stageProgress = p.fraction, overallProgress = p.overall,
                            audioDoneMs = if (stage == JobStage.TRANSCRIBING) (totalMs * p.fraction).toLong() else it.audioDoneMs,
                            audioTotalMs = totalMs,
                        )
                    }
                },
                onTranscriptSegment = { segment ->
                    ProcessingJobs.update { it.copy(liveLines = (it.liveLines + TranscriptFormat.line(segment)).takeLast(LIVE_LINES)) }
                },
            )
            releaseSource(request.spec.sourceUri)
            finish(JobOutcome.COMPLETED, null, results)
        } catch (e: SystemInterruption) {
            finish(JobOutcome.INTERRUPTED, e.message, emptyList())
        } catch (e: CancellationException) {
            releaseSource(request.spec.sourceUri)
            finish(JobOutcome.CANCELLED, null, listOfNotNull(pipeline.lastPartialTranscript))
        } catch (e: MediaException) {
            releaseSource(request.spec.sourceUri)
            finish(JobOutcome.FAILED, e.message, listOfNotNull(pipeline.lastPartialTranscript))
        } catch (e: ModelException) {
            finish(JobOutcome.FAILED, e.message, emptyList())
        } catch (e: Exception) {
            releaseSource(request.spec.sourceUri)
            finish(JobOutcome.FAILED, "Processing failed (${e.javaClass.simpleName}).", listOfNotNull(pipeline.lastPartialTranscript))
        } finally {
            heartbeat.cancel()
            InterruptionWatchdog.disarm(applicationContext)
            withContext(NonCancellable + Dispatchers.Main) {
                job = null
                releaseWakeLock()
                ServiceCompat.stopForeground(this@ProcessingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private suspend fun downloadModelIfNeeded(modelId: String, allowed: Boolean) {
        val model = WhisperModels.byId(modelId) ?: throw MediaException("Unknown speech model.")
        val manager = ModelManager(applicationContext)
        if (manager.isInstalled(model)) return
        if (!allowed) throw MediaException("The speech model needs to be downloaded first.")
        publish { it.copy(stage = JobStage.DOWNLOADING_MODEL, stageProgress = 0f) }
        manager.download(model) { done, total ->
            publish { it.copy(stage = JobStage.DOWNLOADING_MODEL, stageProgress = done.toFloat() / total) }
        }
    }

    /**
     * Updates the shared state, and the notification when a new stage starts
     * or at most every 2 seconds: often enough for a real percentage, without
     * keeping the notification shade constantly busy.
     */
    private fun publish(transform: (JobState) -> JobState) {
        val previousStage = ProcessingJobs.state.value.stage
        ProcessingJobs.update(transform)
        val state = ProcessingJobs.state.value
        val now = SystemClock.elapsedRealtime()
        if (state.stage != previousStage || now - lastNotified >= NOTIFY_INTERVAL_MS) {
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
                .notify(ProcessingNotifications.PROGRESS_ID, ProcessingNotifications.progress(this, ProcessingJobs.state.value))
        }
    }

    /**
     * Runs even when the job was cancelled: in a cancelled coroutine every
     * suspending call would throw at once, and the service would stay in the
     * foreground with a frozen notification (seen on the phone).
     */
    private suspend fun finish(outcome: JobOutcome, message: String?, results: List<MediaOutputFile>) = withContext(NonCancellable) {
        val preview = results.firstOrNull { it.output == MediaOutput.TRANSCRIPT_TXT }?.let { loadPreview(it) }
        ProcessingJobs.update {
            it.copy(running = false, outcome = outcome, message = message, results = results, transcriptPreview = preview)
        }
        if (canNotify(this@ProcessingService)) ProcessingNotifications.showFinished(this@ProcessingService, ProcessingJobs.state.value)
    }

    private suspend fun loadPreview(file: MediaOutputFile): String? = withContext(Dispatchers.IO) {
        val uri = file.contentUri?.toUri() ?: return@withContext null
        runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(PREVIEW_BYTES)
                var read = 0
                while (read < buffer.size) {
                    val n = input.read(buffer, read, buffer.size - read)
                    if (n < 0) break
                    read += n
                }
                String(buffer, 0, read, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    private fun releaseSource(uri: String) {
        runCatching { contentResolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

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

    /** Android 15+: the mediaProcessing time limit was reached. Keep the work for resuming. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel(SystemInterruption("Android's background time limit was reached. Open Lectra to resume."))
    }

    override fun onDestroy() {
        job?.cancel(SystemInterruption("Processing was stopped by Android. Open Lectra to resume."))
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.lectra.app.action.START_PROCESSING"
        const val ACTION_CANCEL = "com.lectra.app.action.CANCEL_PROCESSING"
        private const val USER_CANCEL = "Cancelled by the user"
        private const val LIVE_LINES = 12
        private const val PREVIEW_BYTES = 200_000
        private const val NOTIFY_INTERVAL_MS = 2_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 10L * 60 * 60 * 1000

        /** Starts [request] in the foreground. Call while Lectra is visible. */
        fun start(context: Context, request: ProcessingRequest): Boolean {
            if (!ProcessingJobs.submit(request)) return false
            ContextCompat.startForegroundService(context, Intent(context, ProcessingService::class.java).setAction(ACTION_START))
            return true
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, ProcessingService::class.java).setAction(ACTION_CANCEL))
        }

        fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
