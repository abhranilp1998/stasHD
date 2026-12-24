package com.abhranil.stashd.download.core

import android.util.Log
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.data.db.BatchState
import com.abhranil.stashd.data.db.DownloadBatchEntity
import com.abhranil.stashd.data.db.DownloadDao
import com.abhranil.stashd.data.db.PauseReason
import com.abhranil.stashd.data.drive.SHARE_ID_PREFIX
import com.abhranil.stashd.data.drive.SHARE_ROOT_ID
import com.abhranil.stashd.data.drive.SYNC_PREFIX
import com.abhranil.stashd.data.drive.isDeviceSync
import com.abhranil.stashd.data.drive.isPickerSource
import com.abhranil.stashd.data.drive.overlapsSavedSelection
import com.abhranil.stashd.data.drive.OVERLAPPING_DESTINATION
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Hands a batch to the OS. UIDT on Android 14+, WorkManager otherwise; both end up in [BatchRunner.run]. */
interface DownloadScheduler {
    suspend fun schedule(batch: DownloadBatchEntity)
    fun unschedule(batchId: Long)
    suspend fun isScheduled(batchId: Long): Boolean = false
}

/**
 * The in-process run of a batch, so pause/cancel can stop it *and wait* before touching its files.
 * The mutex also guarantees one runner at a time even if two schedulers fire (e.g. UIDT + fallback).
 */
class RunRegistry {
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val mutex = Mutex()

    suspend fun <T> run(batchId: Long, block: suspend () -> T): T = mutex.withLock {
        coroutineScope {
            val job = coroutineContext[Job]!!
            jobs[batchId] = job
            try { block() } finally { jobs.remove(batchId, job) }
        }
    }

    suspend fun stop(batchId: Long) { jobs[batchId]?.cancelAndJoin() }
    fun isRunning(batchId: Long) = jobs.containsKey(batchId)
}

data class NewBatch(
    val rootFolderId: String,
    val rootName: String,
    val picks: List<PickedItem>,
    val destTreeUri: String,
    val keepStructure: Boolean,
    val wifiOnly: Boolean,
    val skipExisting: Boolean,
)

/**
 * User intents on batches. Policy (also in SETUP.md):
 *  - ONE active batch (EXPANDING/QUEUED/RUNNING/PAUSED); creating a second throws [ActiveBatchExists].
 *  - Pause != cancel: pause stops the run and keeps `.stashdpart` files + bytesDone so resume continues
 *    with a Range request. Cancel deletes the partial files of unfinished tasks; files that completed stay.
 */
