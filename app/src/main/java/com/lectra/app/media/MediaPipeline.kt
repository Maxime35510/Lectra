package com.lectra.app.media

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import androidx.core.net.toUri
import com.lectra.app.storage.OutputFolder
import com.lectra.app.storage.SharedImports
import com.lectra.app.transcription.SubtitleConverter
import com.lectra.app.transcription.SubtitleException
import com.lectra.app.transcription.TranscriptMetadata
import com.lectra.app.transcription.DevicePolicy
import com.lectra.app.transcription.ModelManager
import com.lectra.app.transcription.TranscriptReport
import com.lectra.app.transcription.TranscriptSegment
import com.lectra.app.transcription.Transcriber
import com.lectra.app.transcription.TranscriptionException
import com.lectra.app.transcription.TranscriptionSpec
import com.lectra.app.transcription.WhisperModel
import com.lectra.app.transcription.WhisperModels
import com.lectra.app.util.FileNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/** Cancellation caused by Android (time limit, service stopped), not by the user. Work is kept for resuming. */
class SystemInterruption(message: String) : CancellationException(message)

/**
 * Runs one media job. It checks free space first, then writes every output
 * into a private work directory (`files/media/.work/<job id>/`, excluded from
 * backups) together with a [JobCheckpoint]. Only when all outputs have
 * succeeded are they published to the job's folder (Downloads/Lectra/ or the
 * folder chosen in Settings) and the work deleted.
 *
 * - User cancellation or error: the transcript produced so far is published as
 *   `_transcript_partial.txt`, other partial files are deleted.
 * - [SystemInterruption] or process death: everything is kept, so the job can
 *   resume from its checkpoint (finished steps are skipped, the transcription
 *   continues after the last saved chunk).
 */
class MediaPipeline(private val context: Context) {
    private val models = ModelManager(context)
    private val root = File(context.filesDir, "media")
    private val workRoot = File(root, ".work")

    fun freeBytes(): Long {
        root.mkdirs()
        return StatFs(root.absolutePath).availableBytes
    }

    /** Deletes published results. Returns how many were removed. */
    fun deleteOutputs(files: List<MediaOutputFile>): Int =
        files.mapNotNull { it.contentUri }.count { OutputFolder.delete(context, it.toUri()) }

    /** True when a checkpoint exists for [jobId], so the job can resume. */
    fun hasCheckpoint(jobId: String): Boolean =
        jobId.matches(JOB_ID) && JobCheckpoint.load(File(File(workRoot, jobId), JobCheckpoint.FILE_NAME)) != null

    fun checkpoint(jobId: String): JobCheckpoint? =
        if (jobId.matches(JOB_ID)) JobCheckpoint.load(File(File(workRoot, jobId), JobCheckpoint.FILE_NAME)) else null

    /** Size of the private work folders (temporary WAV and partial outputs). */
    fun workBytes(): Long = workRoot.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** Jobs interrupted by Android that can be resumed (newest first). */
    fun resumableJobs(): List<JobCheckpoint> =
        workRoot.listFiles().orEmpty()
            .mapNotNull { dir -> JobCheckpoint.load(File(dir, JobCheckpoint.FILE_NAME))?.let { it to dir.lastModified() } }
            .sortedByDescending { it.second }
            .map { it.first }

    /** Removes work folders that cannot be resumed (no valid checkpoint). */
    fun deleteUnresumableWork() {
        workRoot.listFiles().orEmpty()
            .filter { JobCheckpoint.load(File(it, JobCheckpoint.FILE_NAME)) == null }
            .forEach { it.deleteRecursively() }
    }

    fun discard(jobId: String) {
        require(jobId.matches(JOB_ID))
        File(workRoot, jobId).deleteRecursively()
    }

