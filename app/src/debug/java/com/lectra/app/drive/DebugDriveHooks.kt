package com.lectra.app.drive

import android.content.Context
import java.io.File

/**
 * Debug builds only. The simulated Google Drive is active only while the file
 * `files/debug_simulated_drive` exists (created by a developer over ADB for
 * tests). Lectra then shows "Simulated Google Drive" in Settings and on New
 * lecture. Release builds compile src/release instead, which has no
 * simulation at all.
 *
 * Scenario switches (files next to it, read on every request):
 * `debug_sim_auth_expired` (tokens rejected, Google "needs the user"),
 * `debug_sim_quota` (content: bytes allowed per account),
 * `debug_sim_drop_chunks` (content: number of chunk uploads that lose the connection).
 */
object DebugDriveHooks {
    @Volatile
    private var instance: SimulatedGoogle? = null

    fun simulated(context: Context): SimulatedDrive? {
        val dir = context.filesDir
        if (!File(dir, "debug_simulated_drive").exists()) return null
        return instance ?: synchronized(this) {
            instance ?: SimulatedGoogle(dir).also { instance = it }
        }
    }
}

private class SimulatedGoogle(private val dir: File) : SimulatedDrive {
    private val server = FakeDriveServer(File(dir, "debug_simulated_drive.store"))

    override val transport: DriveTransport = object : DriveTransport {
        override suspend fun execute(request: HttpRequest, maxResponseBytes: Long): HttpResponse {
            applyScenarios()
            return server.execute(request, maxResponseBytes)
        }
    }

    override val tokens: DriveTokens = object : DriveTokens {
        override suspend fun token(email: String): String {
            if (File(dir, "debug_sim_auth_expired").exists()) throw AuthRequired()
            return server.issueToken(email)
        }

        override suspend fun invalidate(token: String) = Unit
    }

    override fun nextAccount(connected: List<String>): String =
        server.accounts.map { it.email }.firstOrNull { it !in connected } ?: server.accounts.first().email

    override fun tokenFor(email: String): String = server.issueToken(email)

    override fun pickFolder(email: String): String =
        server.files.values.firstOrNull { it.owner == email && it.appProperties["simulatedPicker"] == "true" && !it.trashed }?.id
            ?: server.createUserFolder(email, "Simulated course folder", props = mapOf("simulatedPicker" to "true")).id

    private fun applyScenarios() {
        if (File(dir, "debug_sim_auth_expired").exists()) server.accounts.forEach { server.expireTokens(it.email) }
        File(dir, "debug_sim_quota").takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()?.let { server.quotaBytes = it }
            ?: run { server.quotaBytes = Long.MAX_VALUE }
        val drops = File(dir, "debug_sim_drop_chunks")
        val n = drops.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 0
        if (n > 0 && server.chunkFailures.isEmpty()) {
            repeat(n) { server.chunkFailures.addLast(FakeDriveServer.ChunkFailure.DROP_BEFORE_STORE) }
            drops.delete()
        }
    }
}
