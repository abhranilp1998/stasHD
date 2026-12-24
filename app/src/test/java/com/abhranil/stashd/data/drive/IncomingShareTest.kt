package com.abhranil.stashd.data.drive

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.abhranil.stashd.BuildConfig
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class IncomingShareTest {
    private val first = Uri.parse("content://example.docs/notes/file-1")
    private val second = Uri.parse("content://example.docs/notes/file-2")
    private fun send(uri: Uri) = Intent(Intent.ACTION_SEND).setType("text/plain")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_STREAM, uri)
    private fun many(vararg uris: Uri) = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(*uris))

    @Test fun prefersFileOverCaptionAndDeduplicatesFilesInOrder() {
        val single = send(first).putExtra(Intent.EXTRA_TEXT, "a caption")
        assertEquals(listOf(first), (IncomingShare.read(single) as IncomingShare.Files).uris)
        assertEquals(listOf(second, first), (IncomingShare.read(many(second, first, second)) as IncomingShare.Files).uris)
    }

    @Test fun supportsMirroredClipAndClipOnlyAndRejectsConflictingExtras() {
        val share = send(first)
        share.clipData = ClipData.newRawUri("file", first)
        assertEquals(listOf(first), (IncomingShare.read(share) as IncomingShare.Files).uris)
        share.putExtra(Intent.EXTRA_STREAM, second)
        assertTrue(IncomingShare.read(share) is IncomingShare.Invalid)
        share.removeExtra(Intent.EXTRA_STREAM)
        assertEquals(listOf(first), (IncomingShare.read(share) as IncomingShare.Files).uris)
    }

    @Test fun rejectsUngrantableUrisAndPartialIntake() {
        assertNull(IncomingShare.read(Intent(Intent.ACTION_MAIN)))
        assertTrue(IncomingShare.read(send(first).setFlags(0)) is IncomingShare.Invalid)
        listOf("file:///sdcard/private", "https://example.org", "content://", "content://example/tree/123",
            "content://${BuildConfig.APPLICATION_ID}.provider/report", "content://4@provider/file").forEach {
            assertTrue(it, IncomingShare.read(many(first, Uri.parse(it))) is IncomingShare.Invalid)
        }
        assertTrue(IncomingShare.read(many(*Array(101) { first })) is IncomingShare.Invalid)
        assertTrue(IncomingShare.read(send(first).putExtra(Intent.EXTRA_STREAM, "text")) is IncomingShare.Invalid)
    }

    @Test fun normalizesDriveTextAndDropsUnrelatedParameters() {
        val url = "https://drive.google.com/drive/u/1/folders/ABC123456789?usp=sharing&resourcekey=0-x#private"
        val request = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, url)
        assertEquals("https://drive.google.com/drive/folders/ABC123456789?resourcekey=0-x",
            (IncomingShare.read(request) as IncomingShare.Link).url)
        assertEquals("https://drive.google.com/open?id=ABC123456789&resourcekey=0-x",
            driveHandoffUrl("drive.google.com/open?id=ABC123456789&resourcekey=0-x"))
        assertEquals("https://drive.google.com/file/d/ABC123456789/view",
            driveHandoffUrl("drive.google.com/file/d/ABC123456789/view?usp=sharing"))
    }

    @Test fun neverForwardsUntrustedLinksOrExtraData() {
        listOf("http://drive.google.com", "intent://drive.google.com", "https://example.org@drive.google.com",
            "https://drive.google.com.example.org", "https://drive.google.com:9000",
            "https://drive.google.com/path").forEach {
            assertNull(it, driveHandoffUrl("$it/drive/folders/ABC123456789"))
        }
        assertNull(driveHandoffUrl("https://drive.google.com/open?id=ABC123456789&resourcekey=0-x%26other"))
        assertTrue(IncomingShare.read(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "Private note")) is IncomingShare.Invalid)
    }
}
