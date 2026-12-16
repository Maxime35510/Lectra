package com.lectra.app.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.StatFs
import android.os.Process
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.lectra.app.media.MediaException
import com.lectra.app.media.MediaFormatting
import com.lectra.app.util.FileNames
import com.lectra.app.work.ContentFingerprint
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * Files received from Android's Share menu.
 *
 * A shared file comes with a temporary read grant that ends with the
 * receiving screen, while a job may run later in the background, resume after
 * the phone stopped Lectra, or be retried. Lectra therefore copies the file
 * into its private storage (`files/imports/<id>/`, excluded from backups). The
 * copy is deleted when the job is completed, cancelled or removed from the
 * history, and at start-up when no job refers to it any more.
 *
 * Shared URIs are untrusted: only `content://` URIs from other apps are
 * accepted (never `file://`, never Lectra's own provider), the copy is
 * bounded by the free space, and the name is sanitised.
 */
object SharedImports {
    private const val DIR = "imports"
    private const val MARGIN_BYTES = 256L * 1024 * 1024
    private const val MAX_NAME_LENGTH = 200

    fun dir(context: Context): File = File(context.filesDir, DIR)

    /** True for a URI Lectra may read from another app's share. */
    fun isAcceptableShare(context: Context, uri: Uri): Boolean =
        uri.scheme == ContentResolver.SCHEME_CONTENT &&
            !uri.authority.isNullOrBlank() &&
            !uri.authority!!.startsWith(context.packageName) &&
            context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

    /** True when [uri] is a private copy made by [copy]. */
    fun isPrivateCopy(context: Context, uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_FILE) return false
        val path = uri.path ?: return false
        val root = dir(context).canonicalFile
        return runCatching { File(path).canonicalFile.startsWith(root) }.getOrDefault(false)
    }

    /** Display name and size of a content or private-copy URI. */
    fun nameAndSize(resolver: ContentResolver, uri: Uri): Pair<String, Long?> {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = File(uri.path.orEmpty())
            return file.name.take(MAX_NAME_LENGTH) to file.length().takeIf { file.isFile }
        }
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIndex = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = c.getColumnIndex(OpenableColumns.SIZE)
                    val name = if (nameIndex >= 0) c.getString(nameIndex) else null
                    val size = if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else null
                    return (name ?: "media").take(MAX_NAME_LENGTH) to size?.takeIf { it >= 0 }
                }
            }
        }
        return "media" to null
    }

    /**
     * Copies a shared file into private storage and returns its `file://` URI.
     * The copy keeps a sanitised version of the original name, so titles and
     * extensions stay meaningful.
     */
    suspend fun copy(context: Context, uri: Uri, onProgress: (Float) -> Unit = {}): Uri {
        if (!isAcceptableShare(context, uri)) throw MediaException("Lectra cannot read this shared item.")
        val resolver = context.contentResolver
        val (name, size) = nameAndSize(resolver, uri)
        val root = dir(context).apply { mkdirs() }
        val free = StatFs(root.absolutePath).availableBytes
        if (size != null && size + MARGIN_BYTES > free) {
            throw MediaException("Not enough free space to import this file: ${MediaFormatting.bytes(size)} needed, ${MediaFormatting.bytes(free)} free.")
        }
        val ext = FileNames.extension(name)
        val folder = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        val target = File(folder, FileNames.sanitizeBase(name) + if (ext.isEmpty()) "" else ".$ext")
        try {
            val input = resolver.openInputStream(uri) ?: throw MediaException("The shared file could not be opened.")
            input.use { copyBounded(it, target, size, free - MARGIN_BYTES, onProgress) }
            if (target.length() == 0L) throw MediaException("The shared file is empty.")
            return target.toUri()
        } catch (t: Throwable) {
            folder.deleteRecursively()
            if (t is SecurityException) throw MediaException("Lectra is not allowed to read this shared file.")
            throw t
        }
    }

    private suspend fun copyBounded(input: InputStream, target: File, size: Long?, limit: Long, onProgress: (Float) -> Unit) {
        val buffer = ByteArray(256 * 1024)
        var copied = 0L
        target.outputStream().use { out ->
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                copied += n
                if (copied > limit) throw MediaException("Not enough free space to import this file.")
                out.write(buffer, 0, n)
                if (size != null && size > 0) onProgress((copied.toFloat() / size).coerceIn(0f, 1f))
            }
            out.fd.sync()
        }
    }

    /** Content fingerprint for duplicate detection: reads at most 2 MiB. */
    fun fingerprint(context: Context, uri: Uri, size: Long?): String? = runCatching {
        val resolver = context.contentResolver
        val sample = ContentFingerprint.SAMPLE_BYTES
        val head = resolver.openInputStream(uri)?.use { readUpTo(it, sample) } ?: return null
        val tail = if (size != null && size > sample) {
            resolver.openInputStream(uri)?.use { s ->
                var toSkip = size - sample
                while (toSkip > 0) {
                    val skipped = s.skip(toSkip)
                    if (skipped <= 0) break
                    toSkip -= skipped
                }
                readUpTo(s, sample)
            } ?: ByteArray(0)
        } else {
            ByteArray(0)
        }
        ContentFingerprint.of(size, head, tail)
    }.getOrNull()

    private fun readUpTo(input: InputStream, max: Int): ByteArray {
        val out = ByteArray(max)
        var total = 0
        while (total < max) {
            val n = input.read(out, total, max - total)
            if (n < 0) break
            total += n
        }
        return out.copyOf(total)
    }

    /** Deletes the private copy behind [uriString], if it is one. */
    fun delete(context: Context, uriString: String) {
        val uri = uriString.toUri()
        if (!isPrivateCopy(context, uri)) return
        File(uri.path!!).parentFile?.takeIf { it.parentFile?.canonicalFile == dir(context).canonicalFile }?.deleteRecursively()
    }

    /** Removes copies that no job refers to (for example after the job was removed while Lectra was stopped). */
    fun deleteUnreferenced(context: Context, referencedSources: Collection<String>) {
        val keep = referencedSources.mapNotNull { s ->
            s.toUri().takeIf { isPrivateCopy(context, it) }?.path?.let { File(it).parentFile?.canonicalFile }
        }.toSet()
        dir(context).listFiles().orEmpty().filter { it.canonicalFile !in keep }.forEach { it.deleteRecursively() }
    }

    fun totalBytes(context: Context): Long = dir(context).walkBottomUp().filter { it.isFile }.sumOf { it.length() }
}
