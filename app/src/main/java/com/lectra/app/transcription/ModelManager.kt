package com.lectra.app.transcription

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads Whisper models over HTTPS into app-private storage, never into
 * the APK. A download resumes after an interruption and is installed only
 * when its size and SHA-256 match the pinned values.
 */
class ModelManager(context: Context) {
    private val dir = File(context.filesDir, "models").apply { mkdirs() }

    fun file(model: WhisperModel) = File(dir, model.fileName)
    private fun partFile(model: WhisperModel) = File(dir, model.fileName + ".part")

    fun isInstalled(model: WhisperModel): Boolean = file(model).length() == model.sizeBytes

    fun partialBytes(model: WhisperModel): Long = partFile(model).length()

    fun delete(model: WhisperModel) {
        file(model).delete()
        partFile(model).delete()
    }

    fun freeBytes(): Long = StatFs(dir.absolutePath).availableBytes

    suspend fun download(model: WhisperModel, onProgress: (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        if (isInstalled(model)) return@withContext
        val part = partFile(model)
        if (part.length() > model.sizeBytes) part.delete()
        val needed = model.sizeBytes - part.length() + SAFETY_MARGIN_BYTES
        if (freeBytes() < needed) throw ModelException("Not enough free space to download ${model.displayName}.")

        val url = URL(model.url)
        check(url.protocol == "https" && url.host == WhisperModel.DOWNLOAD_HOST)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true // HTTPS to HTTPS only (CDN)
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Lectra")
            var offset = part.length()
            if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                offset = 0 // the server ignored the range: start again
            } else if (code != HttpURLConnection.HTTP_PARTIAL) {
                throw ModelException("The model server answered HTTP $code.")
            }
            if (connection.url.protocol != "https") throw ModelException("Insecure redirect refused.")
            connection.inputStream.use { input ->
                FileOutputStream(part, offset > 0).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var done = offset
                    var lastReport = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (done > model.sizeBytes) throw ModelException("The model is larger than expected.")
                        if (done - lastReport >= 1_000_000) {
                            lastReport = done
                            onProgress(done, model.sizeBytes)
                        }
                    }
                    output.fd.sync()
                }
            }
        } catch (e: java.io.IOException) {
            throw ModelException("Download interrupted (${e.javaClass.simpleName}). It will resume next time.", e)
        } finally {
            connection.disconnect()
        }
        if (part.length() != model.sizeBytes) throw ModelException("Download incomplete. It will resume next time.")
        val hash = sha256(part)
        if (!hash.equals(model.sha256, ignoreCase = true)) {
            part.delete()
            throw ModelException("The downloaded model failed its SHA-256 check and was deleted.")
        }
        if (!part.renameTo(file(model))) throw ModelException("The model could not be installed.")
        onProgress(model.sizeBytes, model.sizeBytes)
    }

    /** Re-checks an installed model before it is loaded. */
    suspend fun verify(model: WhisperModel): Boolean = withContext(Dispatchers.IO) {
        val f = file(model)
        f.length() == model.sizeBytes && sha256(f).equals(model.sha256, ignoreCase = true)
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private companion object {
        const val SAFETY_MARGIN_BYTES = 64L * 1024 * 1024
    }
}

class ModelException(message: String, cause: Throwable? = null) : Exception(message, cause)
