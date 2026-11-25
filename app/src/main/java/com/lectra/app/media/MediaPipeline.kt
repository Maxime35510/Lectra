package com.lectra.app.media

import android.content.Context
import androidx.core.net.toUri
import android.os.StatFs
import android.os.SystemClock
import com.lectra.app.storage.DownloadsExporter
import com.lectra.app.util.FileNames
import com.lectra.app.transcription.ModelManager
import com.lectra.app.transcription.TranscriptReport
import com.lectra.app.transcription.TranscriptSegment
import com.lectra.app.transcription.Transcriber
import com.lectra.app.transcription.TranscriptionException
import com.lectra.app.transcription.TranscriptionSpec
import com.lectra.app.transcription.WhisperModel
import com.lectra.app.transcription.WhisperModels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs one media job. It checks free space first, then writes every output
 * into a private work directory (`files/media/.work/<job id>/`, excluded from
 * backups). Only when all outputs have succeeded are they published to
 * Downloads/Lectra/ and the private copies deleted. On failure or
 * cancellation, private files and any already-published entry of this job are
 * removed, so a partial file is never presented as a result.
 */
class MediaPipeline(private val context: Context) {
    private val models = ModelManager(context)
    private val root = File(context.filesDir, "media")
    private val workRoot = File(root, ".work")

    /** Removes work directories left by a job that was killed. */
    fun deleteStaleWork() {
        workRoot.deleteRecursively()
    }

    fun freeBytes(): Long {
        root.mkdirs()
        return StatFs(root.absolutePath).availableBytes
    }

    /** Deletes published results. Returns how many were removed. */
    fun deleteOutputs(files: List<MediaOutputFile>): Int =
        files.mapNotNull { it.contentUri }.count { DownloadsExporter.delete(context, it.toUri()) }

    /** Transcript saved by the last [run] that was cancelled or failed, if any. */
    @Volatile
    var lastPartialTranscript: MediaOutputFile? = null
        private set

    suspend fun run(
        spec: MediaJobSpec,
        probe: MediaProbeResult,
        onProgress: (MediaProgress) -> Unit,
        onTranscriptSegment: (TranscriptSegment) -> Unit = {},
    ): List<MediaOutputFile> = withContext(Dispatchers.IO) {
        lastPartialTranscript = null
        require(spec.id.matches(JOB_ID)) { "Invalid job id" }
        require(spec.outputs.isNotEmpty())
        val required = StoragePlanner.peakEstimate(probe, spec.outputs)
        val free = freeBytes()
        if (!StoragePlanner.hasEnoughSpace(required, free)) {
            throw MediaException(
                "Not enough free space: about ${MediaFormatting.bytes(required + StoragePlanner.SAFETY_MARGIN_BYTES)} " +
                    "needed, ${MediaFormatting.bytes(free)} available.",
            )
        }
        val uri = spec.sourceUri.toUri()
        val work = File(workRoot, spec.id)
        val base = FileNames.sanitizeBase(spec.displayName)
        val transcribe = MediaOutput.TRANSCRIPT_TXT in spec.outputs
        val transcription = spec.transcription
        val model = transcription?.let { WhisperModels.byId(it.modelId) }
        if (transcribe && (transcription == null || model == null)) throw MediaException("Choose a Whisper model first.")
        // The 16 kHz WAV is always produced for a transcript, but it stays a
        // temporary file unless the user also selected it as an output.
        val steps = MediaOutput.entries.filter { it in spec.outputs || (transcribe && it == MediaOutput.WHISPER_WAV) }
        var transcriptFile: File? = null
        val audioIndex = probe.audioTrack?.index
        val videoIndex = probe.videoTrack?.index
        val published = mutableListOf<MediaOutputFile>()
        try {
            work.deleteRecursively()
            if (!work.mkdirs()) throw MediaException("The work folder could not be created.")
            val produced = steps.mapIndexed { stepIndex, output ->
                val file = File(work, base + output.fileSuffix)
                val report: (Float) -> Unit = { f -> onProgress(MediaProgress(output, stepIndex, steps.size, f)) }
                report(0f)
                val startedAt = SystemClock.elapsedRealtime()
                val wav = when (output) {
                    MediaOutput.VIDEO_MP4 -> {
                        MediaRemuxer.remux(context, uri, file, probe.durationUs, { it.index == videoIndex || it.index == audioIndex }, report)
                        null
                    }
                    MediaOutput.AUDIO_M4A -> {
                        MediaRemuxer.remux(context, uri, file, probe.durationUs, { it.index == audioIndex }, report)
                        null
                    }
                    MediaOutput.WHISPER_WAV -> WhisperAudioPreparer.prepare(context, uri, file, probe.durationUs, report)
                    MediaOutput.TRANSCRIPT_TXT -> null
                }
                val transcriptReport = if (output == MediaOutput.TRANSCRIPT_TXT) {
                    transcriptFile = file
                    val wavFile = File(work, base + MediaOutput.WHISPER_WAV.fileSuffix)
                    transcribe(wavFile, file, model!!, transcription!!, spec.displayName, report, onTranscriptSegment)
                } else {
                    null
                }
                if (!file.isFile || file.length() == 0L) throw MediaException("${output.label} was not written.")
                file to MediaOutputFile(output, file.name, file.length(), wav, SystemClock.elapsedRealtime() - startedAt, transcriptReport)
            }
            for ((file, result) in produced.filter { it.second.output in spec.outputs }) {
                val entry = try {
                    DownloadsExporter.export(context, file, result.output.mimeType)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw MediaException("Saving to Downloads/${DownloadsExporter.RELATIVE_DIR} failed (${e.javaClass.simpleName}).", e)
                }
                published += result.copy(contentUri = entry.toString())
                file.delete()
            }
            work.deleteRecursively()
            published.toList()
        } catch (t: Throwable) {
            transcriptFile?.let { savePartialTranscript(it, base) }
            work.deleteRecursively()
            deleteOutputs(published)
            throw t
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
    ): TranscriptReport {
        if (!models.isInstalled(model)) throw MediaException("Download the ${model.displayName} model first.")
        if (!models.verify(model)) {
            models.delete(model)
            throw MediaException("The ${model.displayName} model failed its SHA-256 check and was deleted. Download it again.")
        }
        return try {
            Transcriber().transcribe(wav, output, models.file(model), model, transcription, sourceName, onProgress, onSegment)
        } catch (e: TranscriptionException) {
            throw MediaException(e.message ?: "Transcription failed.", e)
        } catch (e: UnsatisfiedLinkError) {
            throw MediaException("The transcription engine is not available on this phone.", e)
        }
    }

    /** Keeps the text produced before a cancellation or an error. */
    private suspend fun savePartialTranscript(file: File, base: String) = withContext(NonCancellable) {
        val lines = runCatching { file.readLines(Charsets.UTF_8).count { it.startsWith("[") } }.getOrDefault(0)
        if (lines == 0) return@withContext
        val partial = File(file.parentFile, base + "_transcript_partial.txt")
        if (!file.renameTo(partial)) return@withContext
        runCatching {
            val uri = DownloadsExporter.export(context, partial, MediaOutput.TRANSCRIPT_TXT.mimeType)
            lastPartialTranscript = MediaOutputFile(
                MediaOutput.TRANSCRIPT_TXT, partial.name, partial.length(), contentUri = uri.toString(), partial = true,
            )
        }
    }

    private companion object {
        val JOB_ID = Regex("[0-9a-f-]{36}")
    }
}
