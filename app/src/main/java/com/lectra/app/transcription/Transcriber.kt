package com.lectra.app.transcription

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class TranscriptReport(
    val modelId: String,
    val language: String,
    val threads: Int,
    val audioMs: Long,
    val elapsedMs: Long,
    val segments: Int,
    val chunks: Int,
    val silentChunksSkipped: Int,
) {
    /** Audio seconds transcribed per second of processing. */
    val speedFactor: Double get() = if (elapsedMs == 0L) 0.0 else audioMs.toDouble() / elapsedMs
}

/**
 * Transcribes a 16 kHz mono WAV chunk by chunk with whisper.cpp:
 * - chunks of about [chunkSeconds] are cut in the quietest half-second of
 *   their last [searchSeconds], so words are rarely split;
 * - silent chunks are skipped (Whisper tends to invent text on silence);
 * - each accepted segment is written immediately and flushed after every
 *   chunk, so the transcript grows on disk while processing runs.
 */
class Transcriber(
    private val chunkSeconds: Int = 300,
    private val searchSeconds: Int = 15,
    private val silenceRms: Double = 0.0018, // about -55 dBFS
) {
    suspend fun transcribe(
        wav: File,
        output: File,
        modelFile: File,
        model: WhisperModel,
        spec: TranscriptionSpec,
        sourceName: String,
        onProgress: (Float) -> Unit,
        onSegment: (TranscriptSegment) -> Unit,
        /** Resume point (in 16 kHz samples) from a previous, interrupted run. */
        startSample: Long = 0,
        existingSegments: Int = 0,
        /** Called after each chunk is safely on disk: next sample and segment count. */
        onCheckpoint: (Long, Int) -> Unit = { _, _ -> },
    ): TranscriptReport = coroutineScope {
        val started = SystemClock.elapsedRealtime()
        val handle = WhisperNative.nativeInit(modelFile.absolutePath)
        if (handle == 0L) throw TranscriptionException("The Whisper model could not be loaded.")
        val finished = AtomicBoolean(false)
        // whisper_full blocks its thread; cancellation reaches it through the
        // native abort flag from this watcher running on another thread.
        val watcher = launch(Dispatchers.Default) {
            try {
                awaitCancellation()
            } finally {
                if (!finished.get()) WhisperNative.nativeAbort(handle)
            }
        }
        try {
            val language = TranscriptionSpec.languageFor(model, spec.language)
            val prompt = TranscriptionSpec.normalizedPrompt(spec.vocabularyPrompt)
            val created = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val filter = HallucinationFilter()
            var chunks = 0
            var skipped = 0
            WavChunkReader(wav).use { reader ->
                require(reader.sampleRate == SAMPLE_RATE) { "Expected 16 kHz audio" }
                val total = reader.totalSamples
                val resume = startSample > 0 && output.isFile
                TranscriptWriter(
                    output, TranscriptFormat.header(sourceName, model, language, created, spec.metadata),
                    append = resume, existingSegments = if (resume) existingSegments else 0,
                ).use { writer ->
                    var start = if (resume) startSample.coerceIn(0, total) else 0L
                    // One buffer for the whole job: allocating new arrays for
                    // every 5-minute chunk raised peak memory by about 50 MB,
                    // and phones kill the biggest processes first.
                    val chunk = FloatArray(minOf(total - start, chunkSeconds.toLong() * SAMPLE_RATE).toInt().coerceAtLeast(1))
                    while (start < total) {
                        ensureActive()
                        val target = minOf(total - start, chunkSeconds.toLong() * SAMPLE_RATE).toInt()
                        reader.read(start, target, chunk)
                        val length = if (start + target >= total) {
                            target
                        } else {
                            ChunkPlanner.quietestCut(chunk, target - searchSeconds * SAMPLE_RATE, target, SAMPLE_RATE / 2)
                        }
                        val chunkStart = start
                        chunks++
                        if (ChunkPlanner.rms(chunk, length) < silenceRms) {
                            skipped++
                        } else {
                            val activity = SpeechActivity.of(chunk, length, SAMPLE_RATE / 4)
                            val callback = object : WhisperNative.Callback {
                                override fun onProgress(progress: Int) {
                                    onProgress(((chunkStart + length * progress / 100.0) / total).toFloat())
                                }

                                override fun onSegment(t0: Long, t1: Long, text: String, noSpeechProbability: Float) {
                                    // t0 and t1 are centiseconds: 160 samples each at 16 kHz.
                                    val voice = activity.speechStart(t0 * 160, maxOf(t1, t0 + 1) * 160) ?: return
                                    if (!filter.accept(text, noSpeechProbability)) return
                                    val offsetMs = chunkStart * 1000 / SAMPLE_RATE
                                    val startMs = minOf(voice * 1000 / SAMPLE_RATE, t1 * 10)
                                    val segment = TranscriptSegment(offsetMs + startMs, offsetMs + t1 * 10, text.trim())
                                    writer.append(segment)
                                    onSegment(segment)
                                }
                            }
                            val status = WhisperNative.nativeTranscribe(handle, chunk, length, spec.threads, language, prompt, callback)
                            ensureActive()
                            if (status == 1) throw CancellationException("Transcription cancelled")
                            if (status != 0) throw TranscriptionException("Whisper failed on the audio at ${TranscriptFormat.timestamp(chunkStart * 1000 / SAMPLE_RATE)} (code $status).")
                        }
                        writer.checkpoint()
                        start += length
                        onCheckpoint(start, writer.segmentCount)
                        onProgress((start.toDouble() / total).toFloat())
                    }
                    TranscriptReport(
                        modelId = model.id,
                        language = language,
                        threads = spec.threads,
                        audioMs = total * 1000 / SAMPLE_RATE,
                        elapsedMs = SystemClock.elapsedRealtime() - started,
                        segments = writer.segmentCount,
                        chunks = chunks,
                        silentChunksSkipped = skipped,
                    )
                }
            }
        } finally {
            finished.set(true)
            // The watcher must be gone before the native context is freed.
            withContext(NonCancellable) { watcher.cancelAndJoin() }
            WhisperNative.nativeFree(handle)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
    }
}

class TranscriptionException(message: String) : Exception(message)
