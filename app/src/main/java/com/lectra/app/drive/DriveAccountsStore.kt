package com.lectra.app.drive

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Properties

data class DriveAccounts(val accounts: List<DriveAccount> = emptyList(), val active: String? = null) {
    val activeAccount: DriveAccount? get() = accounts.firstOrNull { it.email.equals(active, ignoreCase = true) }
    fun find(email: String?): DriveAccount? = accounts.firstOrNull { it.email.equals(email, ignoreCase = true) }
}

/**
 * Connected Google accounts in `files/drive/accounts.properties`
 * (app-private, excluded from backups). Only emails, names and folder IDs:
 * tokens stay in Google Play services and are never written by Lectra.
 */
class DriveAccountsStore private constructor(private val file: File) {
    private val _state = MutableStateFlow(DriveAccounts())
    val state: StateFlow<DriveAccounts> = _state.asStateFlow()
    private val mutex = Mutex()

    private fun load() {
        val p = runCatching { Properties().apply { file.inputStream().use { load(it) } } }.getOrNull() ?: return
        val (accounts, active) = DriveAccountsCodec.decode(p)
        _state.value = DriveAccounts(accounts, active)
    }

    suspend fun upsert(account: DriveAccount, makeActive: Boolean) = mutate { DriveAccountsOps.upsert(it, account, makeActive) }
    suspend fun setActive(email: String) = mutate { DriveAccountsOps.setActive(it, email) }
    suspend fun setFolder(email: String, folderId: String?, folderName: String?) = mutate { DriveAccountsOps.setFolder(it, email, folderId, folderName) }
    suspend fun setDefaultFolder(email: String, folderId: String) = mutate { DriveAccountsOps.setDefaultFolder(it, email, folderId) }
    suspend fun remove(email: String) = mutate { DriveAccountsOps.remove(it, email) }

    private suspend fun mutate(transform: (DriveAccounts) -> DriveAccounts) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val next = transform(_state.value)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { out ->
                DriveAccountsCodec.encode(next.accounts, next.active).store(out, "Lectra Google accounts")
                out.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            _state.value = next
        }
    }

    companion object {
        @Volatile
        private var instance: DriveAccountsStore? = null

        suspend fun get(context: Context): DriveAccountsStore = instance ?: withContext(Dispatchers.IO) {
            synchronized(this@Companion) {
                instance ?: DriveAccountsStore(File(context.applicationContext.filesDir, "drive/accounts.properties")).also {
                    it.load()
                    instance = it
                }
            }
        }
    }
}
