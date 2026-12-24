package com.abhranil.stashd.data.drive

import android.content.ContentResolver
import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.buffer
import okio.source
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resumeWithException

/** Read-only access to picker selections and temporary files shared by another app. */
@Singleton
class PickerRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : DriveRepository {
    private val resolver get() = context.contentResolver
    // One process-local registry for the active share. Only its opaque keys enter Room.
    private val shares = AtomicReference<Map<String, Uri>>(emptyMap())

    internal fun holdSharedFiles(files: Map<String, Uri>) = shares.set(files)
    internal fun releaseSharedFiles(files: Map<String, Uri>) {
        // A late completion callback must not release a newer batch.
        shares.compareAndSet(files, emptyMap())
    }

    /** Never query arbitrary incoming URIs using the app's other permissions. */
    suspend fun sharedFile(uri: Uri): DriveItem = fromProvider { signal ->
        if (!canReadShare(uri)) throw shareUnavailable()
        val item = metadata(uri.toString(), signal)
        if (item.isFolder || item.isShortcut || !item.canDownload || item.isGoogleDoc) {
            throw DriveError.BadRequest("Share readable files. Use the Android picker for folders.")
        }
        // A sender may supply its URI as the display name. Do not save it as a history label.
        item.copy(
            name = item.name.takeUnless { it.contains("content://", ignoreCase = true) } ?: "Shared file",
            mimeType = item.mimeType.takeUnless { it.contains("content://", ignoreCase = true) } ?: "application/octet-stream",
        )
    }

    private fun canReadShare(uri: Uri): Boolean =
        uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank() &&
            !DocumentsContract.isTreeUri(uri) &&
            context.checkUriPermission(uri, Process.myPid(), Process.myUid(), FLAG_GRANT_READ_URI_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED

    private fun shareUnavailable() = DriveError.Forbidden(
        "shareAccessLost", "Temporary access has ended. Share the file again from the original app.",
    )

    override suspend fun resolve(link: DriveLink): DriveItem = fileMetadata(link.id, null)

    override suspend fun fileMetadata(fileId: String, resourceKey: String?): DriveItem =
        fromProvider { signal -> metadata(fileId, signal) }

    override suspend fun listPage(folderId: String, resourceKey: String?, pageToken: String?): DrivePage =
        fromProvider { signal ->
            val folder = documentUri(folderId)
            if (!DocumentsContract.isTreeUri(folder) || pageToken != null) {
                throw DriveError.BadRequest("Choose a folder in the Android file picker.")
            }
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getDocumentId(folder))
            query(children, signal).use { cursor ->
                val items = ArrayList<DriveItem>()
                while (cursor.moveToNext()) {
                    signal.throwIfCanceled()
                    val id = cursor.text(Document.COLUMN_DOCUMENT_ID)
                        ?: throw IOException("The file provider returned a child without an ID.")
                    val uri = DocumentsContract.buildDocumentUriUsingTree(folder, id)
                    items += cursor.item(uri, uri.toString())
                }
                // Cloud providers can publish a partial cursor while they fetch more children.
                // Mark it incomplete so the browser cannot cache it and expansion must retry.
                DrivePage(items, null, incompleteSearch = cursor.isLoading())
            }
        }

    override suspend fun openDownload(fileId: String, resourceKey: String?, fromByte: Long): DriveDownload =
        fromProvider { signal ->
            val item = metadata(fileId, signal)
            if (item.isFolder || !item.canDownload) throw DriveError.BadRequest("Choose a readable file.")
            if (fromByte < 0 || (item.size != null && fromByte > item.size)) {
                throw DriveError.RangeNotSatisfiable(item.size)
            }
            val uri = documentUri(fileId)
            val input = open(uri, signal)
            // A provider can replace content behind a stable URI. Without both fingerprint
            // fields, return a full stream and let FileDownloader discard the untrusted prefix.
            when {
                fromByte == 0L || item.size == null || item.modifiedTime <= 0 -> Stream(input, 0L, item.size)
                seek(input, fromByte, item.size) -> Stream(input, fromByte, item.size)
                else -> {
                    // A cloud-backed pipe or a bounded asset may not support absolute seeking.
                    input.close()
                    Stream(open(uri, signal), 0L, item.size)
                }
            }
        }

    private fun metadata(id: String, signal: CancellationSignal): DriveItem {
        val uri = documentUri(id)
        return query(uri, signal).use { cursor ->
            if (cursor.isLoading()) throw IOException("The file provider is still loading. Try again.")
            if (!cursor.moveToFirst()) throw sourceUnavailable()
            cursor.item(uri, id)
        }
    }

