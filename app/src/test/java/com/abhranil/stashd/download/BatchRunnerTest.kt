package com.abhranil.stashd.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.data.db.BatchState
import com.abhranil.stashd.data.db.DownloadBatchEntity
import com.abhranil.stashd.data.db.FailureReason
import com.abhranil.stashd.data.db.PauseReason
import com.abhranil.stashd.data.db.PendingCleanupEntity
import com.abhranil.stashd.data.db.StashdDatabase
import com.abhranil.stashd.data.db.TaskState
import com.abhranil.stashd.data.db.FileTaskEntity
import com.abhranil.stashd.data.drive.DriveError
import com.abhranil.stashd.data.drive.PICKER_ROOT_ID
import com.abhranil.stashd.data.drive.isAndroidSource
import com.abhranil.stashd.data.drive.isDeviceSync
import com.abhranil.stashd.data.drive.isPickerSource
import com.abhranil.stashd.download.core.BatchProgress
import com.abhranil.stashd.download.core.BatchRunner
import com.abhranil.stashd.download.core.DestinationFactory
import com.abhranil.stashd.download.core.DownloadController
import com.abhranil.stashd.download.core.DownloadScheduler
import com.abhranil.stashd.download.core.FileDownloader
import com.abhranil.stashd.download.core.NewBatch
import com.abhranil.stashd.download.core.PickedItem
import com.abhranil.stashd.download.core.RetryPolicy
import com.abhranil.stashd.download.core.RunRegistry
import com.abhranil.stashd.download.core.RunResult
import com.abhranil.stashd.download.storage.FileTreeDestination
import com.abhranil.stashd.download.storage.StorageError
import com.abhranil.stashd.testing.BytesDrive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.random.Random

