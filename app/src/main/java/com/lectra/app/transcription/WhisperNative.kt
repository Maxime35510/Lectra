package com.lectra.app.transcription

/** Thin JNI binding to whisper.cpp (see app/src/main/cpp/whisper_jni.cpp). */
object WhisperNative {
    interface Callback {
        /** Progress of the current [nativeTranscribe] call, 0 to 100. */
        fun onProgress(progress: Int)

        /** A new segment; times are centiseconds relative to the samples passed in. */
        fun onSegment(t0: Long, t1: Long, text: String, noSpeechProbability: Float)
    }

    init {
        System.loadLibrary("lectra_whisper")
    }

    /** Returns a handle, or 0 when the model cannot be loaded. */
    external fun nativeInit(modelPath: String): Long

    external fun nativeFree(handle: Long)

    /** Makes the running (or next) [nativeTranscribe] return as soon as possible. */
    external fun nativeAbort(handle: Long)

    external fun nativeIsMultilingual(handle: Long): Boolean

    external fun nativeSystemInfo(): String

    /** Transcribes the first [sampleCount] samples. 0 = success, 1 = aborted, other values = failure. */
    external fun nativeTranscribe(
        handle: Long,
        samples: FloatArray,
        sampleCount: Int,
        threads: Int,
        language: String,
        prompt: String,
        callback: Callback,
    ): Int
}