    // Keep the originally granted tree URI as the root identity. Only the provider query needs
    // its document form. A descendant URI already includes the child document ID.
    private fun documentUri(id: String): Uri {
        if (id.startsWith(SHARE_ID_PREFIX)) {
            return shares.get()[id]?.takeIf(::canReadShare) ?: throw shareUnavailable()
        }
        val uri = id.toUri()
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) {
            throw DriveError.BadRequest("Choose a source in the Android file picker.")
        }
        return if (DocumentsContract.isTreeUri(uri) && uri.pathSegments.size == 2)
            DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        else uri
    }

    private fun query(uri: Uri, signal: CancellationSignal): Cursor =
        resolver.query(uri, null, null, null, null, signal)
            ?: throw IOException("The file provider is unavailable. Try again.")

    private fun Cursor.isLoading(): Boolean {
        if (!extras.getCharSequence(DocumentsContract.EXTRA_ERROR).isNullOrBlank()) {
            throw IOException("The file provider could not finish loading.")
        }
        return extras.getBoolean(DocumentsContract.EXTRA_LOADING)
    }

    private fun Cursor.text(column: String) = getColumnIndex(column).takeIf { it >= 0 && !isNull(it) }
        ?.let { getString(it) }?.takeIf { it.isNotBlank() }

    private fun Cursor.item(uri: Uri, id: String): DriveItem {
        val mime = text(Document.COLUMN_MIME_TYPE) ?: resolver.getType(uri)
        val folder = mime == Document.MIME_TYPE_DIR
        val name = text(Document.COLUMN_DISPLAY_NAME) ?: DocumentFile.fromSingleUri(context, uri)?.name
            ?: if (folder) "Selected folder" else "Selected file"
        val flags = text(Document.COLUMN_FLAGS)?.toIntOrNull() ?: 0
        if (Build.VERSION.SDK_INT >= 29 && flags and Document.FLAG_PARTIAL != 0) {
            throw IOException("The source file is still downloading in its provider. Try again later.")
        }
        return DriveItem(
            id = id, name = name,
            mimeType = if (folder) DriveItem.MIME_FOLDER else mime ?: "application/octet-stream",
            // DocumentFile.length() conflates a missing size with a real empty file.
            size = if (folder) null else text(Document.COLUMN_SIZE)?.toLongOrNull()?.takeIf { it >= 0 },
            modifiedTime = text(Document.COLUMN_LAST_MODIFIED)?.toLongOrNull() ?: 0L,
            canDownload = flags and Document.FLAG_VIRTUAL_DOCUMENT == 0,
            md5 = null, resourceKey = null,
        )
    }

    private fun open(uri: Uri, signal: CancellationSignal): InputStream {
        val descriptor = resolver.openAssetFileDescriptor(uri, "r", signal)
            ?: throw IOException("The file provider could not open the source.")
        return try { descriptor.createInputStream() } catch (e: Exception) {
            descriptor.close()
            throw e
        }
    }

    private fun seek(input: InputStream, offset: Long, size: Long): Boolean {
        if (input !is FileInputStream) return false
        return try {
            val channel = input.channel
            channel.size() == size && channel.position() == 0L && channel.position(offset).position() == offset
        } catch (_: IOException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
    }

    private class Stream(private val input: InputStream, override val offset: Long, override val totalSize: Long?) : DriveDownload {
        override val source = input.source().buffer()
        override fun close() = source.close()
        // Only interrupt the descriptor here. The reader owns the buffered source until it exits.
        override fun cancel() { runCatching { input.close() } }
    }

    private fun sourceUnavailable() = DriveError.Forbidden(
        "sourceAccessLost", "Access to the source was lost. Choose the file or folder again in the Android file picker.",
    )

    /** Cancel blocked provider queries and opens, including when the user leaves the browser. */
    private suspend fun <T> fromProvider(block: (CancellationSignal) -> T): T = suspendCancellableCoroutine { cont ->
        val signal = CancellationSignal()
        cont.invokeOnCancellation { signal.cancel() }
        Dispatchers.IO.asExecutor().execute {
            val value = try {
                signal.throwIfCanceled()
                block(signal)
            } catch (e: Exception) {
                val failure = when (e) {
                    is SecurityException, is FileNotFoundException, is IllegalArgumentException -> sourceUnavailable()
                    else -> e
                }
                cont.resumeWithException(failure)
                return@execute
            }
            cont.resume(value) { _, result, _ -> if (result is DriveDownload) runCatching { result.close() } }
        }
    }
}
