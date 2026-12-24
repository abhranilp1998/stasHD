package com.abhranil.stashd.data.drive

import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.abhranil.stashd.data.db.DownloadDao
import com.abhranil.stashd.download.core.DownloadController
import com.abhranil.stashd.download.core.NewBatch
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Serialize grant acquisition and pruning so cleanup never races the first Room commit. */
@Singleton
class PickerGrants @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: DownloadDao,
    private val controller: DownloadController,
) {
    private val lock = Mutex()
    private val resolver get() = context.contentResolver

    suspend fun start(batch: NewBatch): Long = lock.withLock {
        require(batch.rootFolderId == PICKER_ROOT_ID)
        try {
            withContext(Dispatchers.IO) {
                batch.picks.forEach {
                    val source = it.item.id.toUri()
                    require(source.scheme == "content")
                    resolver.takePersistableUriPermission(source, FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            controller.create(batch)
        } finally {
            // create() can persist a paused batch before scheduling fails. Only Room knows
            // whether the new grants are still needed for recovery or a repeat download.
            withContext(NonCancellable) { pruneUnlocked() }
        }
    }

    suspend fun prune() = lock.withLock { pruneUnlocked() }

    private suspend fun pruneUnlocked() = withContext(Dispatchers.IO) {
        val wanted = dao.pickerSourceIds().toSet()
        // Destinations are read/write. Never release destination grants or a source still
        // referenced by another batch. Android also clears persisted grants on uninstall.
        // Some providers return a live list that changes after release.
        for (permission in resolver.persistedUriPermissions.toList()) {
            if (permission.isReadPermission && !permission.isWritePermission && permission.uri.toString() !in wanted) {
                try { resolver.releasePersistableUriPermission(permission.uri, FLAG_GRANT_READ_URI_PERMISSION) }
                catch (_: SecurityException) { /* Already revoked by the provider. */ }
            }
        }
    }
}

/** Tree IDs are opaque except for the filesystem provider's volume:path convention. */
internal fun isInsideSource(source: Uri, destination: Uri): Boolean {
    if (source.authority != destination.authority || !DocumentsContract.isTreeUri(source)) return false
    val parent = DocumentsContract.getTreeDocumentId(source)
    val child = DocumentsContract.getTreeDocumentId(destination)
    return parent == child || (source.authority == "com.android.externalstorage.documents" &&
        child.startsWith(if (parent.endsWith(':')) parent else "$parent/"))
}
