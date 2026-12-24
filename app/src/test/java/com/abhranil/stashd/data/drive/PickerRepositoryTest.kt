package com.abhranil.stashd.data.drive

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.core.app.ApplicationProvider
import com.abhranil.stashd.download.core.ChecksumMismatch
import com.abhranil.stashd.download.core.FileDownloader
import com.abhranil.stashd.download.core.FileJob
import com.abhranil.stashd.download.core.FileJobListener
import com.abhranil.stashd.download.core.PickedItem
import com.abhranil.stashd.download.core.RemoteFingerprint
import com.abhranil.stashd.download.core.SelectionExpander
import com.abhranil.stashd.download.storage.FileTreeDestination
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PickerRepositoryTest {
    private lateinit var provider: Files
    private lateinit var repo: PickerRepository
    private val root = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root")
    private val file = DocumentsContract.buildDocumentUri(AUTHORITY, "track")

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        provider = Robolectric.setupContentProvider(Files::class.java, AUTHORITY)
        provider.file = File(context.cacheDir, "picked.bin").apply { writeText("abcdefgh") }
        repo = PickerRepository(context)
    }

    @Test fun treeExpansionKeepsTheGrantAndNestedPath() = runTest {
        val album = repo.fileMetadata(root.toString(), null)
        assertTrue(album.isFolder)
        assertEquals(root.toString(), album.id)
        val rootPage = repo.listPage(album.id, null)
        assertTrue(rootPage.items.first().isFolder)
        assertEquals(0L, rootPage.items.last().size)
        val plan = SelectionExpander(repo).expand(listOf(PickedItem(album, emptyList())), keepStructure = true)
        assertEquals(2, plan.foldersScanned)
        assertEquals(2, plan.files.size)
        val track = plan.files.single { it.name == "song.bin" }
        assertEquals(listOf("Album", "Disc 1"), track.dirSegments)
        assertEquals(DocumentsContract.buildDocumentUriUsingTree(root, "track").toString(), track.fileId)
        repo.openDownload(track.fileId, null, 0).use { assertEquals("abcdefgh", it.source.readUtf8()) }
    }

    @Test fun resumesFromExactOffsetOnASeekableFile() = runTest {
        repo.openDownload(file.toString(), null, 3).use {
            assertEquals(3L, it.offset)
            assertEquals(8L, it.totalSize)
            assertEquals("defgh", it.source.readUtf8())
        }
        try { repo.openDownload(file.toString(), null, 9).close(); fail() }
        catch (e: DriveError.RangeNotSatisfiable) { assertEquals(8L, e.totalSize) }
    }

    @Test fun changedPartialCannotBePublishedEvenWithStableProviderSizeAndTimestamp() = runTest {
        val dir = File(provider.file.parentFile, "resume").apply { mkdirs() }
        val partial = File(dir, "song.bin.stashdpart").apply { writeText("abX") }
        val listener = RecordingListener()
        try {
            FileDownloader(repo).download(pendingJob(), FileTreeDestination(dir) { null }, listener)
            fail("a replaced prefix was accepted")
        } catch (_: ChecksumMismatch) {}
        assertFalse(File(dir, "song.bin").exists())
        assertFalse(partial.exists())
        assertEquals(0L, listener.last)
        FileDownloader(repo).download(pendingJob(), FileTreeDestination(dir) { null }, listener)
        assertEquals("abcdefgh", File(dir, "song.bin").readText())
    }

    @Test fun sourceChangedDuringReadCannotBePublished() = runTest {
        val dir = File(provider.file.parentFile, "changed").apply { mkdirs() }
        val listener = RecordingListener { if (it > 0) provider.modified = 43L }
        try {
            FileDownloader(repo).download(pendingJob(), FileTreeDestination(dir) { null }, listener)
            fail("a changed source was accepted")
        } catch (_: ChecksumMismatch) {}
        assertEquals(43L, listener.changed?.modifiedTime)
        assertEquals(0L, listener.last)
        assertFalse(File(dir, "song.bin").exists())
        assertFalse(File(dir, "song.bin.stashdpart").exists())
    }

    private fun pendingJob() = FileJob(
        1, file.toString(), null, emptyList(), "song.bin", RemoteFingerprint(8L, null, 42L),
        finalName = "song.bin", tempName = "song.bin.stashdpart", refreshOnStart = true,
    )

    private class RecordingListener(val onProgress: (Long) -> Unit = {}) : FileJobListener {
        var last = -1L
        var changed: RemoteFingerprint? = null
        override suspend fun namesClaimed(finalName: String, tempName: String) = Unit
        override suspend fun remoteChanged(now: RemoteFingerprint) { changed = now }
        override suspend fun progress(bytesDone: Long) { last = bytesDone; onProgress(bytesDone) }
    }

    @Test fun unknownSizeOrModifiedTimeRestartsAtByteZero() = runTest {
        provider.size = null
        assertNull(repo.fileMetadata(file.toString(), null).size)
        repo.openDownload(file.toString(), null, 3).use {
            assertEquals(0L, it.offset)
            assertEquals("abcdefgh", it.source.readUtf8())
        }
        provider.size = 8L
        provider.modified = null
        repo.openDownload(file.toString(), null, 3).use {
            assertEquals(0L, it.offset)
            assertEquals("abcdefgh", it.source.readUtf8())
        }
    }

    @Test fun boundedAssetDoesNotSeekIntoTheBackingFilesPrefix() = runTest {
        provider.file.writeText("--abcdefgh++")
        provider.bounded = true
        repo.openDownload(file.toString(), null, 3).use {
            assertEquals(0L, it.offset)
            assertEquals("abcdefgh", it.source.readUtf8())
        }
    }

    @Test fun deniedReadRequiresChoosingTheSourceAgain() = runTest {
        provider.revoked = true
        try { repo.fileMetadata(file.toString(), null); fail() } catch (e: DriveError.Forbidden) {
            assertEquals("sourceAccessLost", e.reason)
            assertTrue(e.message.orEmpty().contains("again"))
        }
    }

    @Test fun loadingAndErroredListingsCannotBeAcceptedAsComplete() = runTest {
        provider.loading = true
        assertFalse(repo.listChildren(root.toString(), null).isComplete)
        provider.loading = false
        provider.error = true
        try { repo.listChildren(root.toString(), null); fail() } catch (_: IOException) {}
        provider.error = false
        provider.partial = true
        try { repo.fileMetadata(file.toString(), null); fail() } catch (_: IOException) {}
    }

    /** A read-only provider with one nested folder, a regular file and an empty file. */
    class Files : ContentProvider() {
        lateinit var file: File
        var size: Long? = 8L
        var modified: Long? = 42L
        var revoked = false
        var bounded = false
        var partial = false
        var loading = false
        var error = false

        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): Cursor {
            if (revoked) throw SecurityException("Grant revoked")
            val id = DocumentsContract.getDocumentId(uri)
            val cursor = MatrixCursor(arrayOf(
                Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
            ))
            val children = uri.lastPathSegment == "children"
            val ids = when {
                !children -> listOf(id)
                id == "root" -> listOf("disc", "empty")
                id == "disc" -> listOf("track")
                else -> error("Unexpected parent")
            }
            for (entry in ids) {
                val row = when (entry) {
                    "root" -> arrayOf<Any?>(entry, "Album", Document.MIME_TYPE_DIR, null, null, 0)
                    "disc" -> arrayOf<Any?>(entry, "Disc 1", Document.MIME_TYPE_DIR, null, null, 0)
                    "empty" -> arrayOf<Any?>(entry, "empty.txt", "text/plain", 0L, modified, 0)
                    else -> arrayOf<Any?>(entry, "song.bin", getType(uri), size, modified, if (partial) Document.FLAG_PARTIAL else 0)
                }
                cursor.addRow(row)
            }
            cursor.extras = Bundle().apply {
                if (loading) putBoolean(DocumentsContract.EXTRA_LOADING, true)
                if (error) putString(DocumentsContract.EXTRA_ERROR, "Provider error")
            }
            return cursor
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            check(mode == "r")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor =
            if (bounded) AssetFileDescriptor(openFile(uri, mode), 2, 8)
            else AssetFileDescriptor(openFile(uri, mode), 0, AssetFileDescriptor.UNKNOWN_LENGTH)

        override fun insert(uri: Uri, values: ContentValues?): Uri = error("Read only")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = error("Read only")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("Read only")
    }

    companion object {
        private const val AUTHORITY = "com.abhranil.stashd.picker.test"
    }
}
