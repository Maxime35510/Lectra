package com.lectra.app.catalog

import android.content.Context
import java.io.File
import java.util.Properties

/**
 * One [CatalogSnapshot] file per Blackboard account in `files/catalog/`
 * (app-private, excluded from backups). Course names and recording titles
 * never leave the phone.
 */
class CatalogStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "catalog")

    /** Blocking: call off the main thread. */
    fun load(accountKey: String): CatalogSnapshot {
        val file = file(accountKey)
        if (!file.isFile) return CatalogSnapshot()
        return runCatching { Properties().apply { file.inputStream().use { load(it) } } }.getOrNull()
            ?.let(CatalogCodec::decode) ?: CatalogSnapshot()
    }

    /** Blocking: call off the main thread. Atomic replace. */
    fun save(accountKey: String, snapshot: CatalogSnapshot) {
        dir.mkdirs()
        val file = file(accountKey)
        val tmp = File(dir, file.name + ".tmp")
        tmp.outputStream().use { out ->
            CatalogCodec.encode(snapshot).store(out, "Lectra catalog")
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    /** Account whose catalog was shown last, to display it at once on the next visit. */
    fun lastAccount(): String? = runCatching { File(dir, LAST).readText().trim() }.getOrNull()
        ?.takeIf { it == AccountKey.UNKNOWN || it.matches(KEY) }

    fun setLastAccount(accountKey: String) {
        dir.mkdirs()
        File(dir, LAST).writeText(accountKey)
    }

    private fun file(accountKey: String): File {
        require(accountKey == AccountKey.UNKNOWN || accountKey.matches(KEY)) { "Invalid account key" }
        return File(dir, "$accountKey.catalog")
    }

    private companion object {
        const val LAST = "last_account"
        val KEY = Regex("[0-9a-f]{16}")
    }
}
