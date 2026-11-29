package com.lectra.app.institution

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Properties

/**
 * Institution Manager: the persisted [InstitutionRegistry]
 * (`files/institutions/registry.properties`, app-private, excluded from
 * backups) and each institution's own data folder
 * (`files/institutions/<id>/`, holding its catalog cache).
 *
 * Process-wide, shared by the screens and the background service. The first
 * load migrates an earlier single-institution install ([InstitutionMigration]).
 * Each change is written atomically before it is published.
 */
object InstitutionManager {
    private const val DIR = "institutions"
    private const val FILE = "registry.properties"
    private val lock = Any()
    private val _state = MutableStateFlow<InstitutionRegistry?>(null)

    /** Null until loaded. */
    val state: StateFlow<InstitutionRegistry?> = _state.asStateFlow()

    /** Loads (and migrates, the first time) off the main thread. */
    suspend fun ensureLoaded(context: Context): InstitutionRegistry = _state.value ?: withContext(Dispatchers.IO) { load(context) }

    /** Blocking load; returns the cached registry once loaded. */
    fun load(context: Context): InstitutionRegistry = _state.value ?: synchronized(lock) {
        _state.value ?: run {
            val app = context.applicationContext
            val file = registryFile(app)
            val stored = if (file.isFile) {
                runCatching { Properties().apply { file.inputStream().use(::load) } }.getOrNull()?.let(InstitutionRegistryCodec::decode)
            } else {
                null
            }
            val registry = stored ?: migrate(app)
            _state.value = registry
            registry
        }
    }

    /** Applies [change] and saves the result. Blocking: call off the main thread. */
    fun update(context: Context, change: (InstitutionRegistry) -> InstitutionRegistry): InstitutionRegistry = synchronized(lock) {
        val current = load(context)
        val next = change(current)
        if (next != current) {
            write(context.applicationContext, next)
            _state.value = next
        }
        next
    }

    /** Folder of one institution's own data (catalog cache). */
    fun institutionDir(context: Context, id: String): File {
        require(InstitutionIds.isValid(id)) { "Invalid institution id" }
        return File(File(context.applicationContext.filesDir, DIR), id)
    }

    fun catalogDir(context: Context, id: String): File = File(institutionDir(context, id), "catalog")

    /** Deletes an institution's own data folder (catalog cache). Files, jobs and accounts are elsewhere and kept. */
    fun deleteInstitutionData(context: Context, id: String) {
        institutionDir(context, id).deleteRecursively()
    }

    private fun registryFile(context: Context) = File(File(context.filesDir, DIR), FILE)

    /**
     * No registry yet: a new install starts empty; an earlier install becomes
     * PSB Academy's. The catalog folder is moved first and the registry
     * written last, so an interrupted migration simply runs again.
     */
    private fun migrate(context: Context): InstitutionRegistry {
        val files = context.filesDir
        val legacyCatalog = File(files, "catalog")
        val evidence = InstitutionMigration.Evidence(
            catalog = legacyCatalog.isDirectory,
            jobs = File(files, "jobs").listFiles()?.isNotEmpty() == true,
            personalUse = File(files, "personal_use.properties").isFile,
            webViewData = File(context.dataDir, "app_webview").isDirectory,
        )
        val registry = InstitutionMigration.initialRegistry(evidence, System.currentTimeMillis())
        registry.active?.let { psb ->
            if (legacyCatalog.isDirectory) {
                val target = catalogDir(context, psb.id)
                target.parentFile?.mkdirs()
                if (!target.exists() && !legacyCatalog.renameTo(target)) {
                    // Different volume or refused rename: copy, then remove the old folder.
                    legacyCatalog.copyRecursively(target, overwrite = false)
                    legacyCatalog.deleteRecursively()
                }
            }
        }
        write(context, registry)
        MigrationLog.done(evidence, registry)
        return registry
    }

    private fun write(context: Context, registry: InstitutionRegistry) {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val target = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        tmp.outputStream().use { out ->
            InstitutionRegistryCodec.encode(registry).store(out, "Lectra institutions")
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }
}

/** Debug builds only: what the migration found, as categories (no names, hosts or paths). */
private object MigrationLog {
    fun done(evidence: InstitutionMigration.Evidence, registry: InstitutionRegistry) {
        if (!com.lectra.app.BuildConfig.DEBUG) return
        android.util.Log.i(
            "LectraInstitution",
            "registry created: earlier install=${evidence.any} (catalog=${evidence.catalog} jobs=${evidence.jobs} " +
                "personalUse=${evidence.personalUse} webView=${evidence.webViewData}); institutions=${registry.institutions.size}",
        )
    }
}
