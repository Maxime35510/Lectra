package com.lectra.app.media

import android.content.Context
import androidx.core.net.toUri
import android.os.StatFs
import android.os.SystemClock
import com.lectra.app.storage.DownloadsExporter
import com.lectra.app.util.FileNames
import kotlinx.coroutines.CancellationException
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

    suspend fun run(
        spec: MediaJobSpec,
        probe: MediaProbeResult,
        onProgress: (MediaProgress) -> Unit,
    ): List<MediaOutputFile> = withContext(Dispatchers.IO) {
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
        val steps = MediaOutput.entries.filter { it in spec.outputs }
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
                }
                if (!file.isFile || file.length() == 0L) throw MediaException("${output.label} was not written.")
                file to MediaOutputFile(output, file.name, file.length(), wav, SystemClock.elapsedRealtime() - startedAt)
            }
            for ((file, result) in produced) {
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
            work.deleteRecursively()
            deleteOutputs(published)
            throw t
        }
    }

    private companion object {
        val JOB_ID = Regex("[0-9a-f-]{36}")
    }
}