    /** Publishes the transcript text of an interrupted job, then discards the job. */
    suspend fun savePartialAndDiscard(checkpoint: JobCheckpoint, folderUri: String?): MediaOutputFile? = withContext(Dispatchers.IO) {
        val base = FileNames.sanitizeBase(checkpoint.displayName)
        val file = File(File(workRoot, checkpoint.jobId), base + MediaOutput.TRANSCRIPT_TXT.fileSuffix)
        val partial = if (file.isFile) savePartialTranscript(file, base, folderUri) else null
        discard(checkpoint.jobId)
        partial
    }

    /** Transcript saved by the last [run] that was cancelled or failed, if any. */
    @Volatile
    var lastPartialTranscript: MediaOutputFile? = null
        private set

    suspend fun run(
        spec: MediaJobSpec,
        title: String,
        /** Null only when resuming a job whose source is no longer needed. */
        probe: MediaProbeResult?,
        durationUs: Long,
        resume: JobCheckpoint?,
        onProgress: (MediaProgress) -> Unit,
        onTranscriptSegment: (TranscriptSegment) -> Unit = {},
        /** Destination folder fixed when the job was created; null = Downloads/Lectra. */
        folderUri: String? = null,
        /** Called when a step finishes after running from its start (not resumed), with its duration. */
        onStepTimed: (MediaOutput, Long) -> Unit = { _, _ -> },
    ): List<MediaOutputFile> = withContext(Dispatchers.IO) {
        lastPartialTranscript = null
        require(spec.id.matches(JOB_ID)) { "Invalid job id" }
        require(spec.outputs.isNotEmpty())
        val transcribe = MediaOutput.TRANSCRIPT_TXT in spec.outputs
        val transcription = spec.transcription
        val model = transcription?.let { WhisperModels.byId(it.modelId) }
        if (transcribe && (transcription == null || model == null)) throw MediaException("No speech model is configured.")
        // The 16 kHz WAV is always produced for a transcript, but it stays a
        // temporary file unless it was explicitly requested as an output.
        val steps = MediaOutput.entries.filter { it in spec.outputs || (transcribe && it == MediaOutput.WHISPER_WAV) }
        val done = resume?.completed.orEmpty()
        val remaining = steps.filter { it !in done }
        val needsSource = remaining.any { it != MediaOutput.TRANSCRIPT_TXT }
        if (needsSource && probe == null) throw MediaException("The original file is no longer available, so this job cannot resume.")
        if (probe != null) {
            val required = StoragePlanner.peakEstimate(probe, remaining.toSet())
            val free = freeBytes()
            if (!StoragePlanner.hasEnoughSpace(required, free)) {
                throw MediaException(
                    "Not enough free space: about ${MediaFormatting.bytes(required + StoragePlanner.SAFETY_MARGIN_BYTES)} " +
                        "needed, ${MediaFormatting.bytes(free)} available.",
                )
            }
        }
        val uri = spec.sourceUri.toUri()
        val work = File(workRoot, spec.id)
        val checkpointFile = File(work, JobCheckpoint.FILE_NAME)
        val base = FileNames.sanitizeBase(spec.displayName)
        var transcriptFile: File? = null
        val audioIndex = probe?.audioTrack?.index
        val videoIndex = probe?.videoTrack?.index
        val published = mutableListOf<MediaOutputFile>()
        try {
            if (resume == null) {
                work.deleteRecursively()
                if (!work.mkdirs()) throw MediaException("The work folder could not be created.")
            }
            var checkpoint = resume ?: JobCheckpoint(
                jobId = spec.id, title = title, sourceUri = spec.sourceUri, displayName = spec.displayName,
                outputs = spec.outputs, durationUs = durationUs, modelId = transcription?.modelId,
            )
            checkpoint.save(checkpointFile)
            val produced = steps.mapIndexed { stepIndex, output ->
                val file = File(work, base + output.fileSuffix)
                val report: (Float) -> Unit = { f -> onProgress(MediaProgress(output, stepIndex, steps.size, f)) }
                if (output == MediaOutput.TRANSCRIPT_TXT) transcriptFile = file
                if (output in checkpoint.completed && file.isFile && file.length() > 0) {
                    report(1f)
                    return@mapIndexed file to MediaOutputFile(output, file.name, file.length())
                }
                report(0f)
                val startedAt = SystemClock.elapsedRealtime()
                val freshStart = output != MediaOutput.TRANSCRIPT_TXT || checkpoint.transcriptNextSample == 0L
                val wav = when (output) {
                    MediaOutput.VIDEO_MP4 -> {
                        MediaRemuxer.remux(context, uri, file, durationUs, { it.index == videoIndex || it.index == audioIndex }, report)
                        null
                    }
                    MediaOutput.AUDIO_M4A -> {
                        MediaRemuxer.remux(context, uri, file, durationUs, { it.index == audioIndex }, report)
                        null
                    }
                    MediaOutput.WHISPER_WAV -> WhisperAudioPreparer.prepare(context, uri, file, durationUs, report)
                    MediaOutput.TRANSCRIPT_TXT -> null
                }
                val transcriptReport = if (output == MediaOutput.TRANSCRIPT_TXT) {
                    val wavFile = File(work, base + MediaOutput.WHISPER_WAV.fileSuffix)
                    transcribe(
                        wavFile, file, model!!, transcription, spec.displayName, report, onTranscriptSegment,
                        startSample = checkpoint.transcriptNextSample, existingSegments = checkpoint.transcriptSegments,
                    ) { next, segments ->
                        checkpoint = checkpoint.copy(transcriptNextSample = next, transcriptSegments = segments)
                        checkpoint.save(checkpointFile)
                    }
                } else {
                    null
                }
                if (!file.isFile || file.length() == 0L) throw MediaException("${output.label} was not written.")
                checkpoint = checkpoint.copy(completed = checkpoint.completed + output)
                checkpoint.save(checkpointFile)
                if (freshStart) onStepTimed(output, SystemClock.elapsedRealtime() - startedAt)
                file to MediaOutputFile(output, file.name, file.length(), wav, SystemClock.elapsedRealtime() - startedAt, transcriptReport)
            }
            for ((file, result) in produced.filter { it.second.output in spec.outputs }) {
                val entry = try {
                    OutputFolder.export(context, file, result.output.mimeType, folderUri)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val where = if (folderUri == null) OutputFolder.DEFAULT_LABEL else "the chosen folder"
                    throw MediaException("Saving to $where failed (${e.javaClass.simpleName}).", e)
                }
                published += result.copy(contentUri = entry.toString())
                file.delete()
            }
            work.deleteRecursively()
            published.toList()
        } catch (t: Throwable) {
            if (t is SystemInterruption) {
                // Keep the work folder and its checkpoint: the job can resume.
                deleteOutputs(published)
                throw t
            }
            transcriptFile?.let { lastPartialTranscript = savePartialTranscript(it, base, folderUri) }
            work.deleteRecursively()
            deleteOutputs(published)
            throw t
        }
    }

