package com.lectra.app.media

import java.io.File
import java.util.Properties

/**
 * Persistent checkpoint of one job, stored next to its work files. If Android
 * stops the process, the job can be resumed: finished steps are skipped and
 * the transcription continues from [transcriptNextSample]. It holds no token,
 * cookie or URL query; the source is a local content URI chosen by the user.
 */
data class JobCheckpoint(
    val jobId: String,
    val title: String,
    val sourceUri: String,
    val displayName: String,
    val outputs: Set<MediaOutput>,
    val durationUs: Long,
    val modelId: String? = null,
    val completed: Set<MediaOutput> = emptySet(),
    val transcriptNextSample: Long = 0,
    val transcriptSegments: Int = 0,
) {
    /** Fraction of the whole job already done, for the "interrupted" summary. */
    val transcriptProgress: Float
        get() = if (durationUs <= 0) 0f else (transcriptNextSample * 1_000_000.0 / 16_000 / durationUs).toFloat().coerceIn(0f, 1f)

    fun save(file: File) {
        val p = Properties()
        p["version"] = "1"
        p["jobId"] = jobId
        p["title"] = title
        p["sourceUri"] = sourceUri
        p["displayName"] = displayName
        p["outputs"] = outputs.joinToString(",") { it.name }
        p["durationUs"] = durationUs.toString()
        modelId?.let { p["modelId"] = it }
        p["completed"] = completed.joinToString(",") { it.name }
        p["transcriptNextSample"] = transcriptNextSample.toString()
        p["transcriptSegments"] = transcriptSegments.toString()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { out ->
            p.store(out, "Lectra job checkpoint")
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        const val FILE_NAME = "checkpoint.properties"

        /** Returns null for a missing, partial or unknown-version checkpoint. */
        fun load(file: File): JobCheckpoint? = runCatching {
            val p = Properties()
            file.inputStream().use { p.load(it) }
            if (p.getProperty("version") != "1") return null
            fun outputs(key: String) = p.getProperty(key).orEmpty().split(',').filter { it.isNotBlank() }
                .mapNotNull { name -> MediaOutput.entries.firstOrNull { it.name == name } }.toSet()
            JobCheckpoint(
                jobId = p.getProperty("jobId")!!,
                title = p.getProperty("title").orEmpty(),
                sourceUri = p.getProperty("sourceUri")!!,
                displayName = p.getProperty("displayName").orEmpty(),
                outputs = outputs("outputs"),
                durationUs = p.getProperty("durationUs")!!.toLong(),
                modelId = p.getProperty("modelId"),
                completed = outputs("completed"),
                transcriptNextSample = p.getProperty("transcriptNextSample", "0").toLong(),
                transcriptSegments = p.getProperty("transcriptSegments", "0").toInt(),
            ).takeIf { it.outputs.isNotEmpty() && it.durationUs > 0 }
        }.getOrNull()
    }
}
