package com.lectra.app.work

import android.content.Context
import com.lectra.app.acquisition.RecordingAcquisition
import com.lectra.app.media.MediaPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Properties

/**
 * Persistent queue and history: one small properties file per job in
 * `files/jobs/` (app-private, excluded from backups), written atomically.
 * A database would be more than this needs: there are tens of jobs, not
 * thousands, and each is read and written whole.
 */
class JobRepository private constructor(private val dir: File, private val pipeline: MediaPipeline) {
    private val _jobs = MutableStateFlow<List<JobRecord>>(emptyList())
    val jobs: StateFlow<List<JobRecord>> = _jobs.asStateFlow()
    private val mutex = Mutex()

    private fun load() {
        dir.mkdirs()
        val loaded = dir.listFiles { f -> f.name.endsWith(SUFFIX) }.orEmpty().mapNotNull { file ->
            runCatching { Properties().apply { file.inputStream().use { load(it) } } }.getOrNull()
                ?.let(JobRecordCodec::decode)
        }
        // A new process means no job can be running: recover those Android stopped.
        val recovered = loaded.map { job ->
            JobQueue.recoverAfterRestart(job, pipeline.hasCheckpoint(job.id) || RecordingAcquisition.hasPartial(job)).also { if (it != job) write(it) }
        }
        // Interrupted jobs from Phase 5 (checkpoint only, no record) join the history.
        val known = recovered.map { it.id }.toSet()
        val migrated = pipeline.resumableJobs().filter { it.jobId !in known }.map { cp ->
            JobRecord(
                id = cp.jobId, title = cp.title, sourceUri = cp.sourceUri, displayName = cp.displayName,
                outputs = cp.outputs, durationUs = cp.durationUs, allowModelDownload = true,
                status = JobStatus.INTERRUPTED, createdAt = System.currentTimeMillis(),
                message = "The phone stopped Lectra. The work done so far is saved.",
            ).also(::write)
        }
        _jobs.value = sort(recovered + migrated)
    }

    fun get(id: String): JobRecord? = _jobs.value.firstOrNull { it.id == id }

    suspend fun add(record: JobRecord): JobRecord = mutate {
        val added = record.copy(order = JobQueue.nextOrder(_jobs.value))
        write(added)
        _jobs.value = sort(_jobs.value.filterNot { it.id == added.id } + added)
        added
    }

    /** Applies [transform] to one job and saves it. Returns the new record. */
    suspend fun update(id: String, transform: (JobRecord) -> JobRecord): JobRecord? = mutate {
        val current = get(id) ?: return@mutate null
        val next = transform(current)
        write(next)
        _jobs.value = sort(_jobs.value.map { if (it.id == id) next else it })
        next
    }

    suspend fun move(id: String, delta: Int) = mutate {
        val changed = JobQueue.move(_jobs.value, id, delta)
        changed.forEach(::write)
        val byId = changed.associateBy { it.id }
        _jobs.value = sort(_jobs.value.map { byId[it.id] ?: it })
    }

    /** Removes a job from the history. Its output files are not touched. */
    suspend fun remove(id: String) = mutate {
        File(dir, id + SUFFIX).delete()
        _jobs.value = _jobs.value.filterNot { it.id == id }
    }

    private suspend fun <T> mutate(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    private fun write(record: JobRecord) {
        require(record.id.matches(JOB_ID)) { "Invalid job id" }
        val file = File(dir, record.id + SUFFIX)
        val tmp = File(dir, record.id + SUFFIX + ".tmp")
        tmp.outputStream().use { out ->
            JobRecordCodec.encode(record).store(out, "Lectra job")
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun sort(list: List<JobRecord>) = list.sortedByDescending { it.createdAt }

    companion object {
        private const val SUFFIX = ".job"
        private val JOB_ID = Regex("[0-9a-f-]{36}")

        @Volatile
        private var instance: JobRepository? = null

        /** Process-wide repository, loaded from disk on first use (off the main thread). */
        suspend fun get(context: Context): JobRepository = instance ?: withContext(Dispatchers.IO) {
            synchronized(this@Companion) {
                instance ?: JobRepository(File(context.applicationContext.filesDir, "jobs"), MediaPipeline(context.applicationContext))
                    .also { it.load(); instance = it }
            }
        }
    }
}
