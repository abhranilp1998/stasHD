package com.abhranil.stashd.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhranil.stashd.data.auth.*
import com.abhranil.stashd.data.db.*
import com.abhranil.stashd.data.drive.DriveItem
import com.abhranil.stashd.data.drive.PICKER_ROOT_ID
import com.abhranil.stashd.data.settings.SettingsStore
import com.abhranil.stashd.download.core.*
import com.abhranil.stashd.download.progress.ProgressBus
import com.abhranil.stashd.download.storage.FileTreeDestination
import com.abhranil.stashd.testing.MemoryFolderCache
import com.abhranil.stashd.testing.ScriptedDrive
import com.abhranil.stashd.ui.screens.BrowserViewModel
import com.abhranil.stashd.ui.screens.DownloadsViewModel
import com.abhranil.stashd.ui.screens.networkWaitLabel
import com.abhranil.stashd.ui.screens.summaryLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadsRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: StashdDatabase
    private lateinit var vm: DownloadsViewModel
    private lateinit var controller: DownloadController
    private lateinit var authorizer: DriveAuthorizer
    private val handle = SavedStateHandle()
    private val models = ViewModelStore()
    private val scheduled = mutableListOf<Long>()
    private val scheduledSignal = CompletableDeferred<Long>()
    private var authorization: AuthorizationOutcome = AuthorizationOutcome.Granted
    private var consent: ConsentResult = ConsentResult.Granted
    private var authorizationCalls = 0
    private val dao get() = db.downloadDao()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, StashdDatabase::class.java).allowMainThreadQueries().build()
        val scheduler = object : DownloadScheduler {
            override suspend fun schedule(batch: DownloadBatchEntity) { scheduled += batch.id; scheduledSignal.complete(batch.id) }
            override fun unschedule(batchId: Long) {}
        }
        controller = DownloadController(dao, scheduler, RunRegistry(), DestinationFactory { FileTreeDestination(tmp.root) })
        authorizer = object : DriveAuthorizer {
            override suspend fun authorize(): AuthorizationOutcome { authorizationCalls++; return authorization }
            override fun completeConsent(resultCode: Int, data: Intent?) = consent
            override suspend fun onAccountChanged(newEmail: String?) {}
            override suspend fun forget() {}
        }
        vm = model(handle)
    }

    private fun model(saved: SavedStateHandle, email: String? = "owner@example.test") =
        DownloadsViewModel(dao, ProgressBus(), controller, authorizer, object : SelectedAccount {
            override suspend fun email() = email
        }, saved).also { models.put("downloads", it) }

    @After fun tearDown() { models.clear(); db.close(); Dispatchers.resetMain() }

    private suspend fun paused(reason: PauseReason, root: String = "root"): Long = dao.createBatch(
        DownloadBatchEntity(rootFolderId = root, rootName = "Music", destTreeUri = "dest", keepStructure = true,
            wifiOnly = false, skipExisting = false, state = BatchState.PAUSED, pauseReason = reason, createdAt = 1),
        emptyList(),
    )

    @Test fun resumeWaitsForInteractiveConsentBeforeScheduling() = runTest {
        val id = paused(PauseReason.NEEDS_CONSENT)
        authorization = AuthorizationOutcome.NeedsConsent(PendingIntent.getActivity(
            ApplicationProvider.getApplicationContext(), 1, Intent("test.consent"), PendingIntent.FLAG_IMMUTABLE,
        ))
        vm.resumeBatch(id).join()
        assertNotNull(vm.consentIntent.value)
        assertTrue(scheduled.isEmpty())
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
        vm.onConsentResult(Activity.RESULT_OK, null)
        assertEquals(id, scheduledSignal.await())
        assertEquals(listOf(id), scheduled)
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
    }

    @Test fun cancelledConsentKeepsTheBatchPausedAndExplainsHowToRetry() = runTest {
        val id = paused(PauseReason.AUTH)
        authorization = AuthorizationOutcome.NeedsConsent(PendingIntent.getActivity(
            ApplicationProvider.getApplicationContext(), 2, Intent("test.consent"), PendingIntent.FLAG_IMMUTABLE,
        ))
        vm.resumeBatch(id).join()
        consent = ConsentResult.Cancelled
        vm.onConsentResult(Activity.RESULT_CANCELED, null)
        assertTrue(scheduled.isEmpty())
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
        assertTrue(vm.error.value!!.contains("Resume"))
    }

    @Test fun silentRenewalSchedulesOnlyAfterAccessHasBeenGranted() = runTest {
        val id = paused(PauseReason.AUTH)
        vm.resumeBatch(id).join()
        assertEquals(1, authorizationCalls)
        assertEquals(listOf(id), scheduled)
    }

    @Test fun pickerResumeDoesNotAskForGoogleEvenAfterAccountSignOut() = runTest {
        val id = paused(PauseReason.AUTH, PICKER_ROOT_ID)
        vm = model(SavedStateHandle(), email = null)
        authorization = AuthorizationOutcome.Failed("Unexpected Google prompt")
        vm.resumeBatch(id).join()
        assertEquals(0, authorizationCalls)
        assertFalse(vm.signInRequired.value)
        assertEquals(listOf(id), scheduled)
        assertEquals(BatchState.QUEUED, dao.batchOnce(id)!!.state)
    }

    @Test fun offlinePickerCopiesDoNotReportWaitingForNetworkUnlessConstrained() = runTest {
        val id = paused(PauseReason.USER, PICKER_ROOT_ID)
        val local = dao.batchOnce(id)!!.copy(state = BatchState.QUEUED, pauseReason = null)
        assertNull(networkWaitLabel(local, connected = false, metered = true))
        assertEquals("Waiting for a connection", networkWaitLabel(local.copy(rootFolderId = "drive"), false, true))
        assertEquals("Waiting for an unmetered connection", networkWaitLabel(local.copy(wifiOnly = true), true, true))
    }

    @Test fun recreationWhileConsentIsOpenKeepsTheBatchAndConsumesItOnce() = runTest {
        val id = paused(PauseReason.NEEDS_CONSENT)
        authorization = AuthorizationOutcome.NeedsConsent(PendingIntent.getActivity(
            ApplicationProvider.getApplicationContext(), 3, Intent("test.consent"), PendingIntent.FLAG_IMMUTABLE,
        ))
        vm.resumeBatch(id).join()
        vm.consentLaunched()
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        vm = model(restored)
        vm.onConsentResult(Activity.RESULT_OK, null)
        assertEquals(id, scheduledSignal.await())
        assertNull(restored.get<Long>("pendingConsentBatchId"))
        assertEquals(listOf(id), scheduled)
    }

    @Test fun oldHistoryOpensItsOwnSavedFilesEvenWhileAnotherBatchIsActive() = runTest {
        val old = paused(PauseReason.USER)
        dao.insertTasks(listOf(
            FileTaskEntity(
                batchId = old, sourceKey = "source", fileId = "file", resourceKey = null,
                dirSegments = listOf("nested"), plannedName = "sample.txt", size = 4, md5 = null,
                modifiedTime = 1, state = TaskState.DONE, bytesDone = 4, finalUri = "content://saved/file",
            ),
        ))
        dao.finishBatch(old, BatchState.COMPLETED, null, 2)
        val newer = paused(PauseReason.USER)
        vm = model(SavedStateHandle(mapOf("batchId" to old)))
        assertEquals(newer, dao.activeBatchId())
        assertEquals(old, vm.batch.first { it != null }!!.id)
        assertEquals("content://saved/file", vm.completed.first { it.isNotEmpty() }.single().finalUri)
        assertTrue(scheduled.isEmpty())
    }

    @Test fun historyAndDownloadsUseTheSameCountForSkippedExistingFiles() = runTest {
        val id = paused(PauseReason.USER)
        val batch = dao.batchOnce(id)!!.copy(totalFiles = 3)
        val summary = BatchSummary(batch, doneFiles = 2, failedFiles = 0, skippedTasks = 1, doneBytes = 8, taskCount = 3)
        assertEquals("2 of 2 files · 8 B · 1 skipped", summaryLine(summary))
        val sync = batch.copy(rootFolderId = "sync:picker:documents")
        assertEquals("2 saved · 8 B · 1 skipped", summaryLine(summary.copy(batch = sync)))
        assertEquals("0 saved · 0 B · 3 skipped", summaryLine(summary.copy(
            batch = sync, doneFiles = 0, doneBytes = 0, skippedTasks = 3,
        )))
    }

    @Test fun revokedFolderCannotBeRescheduledWithoutRepair() = runTest {
        val id = paused(PauseReason.DESTINATION_REVOKED)
        vm.resumeBatch(id).join()
        assertTrue(scheduled.isEmpty())
        assertEquals(BatchState.PAUSED, dao.batchOnce(id)!!.state)
    }

    @Test fun staleFolderResultCannotChangeOrResumeTheNextDownload() = runTest {
        val old = paused(PauseReason.DESTINATION_REVOKED)
        dao.finishBatch(old, BatchState.CANCELLED, null, 2)
        val current = paused(PauseReason.DESTINATION_REVOKED)
        assertEquals(current, vm.batch.first { it != null }!!.id)
        vm.restoreDestination(old, "unrelated")
        assertTrue(vm.error.first { it != null }!!.contains("no longer"))
        assertEquals("dest", dao.batchOnce(current)!!.destTreeUri)
        assertEquals(BatchState.PAUSED, dao.batchOnce(current)!!.state)
        assertTrue(scheduled.isEmpty())
    }

    @Test fun restoringAPickerDestinationCannotCopyAFolderIntoItself() = runTest {
        val id = paused(PauseReason.DESTINATION_REVOKED, PICKER_ROOT_ID)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AInputs"
        dao.insertItems(listOf(DownloadItemEntity(
            batchId = id, nodeId = tree, name = "Inputs", mimeType = DriveItem.MIME_FOLDER,
            resourceKey = null, targetId = null, targetMimeType = null, targetResourceKey = null,
            size = null, md5 = null, modifiedTime = 1, canDownload = true, parentNames = emptyList(), sortOrder = 0,
        )))
        var persisted = false
        vm.restoreDestination(id, "$tree%2FSaved") { persisted = true }
        assertTrue(vm.error.first { it != null }!!.contains("outside"))
        assertFalse(persisted)
        assertEquals("dest", dao.batchOnce(id)!!.destTreeUri)
        assertTrue(scheduled.isEmpty())
    }

    @Test fun conflictKeepsBrowserSelectionAndLinksToTheExactBlockingBatch() = runTest {
        val blocking = paused(PauseReason.USER)
        val settings = SettingsStore(ApplicationProvider.getApplicationContext())
        settings.setDestination("dest")
        val browser = BrowserViewModel(
            SavedStateHandle(mapOf("folderId" to "next")), ScriptedDrive(), MemoryFolderCache(),
            authorizer, settings, controller,
        )
        models.put("browser", browser)
        browser.settings.first { it.lastDestTreeUri == "dest" }
        browser.toggleCurrentFolder()
        val opened = CompletableDeferred<Long>()
        browser.startDownload { opened.complete(it) }
        assertEquals(blocking, browser.startError.first { it != null }!!.activeBatchId)
        assertFalse(opened.isCompleted)
        assertTrue(browser.state.value.currentFolderSelected)
        browser.starting.first { !it }
        controller.cancel(blocking)
        browser.startDownload { opened.complete(it) }
        assertEquals(scheduledSignal.await(), opened.await())
        assertFalse(browser.state.value.currentFolderSelected)
        assertNull(browser.startError.value)
    }

    @Test fun retryingAnOlderBatchShowsTheActiveBatchInsteadOfTheNewestHistoryEntry() = runTest {
        val old = paused(PauseReason.USER)
        dao.finishBatch(old, BatchState.COMPLETED, null, 2)
        val newer = dao.createBatch(dao.batchOnce(old)!!.copy(id = 0, createdAt = 10, state = BatchState.COMPLETED), emptyList())
        dao.setBatchState(old, BatchState.PAUSED, PauseReason.USER)
        assertEquals(newer, dao.history().first().first().id)
        assertEquals(old, vm.batch.first { it != null }!!.id)
    }

    @Test fun downloadAgainReportsTheNewBatchForNavigation() = runTest {
        val old = paused(PauseReason.USER)
        dao.insertItems(listOf(DownloadItemEntity(
            batchId = old, nodeId = "file", name = "sample.bin", mimeType = "application/octet-stream",
            resourceKey = null, targetId = null, targetMimeType = null, targetResourceKey = null,
            size = 1, md5 = null, modifiedTime = 1, canDownload = true, parentNames = emptyList(), sortOrder = 0,
        )))
        dao.finishBatch(old, BatchState.CANCELLED, null, 2)
        assertEquals(old, vm.batch.first { it != null }!!.id)
        val opened = CompletableDeferred<Long>()
        vm.restart { opened.complete(it) }
        val newId = opened.await()
        assertNotEquals(old, newId)
        assertEquals(listOf(newId), scheduled)
        assertEquals(BatchState.CANCELLED, dao.batchOnce(old)!!.state)
        assertEquals(BatchState.EXPANDING, dao.batchOnce(newId)!!.state)
    }
}
