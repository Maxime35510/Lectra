package com.lectra.app.transcription

/**
 * Whisper models Lectra can download. Files come from the whisper.cpp project
 * on Hugging Face at a pinned revision. Each file is verified against its
 * SHA-256 before use, so a modified or truncated file is never loaded.
 */
data class WhisperModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val englishOnly: Boolean,
    val note: String,
) {
    val url: String get() = "$BASE_URL/$fileName"

    companion object {
        /** Pinned revision of huggingface.co/ggerganov/whisper.cpp. */
        const val REVISION = "5359861c739e955e79d9a303bcbc70fb988958b1"
        const val DOWNLOAD_HOST = "huggingface.co"
        private const val BASE_URL = "https://$DOWNLOAD_HOST/ggerganov/whisper.cpp/resolve/$REVISION"
    }
}

object WhisperModels {
    val all: List<WhisperModel> = listOf(
        WhisperModel(
            "tiny.en-q5_1", "Tiny (English)", "ggml-tiny.en-q5_1.bin", 32_166_155,
            "c77c5766f1cef09b6b7d47f21b546cbddd4157886b3b5d6d4f709e91e66c7c2b", true,
            "Fastest, least accurate",
        ),
        WhisperModel(
            "base.en-q5_1", "Base (English)", "ggml-base.en-q5_1.bin", 59_721_011,
            "4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f", true,
            "Balanced",
        ),
        WhisperModel(
            "small.en-q5_1", "Small (English)", "ggml-small.en-q5_1.bin", 190_098_681,
            "bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30", true,
            "Most accurate, slowest",
        ),
        WhisperModel(
            "base-q5_1", "Base (multilingual)", "ggml-base-q5_1.bin", 59_707_625,
            "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898", false,
            "Other languages, auto-detection",
        ),
        WhisperModel(
            "small-q5_1", "Small (multilingual)", "ggml-small-q5_1.bin", 190_085_487,
            "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb", false,
            "Other languages, more accurate",
        ),
    )

    fun byId(id: String): WhisperModel? = all.firstOrNull { it.id == id }
}

/** Options chosen by the user for one transcription. */
data class TranscriptionSpec(
    val modelId: String,
    /** "en", "fr"… or "auto" (multilingual models only). */
    val language: String,
    /** Spelling hints for technical vocabulary, sent as Whisper's initial prompt. */
    val vocabularyPrompt: String,
    val threads: Int,
    /** Lecture details written in the transcript header. */
    val metadata: TranscriptMetadata = TranscriptMetadata(),
) {
    companion object {
        const val MAX_PROMPT_LENGTH = 300
        const val DEFAULT_PROMPT =
            "University lecture on Python programming, Cyber Security, algorithms and data structures."

        fun normalizedPrompt(raw: String): String =
            raw.replace(Regex("[\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(MAX_PROMPT_LENGTH)

        fun languageFor(model: WhisperModel, requested: String): String =
            if (model.englishOnly) "en" else requested.takeIf { it.matches(Regex("auto|[a-z]{2}")) } ?: "auto"
    }
}
