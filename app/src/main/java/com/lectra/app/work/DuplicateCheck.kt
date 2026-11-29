package com.lectra.app.work

import java.security.MessageDigest

/**
 * Prevents processing the same lecture twice. Pure Kotlin, unit-tested.
 *
 * A local file is identified by its content, not its name: SHA-256 over its
 * size and its first and last mebibyte ([ContentFingerprint]). Renaming or
 * sharing the same file again gives the same fingerprint. A Blackboard
 * recording is identified by account and recording ID.
 */
object DuplicateCheck {
    sealed interface Result {
        /** Nothing similar: the job can be added. */
        data object None : Result

        /** The same source is already waiting, running or uploading: adding it again is refused. */
        data class InProgress(val job: JobRecord) : Result

        /** The same source was already processed with these outputs: the user confirms before processing it again. */
        data class AlreadyDone(val job: JobRecord) : Result
    }

    /**
     * Identity of a Blackboard recording job: institution, account and
     * recording. PSB Academy keeps the format of the jobs created before
     * multi-institution support, so its existing history still prevents
     * duplicates; every other institution's identity includes its ID.
     */
    fun recording(institutionId: String, accountKey: String, recordingId: String): String =
        if (institutionId == com.lectra.app.institution.KnownInstitutions.PSB_ACADEMY_ID) "recording:$accountKey:${recordingId.lowercase()}"
        else "recording:$institutionId:$accountKey:${recordingId.lowercase()}"

    fun find(jobs: List<JobRecord>, fingerprint: String?, outputs: Set<com.lectra.app.media.MediaOutput>): Result {
        if (fingerprint.isNullOrBlank()) return Result.None
        val same = jobs.filter { it.fingerprint == fingerprint }
        same.filter { it.status.isActive }.maxByOrNull { it.createdAt }?.let { return Result.InProgress(it) }
        // Only a finished job that still has every requested output, complete, counts.
        val done = same.filter { job ->
            job.status == JobStatus.COMPLETED &&
                outputs.all { wanted -> job.results.any { it.output == wanted && !it.partial } }
        }.maxByOrNull { it.finishedAt ?: it.createdAt }
        return done?.let { Result.AlreadyDone(it) } ?: Result.None
    }
}

object ContentFingerprint {
    const val SAMPLE_BYTES = 1024 * 1024

    /**
     * [head] is the start of the file and [tail] its end (each at most
     * [SAMPLE_BYTES]); [size] is the total length, or null when unknown.
     */
    fun of(size: Long?, head: ByteArray, tail: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update((size ?: -1L).toString().toByteArray(Charsets.US_ASCII))
        digest.update(0)
        digest.update(head)
        digest.update(0)
        digest.update(tail)
        return "file:" + digest.digest().take(16).joinToString("") { "%02x".format(it) }
    }
}