/** Batch runner + controller against Room (in-memory), an in-memory Drive with real bytes, and a temp directory. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BatchRunnerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: StashdDatabase
    private lateinit var root: File
    private lateinit var drive: BytesDrive
    private var free: Long? = null
    private var accessOk = true
    private val delays = mutableListOf<Long>()
    private val scheduled = mutableListOf<Long>()
    private val unscheduled = mutableListOf<Long>()

    private val a1 = BytesDrive.bytes(700_000, 1)
    private val a2 = BytesDrive.bytes(400_000, 2)
    private val b1 = BytesDrive.bytes(250_000, 3)

    private val dao get() = db.downloadDao()
    private val destinations = DestinationFactory {
        object : com.abhranil.stashd.download.storage.Destination by FileTreeDestination(root, { free }) {
            override fun checkAccess() { if (!accessOk) throw StorageError.AccessRevoked("test") }
        }
    }
    private val scheduler = object : DownloadScheduler {
        override suspend fun schedule(batch: DownloadBatchEntity) { scheduled += batch.id }
        override fun unschedule(batchId: Long) { unscheduled += batchId }
    }
    private val registry = RunRegistry()

    private fun runner(policy: RetryPolicy = RetryPolicy(random = Random(1))) = BatchRunner(
        dao, drive, destinations, FileDownloader(drive, Dispatchers.Unconfined, spaceMarginBytes = 0), policy,
        clock = { 1_000L }, sleep = { delays += it }, persistEveryMs = 0,
    )
    private val controller get() = DownloadController(dao, scheduler, registry, destinations) { 1_000L }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), StashdDatabase::class.java)
            .allowMainThreadQueries().build()
        root = tmp.newFolder("Music")
        drive = BytesDrive()
        // Linked root "1989 TV" / album "Disc 1" (a1, a2, a Doc) / "Disc 2" (b1, shortcut to a1).
        drive.folder(null, "R", "1989 TV")
        drive.folder("R", "D1", "Disc 1")
        drive.folder("R", "D2", "Disc 2")
        val fa1 = drive.file("D1", "a1", "01 Welcome.flac", a1)
        drive.file("D1", "a2", "02 Blank Space.flac", a2)
        drive.doc("D1", "doc", "Lyrics")
        drive.file("D2", "b1", "39/Smooth.flac", b1)
        drive.shortcut("D2", "s1", "Welcome (shortcut).flac", fa1)
    }

    @After fun tearDown() = db.close()

    private suspend fun createWholeRoot(keep: Boolean = true): Long =
        controller.create(NewBatch("R", "1989 TV", listOf(PickedItem(drive.items["R"]!!, emptyList())), "dest", keep, false, false))

    private fun file(vararg path: String) = File(root, path.joinToString("/"))

    @Test fun legacyPickerBatchCannotSyncOrResumeIntoItsOriginalFolder() = runTest {
        val dest = "content://com.android.externalstorage.documents/tree/primary%3ADocuments"
        val source = "$dest%2FAlbum"
        val pick = PickedItem(drive.items["R"]!!.copy(id = source, name = "Album"), emptyList())
        val request = NewBatch(PICKER_ROOT_ID, "Album", listOf(pick), dest, true, false, false)
        try { controller.create(request); fail() } catch (_: IllegalArgumentException) {}
        assertTrue(scheduled.isEmpty())
        val id = controller.create(request.copy(destTreeUri = "$dest%2FCopies"))
        controller.pause(id)
        dao.replaceDestination(id, dest) // simulate a record saved by an older build
        controller.resume(id)
        assertEquals(RunResult.Finished(BatchState.FAILED), runner().run(id))
        assertTrue(dao.batchOnce(id)!!.message.orEmpty().contains("separate destination"))
        try { controller.syncToDevice(id); fail() } catch (_: IllegalArgumentException) {}
        assertNull(dao.activeBatchId())
        assertTrue(root.listFiles()!!.isEmpty())
    }

    @Test fun pickerGrantsRemainReferencedUntilTheLastHistoryEntryIsRemoved() = runTest {
        val source = drive.items.getValue("a1").copy(id = "content://documents/1")
        val first = controller.create(NewBatch(PICKER_ROOT_ID, "Files", listOf(PickedItem(source, emptyList())),
            "dest", false, false, false))
        controller.cancel(first)
        val second = controller.restart(first)!!
        controller.cancel(second)
        controller.cancel(createWholeRoot())
        assertEquals(listOf(source.id), dao.pickerSourceIds())
        controller.forget(first)
        assertEquals(listOf(source.id), dao.pickerSourceIds())
        controller.forget(second)
        assertTrue(dao.pickerSourceIds().isEmpty())
    }

    @Test fun resumeWaitsUntilPauseHasStoppedAndUnscheduledTheOldRunner() = runTest {
        val events = mutableListOf<String>()
        val controlled = object : DownloadScheduler {
            override suspend fun schedule(batch: DownloadBatchEntity) { events += "schedule" }
            override fun unschedule(batchId: Long) { events += "unschedule" }
        }
        val ctl = DownloadController(dao, controlled, registry, destinations) { 1_000L }
        val id = createWholeRoot()
        val ready = CompletableDeferred<Unit>()
        val stopping = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val run = async(Dispatchers.Default) {
            registry.run(id) {
                try { ready.complete(Unit); kotlinx.coroutines.awaitCancellation() }
                finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { stopping.complete(Unit); release.await() } }
            }
        }
        ready.await()
        val pause = async { ctl.pause(id) }
        stopping.await()
        val resume = async { ctl.resume(id) }
        kotlinx.coroutines.yield()
        assertFalse(resume.isCompleted)
        release.complete(Unit)
        pause.await(); resume.await(); run.join()
        assertEquals(listOf("unschedule", "schedule"), events)
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
    }

    @Test fun simultaneousHistoryRetriesCannotActivateTwoBatches() = runTest {
        val first = createWholeRoot()
        runner().run(first)
        val second = createWholeRoot()
        runner().run(second)
        for (id in listOf(first, second)) {
            val task = dao.tasks(id).first { it.state == TaskState.DONE }
            dao.markFailed(task.id, FailureReason.OTHER, "retry fixture", 2_000)
            dao.finishBatch(id, BatchState.COMPLETED_WITH_ERRORS, null, 2_000)
        }
        val results = listOf(first, second).map { id -> async { runCatching { controller.retryFailed(id) } } }.map { it.await() }
        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, dao.history().first().count { it.state.isActive })
    }

    @Test fun failedPartialCleanupRetainsTheRecordAndBacklogUntilItCanBeRetried() = runTest {
        val id = createWholeRoot()
        runner().run(id)
        val task = dao.tasks(id).first { it.state == TaskState.DONE }
        dao.claimNames(task.id, "partial.bin", "partial.bin.stashdpart")
        dao.markFailed(task.id, FailureReason.OTHER, "fixture", 2_000)
        dao.finishBatch(id, BatchState.COMPLETED_WITH_ERRORS, null, 2_000)
        val failing = DestinationFactory {
            object : com.abhranil.stashd.download.storage.Destination by destinations.open(it) {
                override fun dir(segments: List<String>) = object : com.abhranil.stashd.download.storage.DestDir by destinations.open(it).dir(segments) {
                    override fun delete(name: String) { throw IOException("provider refused deletion") }
                }
            }
        }
        val ctl = DownloadController(dao, scheduler, registry, failing)
        assertTrue(runCatching { ctl.forget(id) }.isFailure)
        assertTrue(dao.batchOnce(id) != null)
        assertEquals(1, dao.pendingCleanup().size)
        assertEquals(0, controller.cleanupPending())
        controller.forget(id)
        assertNull(dao.batchOnce(id))
    }

    @Test fun cancelledPartialIsRecoverableEvenIfTheProcessStopsBeforeDeletion() = runTest {
        val id = createWholeRoot(keep = false)
        drive.cutAfter["a1"] = 12_345L
        assertEquals(RunResult.RetryLater, runner(RetryPolicy(maxAttempts = 1)).run(id))
        val task = dao.tasksWithPartials(id).single()
        val partial = file(task.tempName!!)
        assertTrue(partial.isFile)
        // Simulate process death as soon as the database acknowledges Cancel.
        assertEquals(1, dao.cancelActiveBatch(id, 2_000))
        assertEquals(task.tempName, dao.pendingCleanup().single().tempName)
        assertEquals(0, dao.claimNames(task.id, "late", "late.stashdpart"))
        dao.setBytes(task.id, 500)
        val cancelled = dao.task(task.id)!!
        assertEquals(TaskState.CANCELLED, cancelled.state)
        assertEquals(0L, cancelled.bytesDone)
        assertNull(cancelled.tempName)
        assertEquals(0, controller.cleanupPending())
        assertFalse(partial.exists())
    }

    @Test fun replacedDestinationsAndHistoryRetryKeepAllAbandonedPaths() = runTest {
        val id = createWholeRoot()
        val template = FileTaskEntity(batchId = id, sourceKey = "R", fileId = "a1", resourceKey = null,
            dirSegments = emptyList(), plannedName = "a", size = 1000, md5 = null, modifiedTime = 0,
            bytesDone = 123, finalName = "a", tempName = "a.stashdpart")
        dao.insertTasks(listOf(template, template.copy(fileId = "a2", plannedName = "b", finalName = "b",
            tempName = "b.stashdpart", state = TaskState.FAILED)))
        controller.pause(id, PauseReason.DESTINATION_REVOKED)
        dao.replaceDestination(id, "second")
        val failed = dao.tasks(id).single { it.state == TaskState.FAILED }
        assertNull(failed.tempName)
        assertEquals(0L, failed.bytesDone)
        val queued = dao.runnableTasks(id).single()
        dao.claimNames(queued.id, "a", "a.stashdpart")
        dao.replaceDestination(id, "third")
        dao.markDone(queued.id, "a", "third://a", 1000, 2_000)
        dao.finishBatch(id, BatchState.COMPLETED_WITH_ERRORS, null, 2_000)
        controller.retryFile(failed.id)
        assertEquals(TaskState.QUEUED, dao.task(failed.id)!!.state)
        assertEquals(setOf("dest/a.stashdpart", "dest/b.stashdpart", "second/a.stashdpart"),
            dao.pendingCleanup().map { "${it.treeUri}/${it.tempName}" }.toSet())
    }

    @Test fun delayedCleanupCannotDeleteANewDownloadsPartial() = runTest {
        val id = createWholeRoot(keep = false)
        dao.saveCleanup(PendingCleanupEntity("99:99", "dest", emptyList(), "01 Welcome.flac.stashdpart"))
        drive.cutAfter["a1"] = 12_345L
        assertEquals(RunResult.RetryLater, runner(RetryPolicy(maxAttempts = 1)).run(id))
        val task = dao.tasksWithPartials(id).single()
        assertEquals("01 Welcome (2).flac.stashdpart", task.tempName)
        assertEquals(0, controller.cleanupPending())
        assertEquals(12_345L, file(task.tempName!!).length())
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertArrayEquals(a1, file("01 Welcome (2).flac").readBytes())
    }

    @Test fun interruptedBatchBecomesResumableWithoutLosingItsPartial() = runTest {
        val id = createWholeRoot()
        dao.insertTasks(listOf(FileTaskEntity(batchId = id, sourceKey = "R", fileId = "a1", resourceKey = null,
            dirSegments = listOf("Album"), plannedName = "track.flac", size = a1.size.toLong(), md5 = BytesDrive.md5(a1),
            modifiedTime = 1000, state = TaskState.RUNNING, bytesDone = 123, finalName = "track.flac", tempName = "track.flac.stashdpart")))
        dao.setBatchState(id, BatchState.RUNNING)
        controller.reconcileInterrupted()
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
        assertEquals(PauseReason.SYSTEM, dao.batchOnce(id)!!.pauseReason)
        assertEquals(123L, dao.tasks(id).single().bytesDone)
        assertEquals(TaskState.QUEUED, dao.tasks(id).single().state)
        controller.resume(id)
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
    }

    @Test fun anExistingScheduledJobIsNotMistakenForAnInterruptedDownload() = runTest {
        val id = createWholeRoot()
        dao.setBatchState(id, BatchState.RUNNING)
        val pending = object : DownloadScheduler by scheduler { override suspend fun isScheduled(batchId: Long) = true }
        DownloadController(dao, pending, registry, destinations).reconcileInterrupted()
        assertEquals(BatchState.RUNNING, dao.batchOnce(id)!!.state)
    }

    @Test fun aUserStopPausesEvenWhenAndroidRetainsTheJob() = runTest {
        val id = createWholeRoot()
        dao.setBatchState(id, BatchState.RUNNING)
        val pending = object : DownloadScheduler by scheduler { override suspend fun isScheduled(batchId: Long) = true }
        DownloadController(dao, pending, registry, destinations).reconcileInterrupted(userStoppedAt = 2_000)
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
        assertEquals(PauseReason.SYSTEM, dao.batchOnce(id)!!.pauseReason)
        assertEquals(listOf(id), unscheduled)
    }

    @Test fun anEarlierUserStopDoesNotPauseANewDownload() = runTest {
        val id = createWholeRoot()
        val pending = object : DownloadScheduler by scheduler { override suspend fun isScheduled(batchId: Long) = true }
        DownloadController(dao, pending, registry, destinations).reconcileInterrupted(userStoppedAt = 999)
        assertEquals(BatchState.EXPANDING, dao.batchOnce(id)!!.state)
        assertTrue(unscheduled.isEmpty())
    }

    @Test fun restoringTheSameFolderKeepsResumeNamesAndOffsets() = runTest {
        val id = createWholeRoot()
        dao.insertTasks(listOf(FileTaskEntity(batchId = id, sourceKey = "R", fileId = "a1", resourceKey = null,
            dirSegments = emptyList(), plannedName = "track.flac", size = 1000, md5 = null, modifiedTime = 0,
            bytesDone = 123, finalName = "track.flac", tempName = "track.flac.stashdpart")))
        controller.pause(id, PauseReason.DESTINATION_REVOKED)
        controller.restoreDestination(id, "dest")
        assertEquals(123L, dao.tasks(id).single().bytesDone)
        assertEquals("track.flac.stashdpart", dao.tasks(id).single().tempName)
    }

    @Test fun replacingTheFolderResetsOnlyUnfinishedFiles() = runTest {
        val id = createWholeRoot()
        dao.insertTasks(listOf(
            FileTaskEntity(batchId = id, sourceKey = "R", fileId = "a1", resourceKey = null, dirSegments = emptyList(),
                plannedName = "partial.flac", size = 1000, md5 = null, modifiedTime = 0, bytesDone = 123,
                finalName = "partial.flac", tempName = "partial.flac.stashdpart", verifiedBytes = 1000, verifiedMd5 = "old"),
            FileTaskEntity(batchId = id, sourceKey = "R", fileId = "a2", resourceKey = null, dirSegments = emptyList(),
                plannedName = "done.flac", size = 2000, md5 = null, modifiedTime = 0, bytesDone = 2000,
                state = TaskState.DONE, finalUri = "old://done"),
        ))
        file("partial.flac.stashdpart").writeBytes(byteArrayOf(1))
        controller.pause(id, PauseReason.DESTINATION_REVOKED)
        controller.restoreDestination(id, "new-destination")
        assertEquals("new-destination", dao.batchOnce(id)!!.destTreeUri)
        val partial = dao.tasks(id).single { it.fileId == "a1" }
        assertEquals(0L, partial.bytesDone)
        assertNull(partial.finalName)
        assertNull(partial.verifiedMd5)
        assertFalse(file("partial.flac.stashdpart").exists())
        val done = dao.tasks(id).single { it.fileId == "a2" }
        assertEquals(TaskState.DONE, done.state)
        assertEquals("old://done", done.finalUri)
    }

    @Test fun recoveryAfterRenameBeforeDatabaseCompletionDoesNotDownloadTwice() = runTest {
        val picked = drive.items["a1"]!!
        val id = controller.create(NewBatch("R", "Music", listOf(PickedItem(picked, emptyList())), "dest", true, false, false))
        var killAfterRename = true
        val destination = FileTreeDestination(root)
        val crashingDestination = DestinationFactory {
            object : com.abhranil.stashd.download.storage.Destination by destination {
                override fun dir(segments: List<String>) = object : com.abhranil.stashd.download.storage.DestDir by destination.dir(segments) {
                    override fun rename(from: String, to: String): String {
                        val uri = destination.dir(segments).rename(from, to)
                        if (killAfterRename) { killAfterRename = false; throw CancellationException("process killed after rename") }
                        return uri
                    }
                }
            }
        }
        val runner = BatchRunner(dao, drive, crashingDestination, FileDownloader(drive, Dispatchers.Unconfined, 0))
        try { runner.run(id); fail("simulated process kill missing") } catch (_: CancellationException) {}
        assertEquals(a1.size.toLong(), dao.tasks(id).single().verifiedBytes)
        assertEquals(1, drive.opens.size)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner.run(id))
        assertEquals(1, drive.opens.size)
        assertEquals(1, root.listFiles()!!.size)
        assertArrayEquals(a1, root.listFiles()!!.single().readBytes())
    }

    @Test fun downloadsWholeFolderPreservingPathsDedupingAndSkippingDocs() = runTest {
        val id = createWholeRoot()
        assertEquals(listOf(id), scheduled)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))

        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
        assertArrayEquals(a2, file("1989 TV", "Disc 1", "02 Blank Space.flac").readBytes())
        assertArrayEquals(b1, file("1989 TV", "Disc 2", "39_Smooth.flac").readBytes()) // sanitized
        assertFalse("shortcut duplicate not downloaded twice", file("1989 TV", "Disc 2", "Welcome (shortcut).flac").exists())
        assertTrue(root.walk().none { it.name.endsWith(".stashdpart") })

        val b = dao.batchOnce(id)!!
        assertEquals(BatchState.COMPLETED, b.state)
        assertEquals(1, b.duplicatesRemoved)
        assertEquals(3, b.totalFiles)
        assertEquals((a1.size + a2.size + b1.size).toLong(), b.totalBytes)
        val tasks = dao.tasks(id)
        assertEquals(TaskState.SKIPPED, tasks.single { it.fileId == "doc" }.state)
        assertEquals(FailureReason.GOOGLE_DOC, tasks.single { it.fileId == "doc" }.errorReason)
        assertEquals(3, tasks.count { it.state == TaskState.DONE })
    }

    @Test fun oneActiveBatchAtATime() = runTest {
        val first = createWholeRoot()
        try { createWholeRoot(); fail("second active batch allowed") } catch (e: ActiveBatchExists) { assertEquals(first, e.batchId) }
        controller.pause(first)
        try { createWholeRoot(); fail("a paused batch is still active") } catch (_: ActiveBatchExists) {}
        controller.cancel(first)
        createWholeRoot() // cancelled is not active
    }

    @Test fun interruptedFileResumesFromPersistedOffsetWithRange() = runTest {
        val id = createWholeRoot()
        lateinit var job: Job
        var cancelled = false
        job = async {
            runner().run(id) { p ->
                if (!cancelled && p.phase == BatchProgress.Phase.DOWNLOADING && p.bytesDone > 300_000) { cancelled = true; job.cancel() }
            }
        }
        try { (job as kotlinx.coroutines.Deferred<*>).await() } catch (_: CancellationException) {}

        // System stop: batch back to QUEUED, first file's offset persisted, temp file kept.
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
        val t = dao.tasks(id).single { it.fileId == "a1" }
        assertEquals(TaskState.QUEUED, t.state)
        val temp = file("1989 TV", "Disc 1", t.tempName!!)
        assertTrue(temp.exists())
        assertEquals(temp.length(), t.bytesDone)
        assertTrue(t.bytesDone in 300_001 until a1.size)

        drive.opens.clear()
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertEquals("a1" to t.bytesDone, drive.opens.first()) // Range from the saved offset
        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
    }

    @Test fun userPauseKeepsPartialsAndResumeContinues() = runTest {
        val id = createWholeRoot()
        val paused = CompletableDeferred<Unit>()
        val run = async {
            registry.run(id) {
                runner().run(id) { p ->
                    if (p.bytesDone > 200_000 && !paused.isCompleted) {
                        paused.complete(Unit)
                        kotlinx.coroutines.awaitCancellation()
                    }
                }
            }
        }
        paused.await()
        controller.pause(id)
        try { run.await() } catch (_: CancellationException) {}

        val b = dao.batchOnce(id)!!
        assertEquals(BatchState.PAUSED, b.state)
        assertEquals(PauseReason.USER, b.pauseReason)
        assertEquals(listOf(id), unscheduled)
        val partial = dao.tasksWithPartials(id).single()
        assertTrue(file("1989 TV", "Disc 1", partial.tempName!!).length() > 0)
        assertEquals(RunResult.NotRunnable, runner().run(id)) // paused batches don't run until resumed

        controller.resume(id)
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
        assertEquals(listOf(id, id), scheduled)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
    }

    @Test fun pausingDuringResumeMetadataKeepsThePreviouslySavedBytes() = runTest {
        val id = createWholeRoot()
        val partialReady = CompletableDeferred<Unit>()
        val first = async {
            registry.run(id) {
                runner().run(id) { p ->
                    if (p.bytesDone > 200_000 && !partialReady.isCompleted) {
                        partialReady.complete(Unit)
                        kotlinx.coroutines.awaitCancellation()
                    }
                }
            }
        }
        partialReady.await()
        controller.pause(id)
        try { first.await() } catch (_: CancellationException) {}
        val before = dao.tasksWithPartials(id).single()
        val metadataStarted = CompletableDeferred<Unit>()
        val heldDrive = object : com.abhranil.stashd.data.drive.DriveRepository by drive {
            override suspend fun fileMetadata(fileId: String, resourceKey: String?): com.abhranil.stashd.data.drive.DriveItem {
                metadataStarted.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val heldRunner = BatchRunner(dao, heldDrive, destinations, FileDownloader(heldDrive, Dispatchers.Unconfined, 0))
        controller.resume(id)
        val resumed = async { registry.run(id) { heldRunner.run(id) } }
        metadataStarted.await()
        controller.pause(id)
        try { resumed.await() } catch (_: CancellationException) {}

        assertTrue(before.bytesDone > 0)
        assertEquals(before.bytesDone, dao.task(before.id)!!.bytesDone)
        assertEquals(before.bytesDone, file("1989 TV", "Disc 1", before.tempName!!).length())
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
        controller.resume(id)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
    }

    @Test fun cancelDeletesPartialsButKeepsFinishedFiles() = runTest {
        val id = createWholeRoot()
        val inSecond = CompletableDeferred<Unit>()
        val run = async {
            registry.run(id) {
                runner().run(id) { p ->
                    if (p.filesDone == 1 && p.bytesDone > a1.size + 100_000 && !inSecond.isCompleted) {
                        inSecond.complete(Unit)
                        kotlinx.coroutines.awaitCancellation()
                    }
                }
            }
        }
        inSecond.await()
        controller.cancel(id)
        try { run.await() } catch (_: CancellationException) {}

        assertEquals(BatchState.CANCELLED, dao.batchOnce(id)!!.state)
        assertTrue(file("1989 TV", "Disc 1", "01 Welcome.flac").exists())
        assertTrue("partial deleted", root.walk().none { it.name.endsWith(".stashdpart") })
        val tasks = dao.tasks(id)
        assertEquals(TaskState.DONE, tasks.single { it.fileId == "a1" }.state)
        assertTrue(tasks.filter { it.fileId != "a1" && it.fileId != "doc" }.all { it.state == TaskState.CANCELLED && it.tempName == null })
    }

    @Test fun completionCannotOverwriteAnAcknowledgedPause() = runTest {
        val id = createWholeRoot()
        val result = runner().run(id) { p ->
            if (p.filesDone == 3) controller.pause(id)
        }
        assertEquals(RunResult.Paused(PauseReason.USER), result)
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
        assertNull(dao.batchOnce(id)!!.finishedAt)
        assertEquals(3, dao.tasks(id).count { it.state == TaskState.DONE })
        controller.resume(id)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertEquals(3, drive.opens.size) // completed files were not fetched again
    }

    @Test fun completionCannotOverwriteAnAcknowledgedCancel() = runTest {
        val id = createWholeRoot()
        val result = runner().run(id) { p ->
            if (p.filesDone == 3) controller.cancel(id)
        }
        assertEquals(RunResult.NotRunnable, result)
        assertEquals(BatchState.CANCELLED, dao.batchOnce(id)!!.state)
        assertEquals(3, dao.tasks(id).count { it.state == TaskState.DONE })
        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
    }

    @Test fun anExpansionPlanCannotResurrectAPausedBatch() = runTest {
        val id = createWholeRoot()
        val result = runner().run(id) { p ->
            if (p.phase == BatchProgress.Phase.EXPANDING && p.foldersScanned == 1) controller.pause(id)
        }
        assertEquals(RunResult.Paused(PauseReason.USER), result)
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
        assertTrue(dao.tasks(id).isEmpty())
        assertTrue(drive.opens.isEmpty())
        controller.resume(id)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
    }

    @Test fun anExpansionFailureCannotOverwriteACancel() = runTest {
        val id = createWholeRoot()
        val result = runner().run(id) { p ->
            if (p.phase == BatchProgress.Phase.EXPANDING && p.foldersScanned == 1) {
                controller.cancel(id)
                throw DriveError.NotFound("removed folder")
            }
        }
        assertEquals(RunResult.NotRunnable, result)
        assertEquals(BatchState.CANCELLED, dao.batchOnce(id)!!.state)
        assertTrue(dao.tasks(id).isEmpty())
        assertTrue(drive.opens.isEmpty())
    }

    @Test fun pauseAndCancelCannotChangeAnAlreadyCompletedBatch() = runTest {
        val id = createWholeRoot()
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        controller.pause(id)
        controller.cancel(id)
        assertEquals(BatchState.COMPLETED, dao.batchOnce(id)!!.state)
        assertEquals(0, dao.setRunnerState(id, BatchState.PAUSED, PauseReason.USER))
        assertEquals(0, dao.cancelActiveBatch(id, 2_000))
        assertEquals(3, dao.tasks(id).count { it.state == TaskState.DONE })
    }

    @Test fun serverErrorsRetryWithBackoffAndHonourRetryAfter() = runTest {
        drive.openFailures["a2"] = ArrayDeque(listOf(DriveError.Server(503), DriveError.RateLimited(7_000), DriveError.Server(500)))
        val id = createWholeRoot()
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        val t = dao.tasks(id).single { it.fileId == "a2" }
        assertEquals(TaskState.DONE, t.state)
        assertEquals(3, t.attempts)
        assertEquals(3, delays.size)
        assertTrue(delays[0] in 1_000L..2_000L) // 2 s base with jitter
        assertEquals(7_000L, delays[1]) // Retry-After
        assertTrue(delays[2] in 4_000L..8_000L)
    }

    @Test fun retriesAreBoundedThenFileFailsAndBatchContinues() = runTest {
        drive.openFailures["a2"] = ArrayDeque(List(10) { DriveError.Server(503) })
        val id = createWholeRoot()
        assertEquals(RunResult.Finished(BatchState.COMPLETED_WITH_ERRORS), runner().run(id))
        val t = dao.tasks(id).single { it.fileId == "a2" }
        assertEquals(TaskState.FAILED, t.state)
        assertEquals(FailureReason.RETRIES_EXHAUSTED, t.errorReason)
        assertEquals(5, drive.opens.count { it.first == "a2" })
        assertTrue(file("1989 TV", "Disc 2", "39_Smooth.flac").exists()) // next files still downloaded

        // "Retry failed files" requeues just that one (Drive has recovered).
        drive.openFailures.remove("a2")
        drive.opens.clear()
        controller.retryFailed(id)
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertEquals(listOf("a2" to 0L), drive.opens)
    }

    @Test fun terminalErrorsFailImmediatelyWithSavedReason() = runTest {
        drive.openFailures["a1"] = ArrayDeque(listOf(DriveError.NotFound("a1")))
        drive.openFailures["a2"] = ArrayDeque(listOf(DriveError.CannotDownload("cannotDownloadFile")))
        val id = createWholeRoot()
        assertEquals(RunResult.Finished(BatchState.COMPLETED_WITH_ERRORS), runner().run(id))
        val tasks = dao.tasks(id)
        assertEquals(FailureReason.NOT_FOUND, tasks.single { it.fileId == "a1" }.errorReason)
        assertEquals(FailureReason.CANNOT_DOWNLOAD, tasks.single { it.fileId == "a2" }.errorReason)
        assertTrue(tasks.single { it.fileId == "a2" }.errorMessage!!.contains("cannotDownloadFile"))
        assertEquals(1, drive.opens.count { it.first == "a1" })
        assertTrue(delays.isEmpty())
    }

    @Test fun authFailurePausesBatchInsteadOfFailingEveryFile() = runTest {
        drive.openFailures["a1"] = ArrayDeque(listOf(DriveError.Unauthorized()))
        val id = createWholeRoot()
        assertEquals(RunResult.Paused(PauseReason.AUTH), runner().run(id))
        assertEquals(PauseReason.AUTH, dao.batchOnce(id)!!.pauseReason)
        assertTrue(dao.tasks(id).none { it.state == TaskState.FAILED })
        controller.resume(id)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
    }

    @Test fun lowStoragePausesAndResumesAfterSpaceIsFreed() = runTest {
        free = 500_000 // a1 (700 KB) doesn't fit
        val id = createWholeRoot()
        assertEquals(RunResult.Paused(PauseReason.STORAGE_FULL), runner().run(id))
        assertEquals(TaskState.QUEUED, dao.tasks(id).single { it.fileId == "a1" }.state)
        assertTrue(drive.opens.isEmpty()) // checked before any download
        free = null
        controller.resume(id)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
    }

    @Test fun revokedFolderAccessPausesTheBatch() = runTest {
        accessOk = false
        val id = createWholeRoot()
        assertEquals(RunResult.Paused(PauseReason.DESTINATION_REVOKED), runner().run(id))
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
    }

    @Test fun md5MismatchRestartsOnceThenFails() = runTest {
        drive.contents["b1"] = BytesDrive.bytes(250_000, 99) // served bytes don't match the listed md5
        val id = createWholeRoot()
        assertEquals(RunResult.Finished(BatchState.COMPLETED_WITH_ERRORS), runner().run(id))
        val t = dao.tasks(id).single { it.fileId == "b1" }
        assertEquals(FailureReason.CHECKSUM, t.errorReason)
        assertEquals(2, drive.opens.count { it.first == "b1" }) // one full restart
        assertTrue(root.walk().none { it.name.startsWith("39_Smooth") })
    }

    @Test fun midStreamNetworkDropRetriesWithRangeFromTempLength() = runTest {
        drive.cutAfter["a1"] = 123_456
        val id = createWholeRoot()
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertEquals(listOf("a1" to 0L, "a1" to 123_456L), drive.opens.filter { it.first == "a1" })
        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
    }

    @Test fun persistentNetworkLossHandsBackToSchedulerKeepingTheFileQueued() = runTest {
        drive.openFailures["a1"] = ArrayDeque(List(5) { IOException("unreachable") })
        val id = createWholeRoot()
        assertEquals(RunResult.RetryLater, runner().run(id))
        val b = dao.batchOnce(id)!!
        assertEquals(BatchState.QUEUED, b.state)
        assertEquals(TaskState.QUEUED, dao.tasks(id).single { it.fileId == "a1" }.state)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id)) // network back
    }

    @Test fun remoteChangeWhilePausedRestartsFromZero() = runTest {
        val id = createWholeRoot()
        // The connection drops at 200 KB; with a 1-attempt policy the run hands back with a partial on disk.
        drive.cutAfter["a1"] = 200_000
        val policy = RetryPolicy(maxAttempts = 1, random = Random(1))
        assertEquals(RunResult.RetryLater, runner(policy).run(id))
        assertEquals(200_000L, dao.tasks(id).single { it.fileId == "a1" }.bytesDone)

        val changed = BytesDrive.bytes(650_000, 42)
        drive.contents["a1"] = changed
        drive.items["a1"] = drive.items["a1"]!!.copy(size = changed.size.toLong(), md5 = BytesDrive.md5(changed), modifiedTime = 2_000)
        drive.opens.clear()
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        assertEquals("a1" to 0L, drive.opens.first())
        assertArrayEquals(changed, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
        assertEquals(changed.size.toLong(), dao.tasks(id).single { it.fileId == "a1" }.size)
    }

    @Test fun flattenedPicksAndSubfolderPick() = runTest {
        val id = controller.create(
            NewBatch(
                "R", "1989 TV",
                listOf(PickedItem(drive.items["D2"]!!, emptyList()), PickedItem(drive.items["a2"]!!, listOf("Disc 1"))),
                "dest", keepStructure = true, wifiOnly = false, skipExisting = false,
            ),
        )
        runner().run(id)
        assertTrue(file("Disc 2", "39_Smooth.flac").exists())
        assertTrue(file("Disc 2", "Welcome (shortcut).flac").exists()) // only reachable via shortcut here → kept
        assertTrue(file("Disc 1", "02 Blank Space.flac").exists())
        controller.cancel(id) // no-op on finished
        assertNull(dao.activeBatchId())
    }

    // --- History (M3) ---

    @Test fun historyRetriesOneFailedFileAndCountsOutcomes() = runTest {
        drive.openFailures["a1"] = ArrayDeque(List(10) { DriveError.Server(503) })
        drive.openFailures["a2"] = ArrayDeque(List(10) { DriveError.Server(503) })
        val id = createWholeRoot()
        assertEquals(RunResult.Finished(BatchState.COMPLETED_WITH_ERRORS), runner().run(id))
        var sum = dao.historySummaries().first().single()
        assertEquals(2, sum.failedFiles)
        assertEquals(1, sum.doneFiles) // b1
        assertEquals(b1.size.toLong(), sum.doneBytes)
        assertEquals(2, dao.problems(id).first().count { it.state == TaskState.FAILED })

        drive.openFailures.clear()
        drive.opens.clear()
        controller.retryFile(dao.tasks(id).single { it.fileId == "a2" }.id)
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
        assertEquals(RunResult.Finished(BatchState.COMPLETED_WITH_ERRORS), runner().run(id)) // a1 still failed
        assertEquals(listOf("a2" to 0L), drive.opens)
        sum = dao.historySummaries().first().single()
        assertEquals(1, sum.failedFiles)
        assertEquals(2, sum.doneFiles)
    }

    @Test fun retryFileRespectsTheOneActiveBatchRule() = runTest {
        drive.openFailures["a2"] = ArrayDeque(List(10) { DriveError.Server(503) })
        val id = createWholeRoot()
        runner().run(id)
        val other = controller.create(NewBatch("R", "1989 TV", listOf(PickedItem(drive.items["b1"]!!, emptyList())), "dest", true, false, false))
        try { controller.retryFile(dao.tasks(id).single { it.fileId == "a2" }.id); fail("allowed while another batch is active") }
        catch (e: ActiveBatchExists) { assertEquals(other, e.batchId) }
        assertEquals(TaskState.FAILED, dao.tasks(id).single { it.fileId == "a2" }.state)
    }

    @Test fun downloadAgainCopiesPicksIntoANewSkipExistingBatch() = runTest {
        val id = createWholeRoot()
        controller.cancel(id)
        assertEquals(BatchState.CANCELLED, dao.batchOnce(id)!!.state)
        val again = controller.restart(id)!!
        val nb = dao.batchOnce(again)!!
        assertTrue(nb.skipExisting)
        assertEquals("dest", nb.destTreeUri)
        assertEquals(dao.items(id).map { it.nodeId }, dao.items(again).map { it.nodeId })
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(again))
        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
        val completedAgain = controller.restart(again)!!
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(completedAgain))
        assertTrue(dao.tasks(completedAgain).all { it.state == TaskState.SKIPPED })

        controller.forget(id)
        assertNull(dao.batchOnce(id))
        assertEquals(listOf(completedAgain, again), dao.historySummaries().first().map { it.batch.id })
    }

    @Test fun manualSyncExpandsAgainSavesNewAndChangedFilesAndKeepsEveryOriginal() = runTest {
        val original = createWholeRoot()
        assertNull(controller.syncToDevice(original))
        runner().run(original)
        val changed = BytesDrive.bytes(a1.size, 41)
        drive.contents["a1"] = changed
        drive.items["a1"] = drive.items.getValue("a1").copy(md5 = BytesDrive.md5(changed))
        drive.children.getValue("D1").removeAll { it.id == "a2" }
        drive.folder("D1", "D3", "Bonus")
        drive.file("D3", "new", "bonus.bin", byteArrayOf(4, 2))
        drive.opens.clear()
        val sync = checkNotNull(controller.syncToDevice(original))
        val batch = checkNotNull(dao.batchOnce(sync))
        assertTrue(batch.rootFolderId.isDeviceSync())
        assertFalse(batch.rootFolderId.isAndroidSource())
        assertEquals(BatchState.EXPANDING, batch.state)
        assertEquals(sync, scheduled.last())
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(sync))
        assertEquals(setOf("a1", "new"), drive.opens.map { it.first }.toSet())
        assertArrayEquals(a1, file("1989 TV", "Disc 1", "01 Welcome.flac").readBytes())
        assertArrayEquals(changed, file("1989 TV", "Disc 1", "01 Welcome (2).flac").readBytes())
        assertArrayEquals(a2, file("1989 TV", "Disc 1", "02 Blank Space.flac").readBytes())
        assertArrayEquals(byteArrayOf(4, 2), file("1989 TV", "Disc 1", "Bonus", "bonus.bin").readBytes())
        drive.opens.clear()
        val repeat = checkNotNull(controller.syncToDevice(sync))
        assertEquals(batch.rootFolderId, dao.batchOnce(repeat)?.rootFolderId)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(repeat))
        assertTrue(drive.opens.isEmpty())
        assertEquals("01 Welcome (2).flac", dao.tasks(repeat).single { it.fileId == "a1" }.finalName)
        assertTrue(dao.tasks(repeat).all { it.state == TaskState.SKIPPED })
        assertFalse(file("1989 TV", "Disc 1", "01 Welcome (3).flac").exists())
    }

    @Test fun pickerSyncHashesActualSourceAndDeviceBytesAcrossInterruptionAndHistoryRemoval() = runTest {
        val key = "content://test/document/42"
        val item = drive.file("R", key, "my [notes].txt", "old".toByteArray(), md5 = null)
        val id = controller.create(NewBatch(PICKER_ROOT_ID, "Picked", listOf(PickedItem(item, emptyList())),
            "dest", true, false, false))
        runner().run(id)
        drive.contents[key] = "new".toByteArray() // Same name, size and timestamp.
        drive.cutAfter[key] = 1
        val sync = checkNotNull(controller.syncToDevice(id))
        controller.forget(id)
        assertEquals(listOf(key), dao.pickerSourceIds())
        val rootId = checkNotNull(dao.batchOnce(sync)).rootFolderId
        assertTrue(rootId.isDeviceSync() && rootId.isPickerSource() && rootId.isAndroidSource())
        assertEquals(RunResult.RetryLater, runner(RetryPolicy(maxAttempts = 1)).run(sync))
        assertEquals("old", file("my [notes].txt").readText())
        assertFalse(file("my [notes] (2).txt").exists())
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(sync))
        assertEquals("old", file("my [notes].txt").readText())
        assertEquals("new", file("my [notes] (2).txt").readText())
        drive.opens.clear()
        val next = checkNotNull(controller.syncToDevice(sync))
        runner().run(next)
        assertEquals(listOf(key to 0L), drive.opens)
        assertEquals(TaskState.SKIPPED, dao.tasks(next).single().state)
        assertFalse(file("my [notes] (3).txt").exists())
        file("my [notes] (2).txt").writeText("usr")
        runner().run(checkNotNull(controller.syncToDevice(next)))
        assertEquals("usr", file("my [notes] (2).txt").readText())
        assertEquals("new", file("my [notes] (3).txt").readText())
    }

    @Test fun syncRefreshesSinglePickNameAndDownloadability() = runTest {
        val item = drive.items.getValue("b1").copy(canDownload = false)
        val id = controller.create(NewBatch("R", "Music", listOf(PickedItem(item, emptyList())), "dest", true, false, false))
        runner().run(id)
        assertEquals(TaskState.SKIPPED, dao.tasks(id).single().state)
        drive.items["b1"] = item.copy(name = "renamed.flac", canDownload = true)
        val sync = checkNotNull(controller.syncToDevice(id))
        runner().run(sync)
        assertArrayEquals(b1, file("renamed.flac").readBytes())
        assertEquals(TaskState.DONE, dao.tasks(sync).single().state)
    }

    @Test fun syncCannotCountOneNumberedCopyAsTwoIdenticalSourceFiles() = runTest {
        val first = drive.file("R", "same1", "same.txt", byteArrayOf(1))
        val second = drive.file("R", "same2", "same.txt", byteArrayOf(1))
        val id = controller.create(NewBatch("R", "Music", listOf(first, second).map { PickedItem(it, emptyList()) },
            "dest", true, false, false))
        controller.cancel(id)
        file("same.txt").writeText("x")
        file("same (2).txt").writeBytes(byteArrayOf(1))
        val sync = checkNotNull(controller.syncToDevice(id))
        runner().run(sync)
        val tasks = dao.tasks(sync)
        assertEquals(1, tasks.count { it.state == TaskState.SKIPPED })
        assertEquals(1, tasks.count { it.state == TaskState.DONE })
        assertEquals(2, tasks.map { it.finalName }.distinct().size)
        assertEquals("x", file("same.txt").readText())
        val next = checkNotNull(controller.syncToDevice(sync))
        runner().run(next)
        assertTrue(dao.tasks(next).all { it.state == TaskState.SKIPPED })
    }
}
