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
                TranscriptWriter(output, TranscriptFormat.header(sourceName, model, language, created)).use { writer ->
                    var start = 0L
                    while (start < total) {
                        ensureActive()
                        val target = minOf(total - start, chunkSeconds.toLong() * SAMPLE_RATE).toInt()
                        val samples = reader.read(start, target)
                        val length = if (start + target >= total) {
                            target
                        } else {
                            ChunkPlanner.quietestCut(samples, target - searchSeconds * SAMPLE_RATE, target, SAMPLE_RATE / 2)
                        }
                        val chunk = if (length == samples.size) samples else samples.copyOf(length)
                        val chunkStart = start
                        chunks++
                        if (ChunkPlanner.rms(chunk) < silenceRms) {
                            skipped++
                        } else {
                            val callback = object : WhisperNative.Callback {
                                override fun onProgress(progress: Int) {
                                    onProgress(((chunkStart + length * progress / 100.0) / total).toFloat())
                                }

                                override fun onSegment(t0: Long, t1: Long, text: String, noSpeechProbability: Float) {
                                    if (!filter.accept(text, noSpeechProbability)) return
                                    val offsetMs = chunkStart * 1000 / SAMPLE_RATE
                                    val segment = TranscriptSegment(offsetMs + t0 * 10, offsetMs + t1 * 10, text.trim())
                                    writer.append(segment)
                                    onSegment(segment)
                                }
                            }
                            val status = WhisperNative.nativeTranscribe(handle, chunk, spec.threads, language, prompt, callback)
                            ensureActive()
                            if (status == 1) throw CancellationException("Transcription cancelled")
                            if (status != 0) throw TranscriptionException("Whisper failed on the audio at ${TranscriptFormat.timestamp(chunkStart * 1000 / SAMPLE_RATE)} (code $status).")
                        }
                        writer.checkpoint()
                        start += length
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
