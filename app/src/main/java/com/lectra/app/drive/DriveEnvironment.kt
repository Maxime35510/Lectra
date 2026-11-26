package com.lectra.app.drive

import android.content.Context
import androidx.core.net.toUri

/**
 * A simulated Google account and Drive, compiled only into debug builds and
 * only active when a test switches it on (see DebugDriveHooks in src/debug).
 * Release builds contain no implementation: they can never simulate a
 * connected account or a successful upload.
 */
interface SimulatedDrive {
    val transport: DriveTransport
    val tokens: DriveTokens

    /** Email of the next fictitious account offered by the simulated account chooser. */
    fun nextAccount(connected: List<String>): String
    fun tokenFor(email: String): String

    /** Simulated Drive Picker: ID of a folder "chosen" by the fictitious user. */
    fun pickFolder(email: String): String
}

/** Chooses real Google (Play services + HTTPS) or the debug-only simulation. */
object DriveEnvironment {
    fun simulated(context: Context): SimulatedDrive? = DebugDriveHooks.simulated(context.applicationContext)

    fun transport(context: Context): DriveTransport = simulated(context)?.transport ?: HttpsTransport

    fun tokens(context: Context): DriveTokens = simulated(context)?.tokens ?: PlayServicesTokens(context.applicationContext)

    fun localFiles(context: Context): LocalFiles = LocalFiles { ref ->
        context.contentResolver.openInputStream(ref.contentUri.toUri())
            ?: throw UploadFailed("The file ${ref.fileName} is no longer on the phone.")
    }
}

/** Access tokens from Google Play services; [AuthRequired] when Google needs the user. */
class PlayServicesTokens(private val context: Context) : DriveTokens {
    override suspend fun token(email: String): String = when (val outcome = DriveAuth.token(context, email)) {
        is AuthOutcome.Granted -> outcome.accessToken
        is AuthOutcome.NeedsUser -> throw AuthRequired()
        is AuthOutcome.Failed -> throw UploadInterrupted(outcome.message)
    }

    override suspend fun invalidate(token: String) = DriveAuth.clearToken(context, token)
}
