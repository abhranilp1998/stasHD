package com.abhranil.stashd.data.drive

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.data.db.BatchState
import com.abhranil.stashd.data.db.DownloadBatchEntity
import com.abhranil.stashd.data.db.FailureReason
import com.abhranil.stashd.data.db.StashdDatabase
import com.abhranil.stashd.download.core.BatchRunner
import com.abhranil.stashd.download.core.DestinationFactory
import com.abhranil.stashd.download.core.DownloadController
import com.abhranil.stashd.download.core.DownloadScheduler
import com.abhranil.stashd.download.core.FileDownloader
import com.abhranil.stashd.download.core.NewBatch
import com.abhranil.stashd.download.core.PickedItem
import com.abhranil.stashd.download.core.RunRegistry
import com.abhranil.stashd.download.core.RunResult
import com.abhranil.stashd.download.storage.FileTreeDestination
import com.abhranil.stashd.testing.ScriptedDrive
import com.abhranil.stashd.testing.file
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SharedFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val authority = "test.stashd.sharedfiles"
    private val uri = DocumentsContract.buildDocumentUri(authority, "track").buildUpon()
        .appendQueryParameter("private", "not-for-room").build()
    private val drive = ScriptedDrive()
    private lateinit var context: Context
    private lateinit var db: StashdDatabase
    private val dao get() = db.downloadDao()
    private lateinit var repo: PickerRepository
    private lateinit var controller: DownloadController
    private lateinit var destinations: DestinationFactory
    private var granted = true
    private var scheduleError = false
    private val scheduled = mutableListOf<Long>()

    @Before fun setUp() {
        context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int): Int =
                if (granted && modeFlags == Intent.FLAG_GRANT_READ_URI_PERMISSION) PackageManager.PERMISSION_GRANTED
                else PackageManager.PERMISSION_DENIED
        }
        val provider = Robolectric.setupContentProvider(PickerRepositoryTest.Files::class.java, authority)
        provider.file = tmp.newFile("original").apply { writeText("abcdefgh") }
        repo = PickerRepository(context)
        db = Room.inMemoryDatabaseBuilder(context, StashdDatabase::class.java).allowMainThreadQueries().build()
        val scheduler = object : DownloadScheduler {
            override suspend fun schedule(batch: DownloadBatchEntity) {
                if (scheduleError) throw IOException("Scheduling unavailable")
                scheduled += batch.id
            }
            override fun unschedule(batchId: Long) = Unit
        }
        val dir = tmp.newFolder("copies")
        destinations = DestinationFactory { FileTreeDestination(dir) { null } }
        controller = DownloadController(dao, scheduler, RunRegistry(), destinations)
    }

    @After fun close() = db.close()

    private fun request(source: Uri = uri) = NewBatch(
        SHARE_ROOT_ID, source.toString(), listOf(PickedItem(file(source.toString()), listOf(source.toString()))),
        "destination", keepStructure = false, wifiOnly = false, skipExisting = false,
    )

    private fun runner(documents: PickerRepository = repo): BatchRunner {
        val router = SourceRepository(drive, documents)
        return BatchRunner(dao, router, destinations, FileDownloader(router))
    }

    @Test fun temporarySourceIsCopiedWithoutStoringItsUriOrTakingAPersistedGrant() = runTest {
        val grants = PickerGrants(context, dao, controller, repo, backgroundScope)
        val batch = request()
        val id = grants.startShared(batch.copy(picks = batch.picks + batch.picks))
        val item = dao.items(id).single()
        assertTrue(item.nodeId.startsWith("share:"))
        assertEquals("song.bin", item.name)
        assertTrue(item.parentNames.isEmpty())
        assertTrue(dao.pickerSourceIds().isEmpty())
        assertFalse(dao.batchOnce(id).toString().contains("content://"))
        assertFalse(item.toString().contains("content://"))
        assertTrue(context.contentResolver.persistedUriPermissions.isEmpty())
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        val task = dao.tasks(id).single()
        assertEquals(item.nodeId, task.fileId)
        assertEquals(item.nodeId, task.sourceKey)
        assertFalse(task.toString().contains("not-for-room"))
        assertEquals("abcdefgh", File(tmp.root, "copies/song.bin").readText())
        assertTrue(drive.metadataCalls.isEmpty())
        assertNull(controller.restart(id))
        assertNull(controller.syncToDevice(id))
        assertEquals(listOf(id), scheduled)
    }

    @Test fun noReadPermissionOrNonFileInputNeverCreatesABatch() = runTest {
        val grants = PickerGrants(context, dao, controller, repo, backgroundScope)
        granted = false
        assertTrue(runCatching { grants.startShared(request()) }.exceptionOrNull() is DriveError.Forbidden)
        granted = true
        for (source in listOf(Uri.parse("file:///tmp/test"), DocumentsContract.buildTreeDocumentUri(authority, "root"),
            DocumentsContract.buildDocumentUri(authority, "disc"))) {
            assertTrue(runCatching { grants.startShared(request(source)) }.isFailure)
        }
        assertTrue(runCatching { controller.create(request()) }.isFailure)
        assertTrue(scheduled.isEmpty())
        assertNull(dao.activeBatchId())
    }

    @Test fun cancellationReleasesTemporarySourcesEvenWhenAndroidStillAllowsAccess() = runTest {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val grants = PickerGrants(context, dao, controller, repo, owner)
            val id = grants.startShared(request())
            val key = dao.items(id).single().nodeId
            assertEquals("song.bin", repo.fileMetadata(key, null).name)
            controller.cancel(id)
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { owner.coroutineContext.job.children.forEach { it.join() } }
            }
            assertTrue(runCatching { repo.fileMetadata(key, null) }.exceptionOrNull() is DriveError.Forbidden)
            assertEquals("song.bin", repo.sharedFile(uri).name)
        } finally {
            owner.cancel()
        }
    }

    @Test fun expiredGrantCannotBeReusedOrRetriedFromHistory() = runTest {
        val grants = PickerGrants(context, dao, controller, repo, backgroundScope)
        val id = grants.startShared(request())
        granted = false
        assertEquals(RunResult.Finished(BatchState.COMPLETED_WITH_ERRORS), runner().run(id))
        val failed = dao.tasks(id).single()
        assertEquals(FailureReason.FORBIDDEN, failed.errorReason)
        assertFalse(failed.toString().contains("not-for-room"))
        controller.retryFile(failed.id)
        controller.retryFailed(id)
        assertNull(controller.restart(id))
        assertNull(dao.activeBatchId())
        assertEquals(listOf(id), scheduled)
    }

    @Test fun processLossCannotResolveAnOldShareThroughDriveOrAnotherProvider() = runTest {
        val grants = PickerGrants(context, dao, controller, repo, backgroundScope)
        val id = grants.startShared(request())
        val newProcess = PickerRepository(context)
        assertEquals(RunResult.Finished(BatchState.COMPLETED_WITH_ERRORS), runner(newProcess).run(id))
        assertEquals(FailureReason.FORBIDDEN, dao.tasks(id).single().errorReason)
        assertTrue(drive.metadataCalls.isEmpty())
        assertFalse(File(tmp.root, "copies/song.bin").exists())
    }

    @Test fun failedSchedulingAndConflictingShareLeaveOriginalAvailableForResume() = runTest {
        val grants = PickerGrants(context, dao, controller, repo, backgroundScope)
        scheduleError = true
        assertTrue(runCatching { grants.startShared(request()) }.exceptionOrNull() is IOException)
        val id = checkNotNull(dao.activeBatchId())
        val key = dao.items(id).single().nodeId
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)?.state)
        assertTrue(runCatching { grants.startShared(request()) }.exceptionOrNull() is ActiveBatchExists)
        scheduleError = false
        controller.resume(id)
        assertEquals(RunResult.Finished(BatchState.COMPLETED), runner().run(id))
        val next = grants.startShared(request())
        assertNotEquals(key, dao.items(next).single().nodeId)
        assertTrue(runCatching { repo.fileMetadata(key, null) }.exceptionOrNull() is DriveError.Forbidden)
        controller.cancel(next)
        assertNull(controller.restart(next))
    }
}