    /**
     * Converts a WebVTT or SRT captions file into a Lectra transcript and
     * publishes it like any other output. No speech model is involved.
     */
    suspend fun convertSubtitles(
        jobId: String,
        sourceUri: String,
        displayName: String,
        metadata: TranscriptMetadata,
        folderUri: String?,
        onProgress: (Float) -> Unit,
    ): List<MediaOutputFile> = withContext(Dispatchers.IO) {
        lastPartialTranscript = null
        require(jobId.matches(JOB_ID)) { "Invalid job id" }
        val uri = sourceUri.toUri()
        val (_, size) = SharedImports.nameAndSize(context.contentResolver, uri)
        if (size != null && size > SubtitleConverter.MAX_FILE_BYTES) throw MediaException("This captions file is too large.")
        val work = File(workRoot, jobId)
        work.deleteRecursively()
        if (!work.mkdirs()) throw MediaException("The work folder could not be created.")
        try {
            onProgress(0f)
            val parsed = try {
                val input = context.contentResolver.openInputStream(uri) ?: throw MediaException("The captions file could not be opened.")
                input.use { stream ->
                    // Bounded even when the provider did not report a size.
                    val bounded = object : java.io.FilterInputStream(stream) {
                        var count = 0L
                        override fun read(): Int = super.read().also { if (it >= 0) check(1) }
                        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) check(it.toLong()) }
                        private fun check(n: Long) {
                            count += n
                            if (count > SubtitleConverter.MAX_FILE_BYTES) throw SubtitleException("This captions file is too large.")
                        }
                    }
                    SubtitleConverter.parse(java.io.InputStreamReader(bounded, Charsets.UTF_8))
                }
            } catch (e: SubtitleException) {
                throw MediaException(e.message ?: "The captions file could not be read.", e)
            } catch (e: SecurityException) {
                throw MediaException("Lectra is no longer allowed to read this captions file. Import it again.", e)
            }
            onProgress(0.5f)
            val base = FileNames.sanitizeBase(displayName)
            val file = File(work, base + MediaOutput.TRANSCRIPT_TXT.fileSuffix)
            val created = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
            SubtitleConverter.writeTranscript(parsed, file, displayName, metadata, created)
            val entry = try {
                OutputFolder.export(context, file, MediaOutput.TRANSCRIPT_TXT.mimeType, folderUri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val where = if (folderUri == null) OutputFolder.DEFAULT_LABEL else "the chosen folder"
                throw MediaException("Saving to $where failed (${e.javaClass.simpleName}).", e)
            }
            onProgress(1f)
            listOf(MediaOutputFile(MediaOutput.TRANSCRIPT_TXT, file.name, file.length(), contentUri = entry.toString()))
        } finally {
            work.deleteRecursively()
        }
    }

    private suspend fun transcribe(
        wav: File,
        output: File,
        model: WhisperModel,
        transcription: TranscriptionSpec,
        sourceName: String,
        onProgress: (Float) -> Unit,
        onSegment: (TranscriptSegment) -> Unit,
        startSample: Long,
        existingSegments: Int,
        onCheckpoint: (Long, Int) -> Unit,
    ): TranscriptReport {
        if (!models.isInstalled(model)) throw MediaException("The speech model is not downloaded.")
        if (!models.verify(model)) {
            models.delete(model)
            throw MediaException("The speech model failed its SHA-256 check and was deleted. It will be downloaded again.")
        }
        if (!DevicePolicy.hasEnoughMemory(DevicePolicy.availableMemoryBytes(context))) {
            throw MediaException("Not enough free memory to transcribe. Close other apps and try again.")
        }
        return try {
            Transcriber().transcribe(
                wav, output, models.file(model), model, transcription, sourceName, onProgress, onSegment,
                startSample, existingSegments, onCheckpoint,
            )
        } catch (e: TranscriptionException) {
            throw MediaException(e.message ?: "Transcription failed.", e)
        } catch (e: UnsatisfiedLinkError) {
            throw MediaException("The transcription engine is not available on this phone.", e)
        } catch (e: OutOfMemoryError) {
            throw MediaException("The phone ran out of memory while transcribing. Close other apps and resume.", null)
        }
    }

    /** Publishes the text produced so far as `_transcript_partial.txt`. */
    private suspend fun savePartialTranscript(file: File, base: String, folderUri: String?): MediaOutputFile? = withContext(NonCancellable) {
        val lines = runCatching { file.readLines(Charsets.UTF_8).count { it.startsWith("[") } }.getOrDefault(0)
        if (lines == 0) return@withContext null
        val partial = File(file.parentFile, base + "_transcript_partial.txt")
        if (!file.renameTo(partial)) return@withContext null
        runCatching {
            val uri = OutputFolder.export(context, partial, MediaOutput.TRANSCRIPT_TXT.mimeType, folderUri)
            MediaOutputFile(MediaOutput.TRANSCRIPT_TXT, partial.name, partial.length(), contentUri = uri.toString(), partial = true)
        }.getOrNull()
    }

    private companion object {
        val JOB_ID = Regex("[0-9a-f-]{36}")
    }
}
