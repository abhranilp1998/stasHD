package com.abhranil.stashd.data.drive

import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.data.db.DownloadDao
import com.abhranil.stashd.di.ApplicationScope
import com.abhranil.stashd.download.core.DownloadController
import com.abhranil.stashd.download.core.NewBatch
import com.abhranil.stashd.download.core.PickedItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Serialize grant acquisition and pruning so cleanup never races the first Room commit. */
@Singleton
class PickerGrants @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: DownloadDao,
    private val controller: DownloadController,
    private val documents: PickerRepository,
    @param:ApplicationScope private val appScope: CoroutineScope,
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

    /** ACTION_SEND grants can expire at any time. Never persist these URIs or copy them to a cache. */
    suspend fun startShared(batch: NewBatch): Long = lock.withLock {
        require(batch.rootFolderId == SHARE_ROOT_ID && batch.picks.isNotEmpty())
        dao.activeBatchId()?.let { throw ActiveBatchExists(it) }
        val sources = mutableMapOf<String, Uri>()
        val picks = batch.picks.distinctBy { it.item.id }.map { pick ->
            require(!pick.item.isFolder && !pick.item.isShortcut)
            val uri = pick.item.id.toUri()
            val item = documents.sharedFile(uri)
            val id = SHARE_ID_PREFIX + UUID.randomUUID()
            sources[id] = uri
            PickedItem(item.copy(id = id), emptyList())
        }
        val label = picks.singleOrNull()?.item?.name ?: "${picks.size} shared files"
        dao.activeBatchId()?.let { throw ActiveBatchExists(it) }
        documents.holdSharedFiles(sources)
        var batchId: Long? = null
        try {
            controller.create(batch.copy(picks = picks, rootName = label)).also { batchId = it }
        } finally {
            // Scheduling can fail after a paused batch commits. Retain access for Resume, and
            // drop the map as soon as the batch finishes or is cancelled, even away from the UI.
            appScope.launch {
                try {
                    val id = batchId ?: dao.activeBatchId()?.takeIf { candidate ->
                        dao.items(candidate).any { it.nodeId in sources }
                    }
                    if (id != null) dao.batch(id).first { it?.state?.isActive != true }
                } finally {
                    documents.releaseSharedFiles(sources)
                }
            }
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

internal const val OVERLAPPING_DESTINATION = "Choose a separate destination outside the source, such as a Copies folder beside it."

/** Check both the chosen destination and the top-level folder Stashd will create in it.
 * Only Android's filesystem provider documents the volume:path layout. Other IDs are opaque. */
internal fun isInsideSource(source: Uri, destination: Uri): Boolean {
    if (source.authority != destination.authority || !DocumentsContract.isTreeUri(destination)) return false
    val target = DocumentsContract.getTreeDocumentId(destination)
    val tree = DocumentsContract.isTreeUri(source)
    val external = source.authority == "com.android.externalstorage.documents"
    if (!external) return tree && DocumentsContract.getTreeDocumentId(source) == target
    val id = when {
        tree -> DocumentsContract.getTreeDocumentId(source)
        source.pathSegments.firstOrNull() == "document" -> source.pathSegments.getOrNull(1) ?: return false
        else -> return false
    }
    fun childOf(parent: String) = if (parent.endsWith(':')) parent else "$parent/"
    val leaf = id.substringAfter(':').substringAfterLast('/')
    val output = childOf(target) + com.abhranil.stashd.data.storage.NameSanitizer.sanitize(leaf)
    if (id.equals(output, ignoreCase = true)) return true
    return tree && (id.equals(target, ignoreCase = true) ||
        target.startsWith(childOf(id), ignoreCase = true) || id.startsWith(childOf(output), ignoreCase = true))
}

internal fun overlapsSavedSelection(ids: List<String>, destination: String): Boolean {
    val target = destination.toUri()
    return ids.any { isInsideSource(it.toUri(), target) }
}
