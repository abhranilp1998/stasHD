package com.abhranil.stashd.data.drive

import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhranil.stashd.data.db.ActiveBatchExists
import com.abhranil.stashd.data.db.DownloadBatchEntity
import com.abhranil.stashd.data.db.StashdDatabase
import com.abhranil.stashd.download.core.DownloadController
import com.abhranil.stashd.download.core.DownloadScheduler
import com.abhranil.stashd.download.core.NewBatch
import com.abhranil.stashd.download.core.PickedItem
import com.abhranil.stashd.download.core.RunRegistry
import com.abhranil.stashd.testing.ScriptedDrive
import com.abhranil.stashd.testing.folder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PickerGrantsTest {
    private fun tree(path: String) = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:$path")
    private val root = tree("Source")
    private val dest = tree("Copies")

    @Test fun rejectsTheSameTreeAndDescendantsButNotSimilarlyNamedSiblings() {
        assertTrue(isInsideSource(root, root))
        assertTrue(isInsideSource(root, tree("Source/Nested")))
        assertFalse(isInsideSource(root, tree("Source Two")))
        assertFalse(isInsideSource(root, DocumentsContract.buildTreeDocumentUri("other", "primary:Source")))
    }

    @Test fun preventsCopiesResolvingBackIntoTheirOwnSource() {
        val album = tree("Documents/Album")
        assertTrue(isInsideSource(album, tree("Documents")))
        assertTrue(isInsideSource(album, tree("documents/ALBUM/archive")))
        assertTrue(isInsideSource(tree("Documents/Album/Album"), tree("Documents")))
        assertTrue(isInsideSource(root, tree("")))
        assertFalse(isInsideSource(album, tree("Documents/Copies")))
        assertFalse(isInsideSource(tree("Documents/Music/Album"), tree("Documents")))
        assertFalse(isInsideSource(album, DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "secondary:Documents")))
        val file = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/Note.txt")
        assertTrue(isInsideSource(file, tree("Documents")))
        assertFalse(isInsideSource(file, tree("Documents/Copies")))
    }

    @Test fun pickedUrisAreNeverListedThroughTheDriveClient() = runTest {
        val drive = ScriptedDrive()
        val picker = ScriptedDrive()
        val router = SourceRepository(drive, picker)
        router.listChildren(root.toString(), null)
        router.listChildren("real-id", "key")
        assertEquals(root.toString(), picker.calls.single().folderId)
        assertEquals(ScriptedDrive.Call("real-id", "key", null), drive.calls.single())
    }

    @Test fun pruningRetainsDestinationAndSharedSourcesUntilLastHistoryRecordIsRemoved() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(dest, flags)
        fun held() = resolver.persistedUriPermissions.map { it.uri }.toSet()
        val scheduler = object : DownloadScheduler {
            override suspend fun schedule(batch: DownloadBatchEntity) = Unit
            override fun unschedule(batchId: Long) = Unit
        }
        val db = Room.inMemoryDatabaseBuilder(context, StashdDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.downloadDao()
            val controller = DownloadController(dao, scheduler, RunRegistry(), { error("No writes in this test") })
            val grants = PickerGrants(context, dao, controller, PickerRepository(context), backgroundScope)
            fun request(path: String) = NewBatch(PICKER_ROOT_ID, path, listOf(PickedItem(folder(tree(path).toString()), emptyList())),
                dest.toString(), keepStructure = true, wifiOnly = false, skipExisting = false)
            val first = grants.start(request("Source"))
            assertEquals(listOf(root.toString()), dao.pickerSourceIds())
            assertEquals(setOf(root, dest), held())
            try { grants.start(request("Unused")); fail() } catch (_: ActiveBatchExists) {}
            assertEquals(setOf(root, dest), held())
            controller.cancel(first)
            val second = grants.start(request("Source"))
            controller.forget(first)
            grants.prune()
            assertEquals(setOf(root, dest), held())
            controller.cancel(second)
            controller.forget(second)
            grants.prune()
            assertEquals(setOf(dest), held())
        } finally { db.close() }
    }
}
