package com.lectra.app.ui.transcript

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.lectra.app.drive.AuthRequired
import com.lectra.app.drive.DriveApi
import com.lectra.app.drive.DriveEnvironment
import com.lectra.app.drive.UploadStop
import com.lectra.app.work.JobOutputRef
import com.lectra.app.work.JobRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Reads and shares a transcript from the phone, or from Google Drive when the
 * phone copy was deleted after a verified upload. A Drive copy is downloaded
 * only into memory, or into the private cache for sharing.
 */
object TranscriptAccess {
    private const val MAX_BYTES = 8L * 1024 * 1024

    sealed interface Text {
        data class Ready(val text: String, val fromDrive: Boolean = false) : Text
        data class Unavailable(val reason: String) : Text
    }

    suspend fun load(context: Context, job: JobRecord, file: JobOutputRef): Text = withContext(Dispatchers.IO) {
        if (!file.localDeleted) {
            readLocal(context, file)?.let { return@withContext Text.Ready(it) }
        }
        val id = file.driveFileId ?: return@withContext Text.Unavailable("This transcript file is no longer available. It may have been moved or deleted.")
        val email = job.googleAccount ?: return@withContext Text.Unavailable("The Google account of this lecture is not connected.")
        try {
            val token = DriveEnvironment.tokens(context).token(email)
            val out = ByteArrayOutputStream()
            DriveApi(token, DriveEnvironment.transport(context)).download(id, out, MAX_BYTES)
            Text.Ready(out.toString(Charsets.UTF_8.name()), fromDrive = true)
        } catch (e: AuthRequired) {
            Text.Unavailable("Reconnect Google Drive (Settings) to open this transcript.")
        } catch (e: UploadStop) {
            Text.Unavailable(e.message ?: "Google Drive is not available.")
        } catch (e: Exception) {
            Text.Unavailable("The transcript could not be downloaded from Google Drive (${e.javaClass.simpleName}).")
        }
    }

    /** Opens Android's share sheet for the transcript (a cache copy when it is only on Drive). */
    fun share(context: Context, file: JobOutputRef, text: String) {
        val uri: Uri = if (!file.localDeleted) {
            file.contentUri.toUri()
        } else {
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val copy = File(dir, file.fileName.ifBlank { "Transcript.txt" })
            copy.writeText(text, Charsets.UTF_8)
            FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.fileName)
            clipData = ClipData.newRawUri(file.fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share transcript"))
    }

    private fun readLocal(context: Context, file: JobOutputRef): String? = runCatching {
        context.contentResolver.openInputStream(file.contentUri.toUri())?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (out.size() < MAX_BYTES) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), MAX_BYTES - out.size()).toInt())
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }.getOrNull()
}