class DownloadController(
    private val dao: DownloadDao,
    private val scheduler: DownloadScheduler,
    private val registry: RunRegistry,
    private val destinations: DestinationFactory,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** A force-stop/Task Manager Stop can kill us without any callback. Never silently restart it. */
    suspend fun reconcileInterrupted(userStoppedAt: Long? = null) {
        transitions.withLock {
            val id = dao.activeBatchId() ?: return
            val batch = dao.batchOnce(id) ?: return
            if (batch.state == BatchState.PAUSED || registry.isRunning(id)) return
            val stoppedByUser = userStoppedAt != null && batch.createdAt <= userStoppedAt
            if (!stoppedByUser && scheduler.isScheduled(id)) return
            dao.requeueRunning(id)
            dao.pauseInterrupted(id)
            if (stoppedByUser) scheduler.unschedule(id)
        }
    }

    suspend fun create(req: NewBatch): Long {
        transitions.withLock {
            require(req.picks.isNotEmpty()) { "Nothing selected" }
            if (req.rootFolderId.isPickerSource()) {
                require(!overlapsSavedSelection(req.picks.map { it.item.id }, req.destTreeUri)) { OVERLAPPING_DESTINATION }
            }
            if (req.rootFolderId == SHARE_ROOT_ID) {
                require(req.picks.all { it.item.id.startsWith(SHARE_ID_PREFIX) && !it.item.isFolder && !it.item.isShortcut }) {
                    "Shared files must use temporary source IDs."
                }
            }
            val id = dao.createBatch(
                DownloadBatchEntity(
                    rootFolderId = req.rootFolderId, rootName = req.rootName, destTreeUri = req.destTreeUri,
                    keepStructure = req.keepStructure, wifiOnly = req.wifiOnly, skipExisting = req.skipExisting,
                    state = BatchState.EXPANDING, createdAt = clock(),
                ),
                req.picks.mapIndexed { i, p -> p.toEntity(i) },
            )
            scheduleSafely(id)
            return id
        }
    }

    suspend fun pause(batchId: Long, reason: PauseReason = PauseReason.USER) {
        transitions.withLock {
            val b = dao.batchOnce(batchId) ?: return
            if (!b.state.isActive || b.state == BatchState.PAUSED) return
            // Completion and Pause compete in SQLite: the first committed transition wins.
            if (dao.setRunnerState(batchId, BatchState.PAUSED, reason, null) == 0) return
            registry.stop(batchId)
            scheduler.unschedule(batchId)
        }
    }

    suspend fun resume(batchId: Long) {
        transitions.withLock {
            val b = dao.batchOnce(batchId) ?: return
            if (b.state != BatchState.PAUSED) return
            dao.setBatchState(batchId, BatchState.QUEUED, null, null)
            scheduleSafely(batchId)
        }
    }

    /** Completed files keep their URIs; only unfinished files restart when the destination changes. */
    suspend fun restoreDestination(batchId: Long, treeUri: String) {
        transitions.withLock {
            val batch = dao.batchOnce(batchId) ?: return
            require(batch.state == BatchState.PAUSED) { "Pause the download before restoring folder access." }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { destinations.open(treeUri).checkAccess() }
            if (batch.destTreeUri != treeUri) {
                registry.stop(batchId)
                dao.replaceDestination(batchId, treeUri)
                cleanupPendingUnlocked()
            }
        }
    }

    suspend fun cancel(batchId: Long) {
        transitions.withLock {
            val b = dao.batchOnce(batchId) ?: return
            if (!b.state.isActive) return
            // Once Cancel commits, the runner must stop even if the initiating screen goes away.
            withContext(NonCancellable) {
                if (dao.cancelActiveBatch(batchId, clock()) == 0) return@withContext
                registry.stop(batchId)
                scheduler.unschedule(batchId)
            }
            cleanupPendingUnlocked()
        }
    }

    /** Re-queues FAILED files of a finished batch (keeps their temp files, so they resume). */
    suspend fun retryFailed(batchId: Long) {
        transitions.withLock {
            val b = dao.batchOnce(batchId) ?: return
            if (b.state != BatchState.COMPLETED_WITH_ERRORS || b.rootFolderId == SHARE_ROOT_ID) return
            if (!dao.activateRetry(batchId)) return
            scheduleSafely(batchId)
        }
    }

    /** History: retry ONE failed file of a finished batch (its partial is kept, so it resumes). */
    suspend fun retryFile(taskId: Long) {
        transitions.withLock {
            val t = dao.task(taskId) ?: return
            val b = dao.batchOnce(t.batchId) ?: return
            if (b.state != BatchState.COMPLETED_WITH_ERRORS || b.rootFolderId == SHARE_ROOT_ID) return
            if (!dao.activateRetry(b.id, taskId)) return
            scheduleSafely(b.id)
        }
    }

    /**
     * History: "Download again" for a cancelled or failed batch. Same picks, same destination, as a NEW batch
     * with skip-existing on, so files that already finished aren't downloaded twice. Returns the new batch id.
     */
    suspend fun restart(batchId: Long): Long? = repeatBatch(batchId, sync = false)

    /** One explicit, additive pass. Re-expand the original selections and compare actual content. */
    suspend fun syncToDevice(batchId: Long): Long? = repeatBatch(batchId, sync = true)

    private suspend fun repeatBatch(batchId: Long, sync: Boolean): Long? {
        transitions.withLock {
            val b = dao.batchOnce(batchId) ?: return null
            if (b.state.isActive || b.rootFolderId == SHARE_ROOT_ID) return null
            val items = dao.items(batchId)
            if (items.isEmpty() || items.any { it.nodeId.startsWith(SHARE_ID_PREFIX) }) return null
            if (b.rootFolderId.isPickerSource()) {
                require(!overlapsSavedSelection(items.map { it.nodeId }, b.destTreeUri)) { OVERLAPPING_DESTINATION }
            }
            val root = if (sync && !b.rootFolderId.isDeviceSync()) SYNC_PREFIX + b.rootFolderId else b.rootFolderId
            val id = dao.createBatch(
                b.copy(id = 0, rootFolderId = root, state = BatchState.EXPANDING, pauseReason = null, message = null, skipExisting = true,
                    totalBytes = 0, totalFiles = 0, skippedFiles = 0, duplicatesRemoved = 0, createdAt = clock(), startedAt = null, finishedAt = null),
                items.map { it.copy(id = 0, batchId = 0) },
            )
            scheduleSafely(id)
            return id
        }
    }

    /** History: remove a finished batch's record (files on the phone are not touched). */
    suspend fun forget(batchId: Long) = transitions.withLock {
        val b = dao.batchOnce(batchId) ?: return@withLock
        check(!b.state.isActive) { "Finish or cancel this download first." }
        dao.queuePartialCleanup(batchId)
        cleanupPendingUnlocked()
        check(dao.pendingCleanup().none { it.id.startsWith("$batchId:") }) { "Some unfinished files could not be removed. Restore folder access and retry cleanup in Help before removing this record." }
        dao.deleteFinishedBatch(batchId)
    }

    private suspend fun scheduleSafely(id: Long) {
        try { scheduler.schedule(dao.batchOnce(id)!!) }
        catch (e: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                dao.pauseInterrupted(id)
            }
            throw e
        }
    }

    /** Durable backlog survives cancellation, destination replacement and process death. */
    suspend fun cleanupPending(): Int = transitions.withLock { cleanupPendingUnlocked() }

    private suspend fun cleanupPendingUnlocked(): Int {
        var remaining = 0
        for (entry in dao.pendingCleanup()) {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val dest = destinations.open(entry.treeUri)
                    dest.checkAccess()
                    dest.dir(entry.dirSegments).delete(entry.tempName)
                }
                dao.removeCleanup(entry.id)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { remaining++ }
        }
        return remaining
    }

    companion object { private const val TAG = "Stashd/Ctl"; private val transitions = Mutex() }
}
