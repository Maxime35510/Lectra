package com.lectra.app.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.net.toUri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * Where finished files go: Downloads/Lectra/ (MediaStore, no permission
 * needed), or a folder the user picked with the Storage Access Framework.
 * Lectra keeps the persisted read/write grant for that folder only, and never
 * touches anything else in it (in particular never the imported originals).
 */
object OutputFolder {
    const val DEFAULT_LABEL = "Downloads/Lectra"
    private const val BUFFER_BYTES = 1024 * 1024

    enum class State { DEFAULT, OK, PERMISSION_LOST, MISSING }

    /** Checks a chosen folder. Blocking (content provider query): call off the main thread. */
    fun state(context: Context, folderUri: String?): State {
        if (folderUri == null) return State.DEFAULT
        val tree = folderUri.toUri()
        val granted = context.contentResolver.persistedUriPermissions.any {
            it.uri == tree && it.isReadPermission && it.isWritePermission
        }
        if (!granted) return State.PERMISSION_LOST
        val exists = runCatching {
            context.contentResolver.query(folderDocument(tree), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { it.moveToFirst() } == true
        }.getOrDefault(false)
        return if (exists) State.OK else State.MISSING
    }

    /** Name shown in Settings for a picked folder. */
    fun displayName(context: Context, folderUri: String): String? = runCatching {
        context.contentResolver.query(
            folderDocument(folderUri.toUri()), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /** Keeps access to a folder the user just picked. */
    fun takePermission(context: Context, tree: Uri) {
        context.contentResolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    fun releasePermission(context: Context, folderUri: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                folderUri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    /** Copies [source] into the folder and returns the new file's URI. */
    suspend fun export(context: Context, source: File, mimeType: String, folderUri: String?): Uri {
        if (folderUri == null) return DownloadsExporter.export(context, source, mimeType)
        val resolver = context.contentResolver
        val document = DocumentsContract.createDocument(resolver, folderDocument(folderUri.toUri()), mimeType, source.name)
            ?: throw IllegalStateException("The folder refused the new file")
        try {
            resolver.openOutputStream(document, "w")?.use { out ->
                source.inputStream().use { input ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            } ?: throw IllegalStateException("The folder cannot be written")
            return document
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw t
        }
    }

    /** Deletes a file Lectra created (MediaStore entry or document). True when it is gone. */
    fun delete(context: Context, uri: Uri): Boolean = runCatching {
        if (uri.authority == MediaStore.AUTHORITY) {
            context.contentResolver.delete(uri, null, null) >= 0
        } else {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        }
    }.getOrDefault(false)

    private fun folderDocument(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
}
