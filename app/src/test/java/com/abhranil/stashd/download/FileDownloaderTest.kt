package com.abhranil.stashd.download

import com.abhranil.stashd.data.drive.DriveApiConfig
import com.abhranil.stashd.data.drive.DriveError
import com.abhranil.stashd.data.drive.RealDriveRepository
import com.abhranil.stashd.download.core.ChecksumMismatch
import com.abhranil.stashd.download.core.FileDownloader
import com.abhranil.stashd.download.core.FileDownloader.Companion.toHex
import com.abhranil.stashd.download.core.FileJob
import com.abhranil.stashd.download.core.FileJobListener
import com.abhranil.stashd.download.core.FileOutcome
import com.abhranil.stashd.download.core.RemoteFingerprint
import com.abhranil.stashd.download.storage.DestDir
import com.abhranil.stashd.download.storage.Destination
import com.abhranil.stashd.download.storage.FileTreeDestination
import com.abhranil.stashd.download.storage.StorageError
import com.abhranil.stashd.testing.BytesDrive
import com.abhranil.stashd.testing.FakeTokenProvider
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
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
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class FileDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private lateinit var downloader: FileDownloader
    private lateinit var dest: FileTreeDestination
    private lateinit var root: File
    private var free: Long? = null

    private val content = ByteArray(300_000) { ((it * 7) % 256).toByte() }
    private val md5 = MessageDigest.getInstance("MD5").digest(content).toHex()
    private val fp = RemoteFingerprint(content.size.toLong(), md5, 1_000L)

    private class Recorder : FileJobListener {
        var names: Pair<String, String>? = null
        var changed: RemoteFingerprint? = null
        var last = -1L
        override suspend fun namesClaimed(finalName: String, tempName: String) { names = finalName to tempName }
        override suspend fun remoteChanged(now: RemoteFingerprint) { changed = now }
        override suspend fun progress(bytesDone: Long) { last = bytesDone }
    }

    @Before fun setUp() {
        server.start()
        root = tmp.newFolder("dest")
        dest = FileTreeDestination(root) { free }
        val repo = RealDriveRepository(OkHttpClient(), Json { ignoreUnknownKeys = true }, FakeTokenProvider("t"), DriveApiConfig(server.url("/drive/v3/")))
        downloader = FileDownloader(repo, spaceMarginBytes = 1_000)
    }

    @After fun tearDown() = server.shutdown()

    private fun job(name: String = "01 Song.flac", dirs: List<String> = listOf("Album"), expected: RemoteFingerprint = fp, final: String? = null, temp: String? = null, skip: Boolean = false) =
        FileJob(1, "file1", "0-rk", dirs, name, expected, final, temp, skip)

    private fun body(from: Int = 0) = Buffer().write(content, from, content.size - from)
    private fun meta(size: Long = content.size.toLong(), md5: String = this.md5, modified: String = "1970-01-01T00:00:01Z") =
        MockResponse().setBody("""{"id":"file1","name":"x","mimeType":"audio/flac","size":"$size","md5Checksum":"$md5","modifiedTime":"$modified"}""")

    private fun partial(n: Int, dir: String = "Album", temp: String = "01 Song.flac.stashdpart") {
        File(root, dir).mkdirs(); File(File(root, dir), temp).writeBytes(content.copyOf(n))
    }

    @Test fun downloadsIntoTempThenRenamesAndVerifiesMd5() = runTest {
        server.enqueue(MockResponse().setBody(body()))
        val rec = Recorder()
        val out = downloader.download(job(), dest, rec) as FileOutcome.Done
        assertTrue(out.md5Verified)
        assertEquals("01 Song.flac" to "01 Song.flac.stashdpart", rec.names)
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
        assertFalse(File(root, "Album/01 Song.flac.stashdpart").exists())
        assertEquals(content.size.toLong(), rec.last)
    }

    @Test fun interruptedDownloadResumesWithRangeFromTempLength() = runTest {
        // First attempt: connection drops mid-body.
        server.enqueue(MockResponse().setBody(body()).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        val rec = Recorder()
        try { downloader.download(job(), dest, rec); fail("expected network failure") } catch (_: IOException) {}
        val temp = File(root, "Album/01 Song.flac.stashdpart")
        val have = temp.length().toInt()
        assertTrue("some bytes kept ($have)", have in 1 until content.size)
        assertArrayEquals(content.copyOf(have), temp.readBytes())
        server.takeRequest()

        // Resume with the claimed names: metadata re-check, then Range from the partial's length.
        server.enqueue(meta())
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $have-${content.size - 1}/${content.size}").setBody(body(have)))
        val out = downloader.download(job(final = rec.names!!.first, temp = rec.names!!.second), dest, rec) as FileOutcome.Done
        server.takeRequest()
        assertEquals("bytes=$have-", server.takeRequest().getHeader("Range"))
        assertTrue(out.md5Verified)
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun changedBeforeFirstByteRefreshesExpectations() = runTest {
        val changed = content.reversedArray()
        val hash = MessageDigest.getInstance("MD5").digest(changed).toHex()
        server.enqueue(meta(md5 = hash, modified = "2026-12-14T00:00:00Z"))
        server.enqueue(MockResponse().setBody(Buffer().write(changed)))
        val rec = Recorder()
        downloader.download(job().copy(refreshOnStart = true), dest, rec)
        assertEquals(hash, rec.changed?.md5)
        assertArrayEquals(changed, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun discardedChecksumBytesAreNotReportedAsRetained() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(content.reversedArray())))
        val rec = Recorder()
        try { downloader.download(job(), dest, rec); fail("checksum mismatch expected") } catch (_: ChecksumMismatch) { }
        assertEquals(0L, rec.last)
        assertFalse(File(root, "Album/01 Song.flac.stashdpart").exists())
    }

    @Test fun remoteChangedSinceStartRestartsFromZero() = runTest {
        partial(100_000)
        val newContent = content.reversedArray()
        val newMd5 = MessageDigest.getInstance("MD5").digest(newContent).toHex()
        server.enqueue(meta(md5 = newMd5, modified = "2025-01-01T00:00:00Z"))
        server.enqueue(MockResponse().setBody(Buffer().write(newContent)))
        val rec = Recorder()
        downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, rec)
        server.takeRequest()
        assertNull("restart must not send Range", server.takeRequest().getHeader("Range"))
        assertEquals(newMd5, rec.changed?.md5)
        assertArrayEquals(newContent, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun serverIgnoringRangeRestartsCleanly() = runTest {
        partial(100_000)
        server.enqueue(meta())
        server.enqueue(MockResponse().setBody(body())) // 200 with the whole file
        downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, Recorder())
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun wrongContentRangeRestartsFromZeroOnce() = runTest {
        partial(100_000)
        server.enqueue(meta())
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-${content.size - 1}/${content.size}").setBody(body()))
        server.enqueue(MockResponse().setBody(body()))
        downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, Recorder())
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun completeTempWith416JustFinalizes() = runTest {
        partial(content.size)
        server.enqueue(meta())
        server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */${content.size}"))
        val out = downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, Recorder()) as FileOutcome.Done
        assertTrue(out.md5Verified)
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun conflicting416DiscardsThePartialEvenIfItMatchesOldMetadata() = runTest {
        partial(content.size)
        server.enqueue(meta())
        server.enqueue(MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */1500"))
        server.enqueue(MockResponse().setResponseCode(503))
        val rec = Recorder()
        try {
            downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, rec)
            fail("an inconsistent 416 response was treated as completion")
        } catch (_: DriveError.Server) {}
        assertEquals(0L, rec.last)
        assertFalse(File(root, "Album/01 Song.flac.stashdpart").exists())
        assertFalse(File(root, "Album/01 Song.flac").exists())
    }

    @Test fun shortMediaCannotBeFinalizedWhenMetadataHasNoSizeOrChecksum() = runTest {
        server.enqueue(MockResponse().setResponseCode(206)
            .setHeader("Content-Range", "bytes 0-999/${content.size}").setBody(Buffer().write(content, 0, 1_000)))
        val rec = Recorder()
        try {
            downloader.download(job(expected = fp.copy(size = null, md5 = null)), dest, rec)
            fail("a partial media response was treated as the entire file")
        } catch (_: ChecksumMismatch) {}
        assertEquals(0L, rec.last)
        assertFalse(File(root, "Album/01 Song.flac").exists())
    }

    @Test fun unknownProviderLengthUsesTheActualSavedBytes() = runTest {
        val unknown = object : Destination by dest {
            override fun dir(segments: List<String>): DestDir {
                val dir = dest.dir(segments)
                return object : DestDir by dir {
                    override fun size(name: String) = dir.size(name)?.let { 0L }
                }
            }
        }
        server.enqueue(MockResponse().setChunkedBody(body(), 8_192))
        val result = downloader.download(job(expected = fp.copy(size = null, md5 = null)), unknown, Recorder())
        assertEquals(content.size.toLong(), (result as FileOutcome.Done).bytes)
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun providerCorruptionCannotBePublishedWhenTheSourceHasNoChecksum() = runTest {
        val corrupt = object : Destination by dest {
            override fun dir(segments: List<String>) = object : DestDir by dest.dir(segments) {
                override fun openRead(name: String) = content.reversedArray().inputStream()
            }
        }
        server.enqueue(MockResponse().setBody(body()))
        try {
            downloader.download(job(expected = fp.copy(md5 = null)), corrupt, Recorder())
            fail("the provider returned different bytes")
        } catch (_: ChecksumMismatch) {}
        assertFalse(File(root, "Album/01 Song.flac").exists())
    }

    @Test fun driveChecksumVerifiesBytesSavedByProviderEvenWhenLengthIsCorrect() = runTest {
        val corrupt = object : Destination by dest {
            override fun dir(segments: List<String>) = object : DestDir by dest.dir(segments) {
                override fun openRead(name: String) = content.reversedArray().inputStream()
            }
        }
        server.enqueue(MockResponse().setBody(body()))
        val rec = Recorder()
        try {
            downloader.download(job(), corrupt, rec)
            fail("the stream matched Drive, but storage returned different bytes")
        } catch (e: ChecksumMismatch) { assertEquals(md5, e.expected) }
        assertEquals(0L, rec.last)
        assertFalse(File(root, "Album/01 Song.flac").exists())
        assertFalse(File(root, "Album/01 Song.flac.stashdpart").exists())
    }

    @Test fun resumeWithoutChecksumReadsOneSourceStreamAndOnlyAppendsTheTail() = runTest {
        val have = 270_001
        partial(have)
        val source = BytesDrive().apply { file("root", "file1", "song", content, md5 = null) }
        val writes = mutableListOf<Boolean>()
        val tracked = object : Destination by dest {
            override fun dir(segments: List<String>) = object : DestDir by dest.dir(segments) {
                override fun openWrite(name: String, append: Boolean) =
                    dest.dir(segments).openWrite(name, append).also { writes += append }
            }
        }
        val pending = job(expected = fp.copy(md5 = null), final = "01 Song.flac", temp = "01 Song.flac.stashdpart")
            .copy(refreshOnStart = true)
        val result = FileDownloader(source).download(pending, tracked, Recorder()) as FileOutcome.Done
        assertFalse(result.md5Verified)
        assertEquals(listOf(true), writes)
        assertEquals(listOf("file1" to 0L), source.opens)
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun interruptedSourceReplayLeavesTheExistingPrefixIntact() = runTest {
        val have = 190_001
        partial(have)
        val source = BytesDrive().apply {
            file("root", "file1", "song", content, md5 = null)
            cutAfter["file1"] = 123L
        }
        val rec = Recorder()
        val pending = job(expected = fp.copy(md5 = null), final = "01 Song.flac", temp = "01 Song.flac.stashdpart")
        try { FileDownloader(source).download(pending, dest, rec); fail("expected an interrupted read") }
        catch (_: IOException) {}
        assertEquals(listOf("file1" to 0L), source.opens)
        assertEquals(have.toLong(), rec.last)
        assertArrayEquals(content.copyOf(have), File(root, "Album/01 Song.flac.stashdpart").readBytes())
        assertFalse(File(root, "Album/01 Song.flac").exists())
    }

    @Test fun cancellationInterruptsAStalledVerificationAndRetainsThePartial() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val released = CountDownLatch(1)
        val stalled = object : Destination by dest {
            override fun dir(segments: List<String>) = object : DestDir by dest.dir(segments) {
                override fun openRead(name: String) = object : InputStream() {
                    override fun read(): Int {
                        entered.complete(Unit)
                        released.await(10, TimeUnit.SECONDS)
                        throw IOException("closed")
                    }
                    override fun close() = released.countDown()
                }
            }
        }
        server.enqueue(MockResponse().setBody(body()))
        val transfer = launch(Dispatchers.IO) { downloader.download(job(), stalled, Recorder()) }
        try {
            withTimeout(5_000) { entered.await() }
            withTimeout(2_000) { transfer.cancelAndJoin() }
            assertArrayEquals(content, File(root, "Album/01 Song.flac.stashdpart").readBytes())
            assertFalse(File(root, "Album/01 Song.flac").exists())
        } finally {
            released.countDown()
            transfer.cancelAndJoin()
        }
    }

    @Test fun md5MismatchDeletesTempAndNeverCreatesFinal() = runTest {
        val corrupt = content.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
        server.enqueue(MockResponse().setBody(Buffer().write(corrupt)))
        try { downloader.download(job(), dest, Recorder()); fail() } catch (e: ChecksumMismatch) { assertEquals(md5, e.expected) }
        assertFalse(File(root, "Album/01 Song.flac").exists())
        assertFalse(File(root, "Album/01 Song.flac.stashdpart").exists())
    }

    @Test fun truncatedBodyIsASizeMismatch() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(content, 0, 1000)))
        try { downloader.download(job(), dest, Recorder()); fail() } catch (_: ChecksumMismatch) {}
    }

    @Test fun sanitizedDirsAndCollisionsGetUniqueNames() = runTest {
        File(root, "Green Day - 39_Smooth (1990)").mkdirs()
        File(root, "Green Day - 39_Smooth (1990)/01 Song.flac").writeText("someone else's file")
        server.enqueue(MockResponse().setBody(body()))
        val rec = Recorder()
        val out = downloader.download(job(dirs = listOf("Green Day - 39/Smooth (1990)")), dest, rec) as FileOutcome.Done
        assertEquals("01 Song (2).flac", out.finalName)
        assertEquals("someone else's file", File(root, "Green Day - 39_Smooth (1990)/01 Song.flac").readText())
        assertArrayEquals(content, File(root, "Green Day - 39_Smooth (1990)/01 Song (2).flac").readBytes())
    }

    @Test fun skipExistingWhenSameSize() = runTest {
        File(root, "Album").mkdirs(); File(root, "Album/01 Song.flac").writeBytes(content)
        val out = downloader.download(job(skip = true), dest, Recorder())
        assertEquals(FileOutcome.SkippedExisting("01 Song.flac"), out)
        assertEquals(0, server.requestCount)
    }

    @Test fun lowStorageFailsBeforeDownloading() = runTest {
        free = 50_000
        try { downloader.download(job(), dest, Recorder()); fail() } catch (e: StorageError.InsufficientSpace) { assertEquals(content.size.toLong(), e.neededBytes) }
        assertEquals(0, server.requestCount)
    }

    @Test fun diskFullMidWriteIsReportedAsStorageNotNetwork() = runTest {
        val full = object : com.abhranil.stashd.download.storage.Destination by dest {
            override fun dir(segments: List<String>) = object : com.abhranil.stashd.download.storage.DestDir by dest.dir(segments) {
                override fun openWrite(name: String, append: Boolean) = object : java.io.OutputStream() {
                    var n = 0
                    override fun write(b: Int) { if (++n > 10) throw IOException("write failed: ENOSPC (No space left on device)") }
                }
            }
        }
        server.enqueue(MockResponse().setBody(body()))
        try { downloader.download(job(), full, Recorder()); fail() } catch (_: StorageError.InsufficientSpace) {}
    }

    @Test fun disconnectedStorageDuringWritePausesForDestinationRepair() = runTest {
        val disconnected = object : Destination by dest {
            override fun dir(segments: List<String>) = object : DestDir by dest.dir(segments) {
                override fun openWrite(name: String, append: Boolean) = object : java.io.OutputStream() {
                    override fun write(b: Int) { throw IOException("ENODEV") }
                }
            }
        }
        server.enqueue(MockResponse().setBody(body()))
        try { downloader.download(job(), disconnected, Recorder()); fail() } catch (_: StorageError.AccessRevoked) {}
    }

    @Test fun deferredOutOfSpaceAtCloseDoesNotPublishTheFile() = runTest {
        val full = object : Destination by dest {
            override fun dir(segments: List<String>) = object : DestDir by dest.dir(segments) {
                override fun openWrite(name: String, append: Boolean) = object : java.io.OutputStream() {
                    override fun write(b: Int) {}
                    override fun close() { throw IOException("ENOSPC") }
                }
            }
        }
        server.enqueue(MockResponse().setBody(body()))
        try { downloader.download(job(), full, Recorder()); fail() } catch (_: StorageError.InsufficientSpace) {}
        assertFalse(File(root, "Album/01 Song.flac").exists())
    }

    @Test fun revokedDestinationFailsFast() = runTest {
        val revoked = object : com.abhranil.stashd.download.storage.Destination by dest {
            override fun checkAccess() { throw StorageError.AccessRevoked("grant revoked") }
        }
        try { downloader.download(job(), revoked, Recorder()); fail() } catch (_: StorageError.AccessRevoked) {}
        assertEquals(0, server.requestCount)
    }

    @Test fun completedRenameIsAdoptedAfterCrashWithoutAnotherDownload() = runTest {
        File(root, "Album").mkdirs()
        File(root, "Album/01 Song.flac").writeBytes(content)
        val out = downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, Recorder()) as FileOutcome.Done
        assertEquals("01 Song.flac", out.finalName)
        assertEquals(0, server.requestCount)
        assertEquals(listOf("01 Song.flac"), File(root, "Album").list()!!.toList())
    }

    @Test fun cancelInterruptsAnActualStalledHttpBodyAndKeepsThePartial() = runBlocking {
        // The server sends one byte, advertises the whole file, and leaves the connection open.
        server.enqueue(MockResponse().setBody(Buffer().writeByte(content[0].toInt())).setHeader("Content-Length", content.size))
        val firstByte = CompletableDeferred<Unit>()
        val listener = object : FileJobListener {
            override suspend fun namesClaimed(finalName: String, tempName: String) {}
            override suspend fun remoteChanged(now: RemoteFingerprint) {}
            override suspend fun progress(bytesDone: Long) { if (bytesDone > 0) firstByte.complete(Unit) }
        }
        val transfer = launch(Dispatchers.IO) { downloader.download(job(), dest, listener) }
        try {
            withTimeout(5_000) { firstByte.await() }
            transfer.cancel()
            withTimeout(2_000) { transfer.join() }
            assertTrue(File(root, "Album/01 Song.flac.stashdpart").exists())
            assertFalse(File(root, "Album/01 Song.flac").exists())
        } finally { transfer.cancelAndJoin() }
    }

    @Test fun renameJournalAlsoRecoversFilesWithoutRemoteMd5() = runTest {
        File(root, "Album").mkdirs()
        File(root, "Album/01 Song.flac").writeBytes(content)
        val pending = job(expected = fp.copy(md5 = null), final = "01 Song.flac", temp = "01 Song.flac.stashdpart")
            .copy(verifiedBytes = content.size.toLong(), verifiedMd5 = md5)
        val out = downloader.download(pending, dest, Recorder()) as FileOutcome.Done
        assertFalse(out.md5Verified)
        assertEquals(0, server.requestCount)
    }

    @Test fun unrelatedSameSizeFinalFileIsNotAdopted() = runTest {
        File(root, "Album").mkdirs()
        val unrelated = content.reversedArray()
        File(root, "Album/01 Song.flac").writeBytes(unrelated)
        server.enqueue(MockResponse().setBody(body()))
        val out = downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, Recorder()) as FileOutcome.Done
        assertEquals("01 Song (2).flac", out.finalName)
        assertArrayEquals(unrelated, File(root, "Album/01 Song.flac").readBytes())
        assertArrayEquals(content, File(root, "Album/01 Song (2).flac").readBytes())
    }

    @Test fun googleDocDiscoveredAtResumeIsNotDownloadable() = runTest {
        partial(10)
        server.enqueue(MockResponse().setBody("""{"id":"file1","name":"x","mimeType":"application/vnd.google-apps.document"}"""))
        try { downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart"), dest, Recorder()); fail() } catch (_: DriveError.NotDownloadable) {}
    }

    @Test fun resumeRechecksActualBytesEvenWhenAnOldMd5CheckpointExists() = runTest {
        val have = 250_000
        partial(have)
        // Checkpoint taken at 200 000 bytes (the last 50 000 were written after it).
        val state = com.abhranil.stashd.download.core.ResumableMd5().apply { update(content, 0, 200_000) }.saveState()
        server.enqueue(meta())
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $have-${content.size - 1}/${content.size}").setBody(body(have)))
        val out = downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart").copy(md5State = state), dest, Recorder()) as FileOutcome.Done
        assertTrue(out.md5Verified)
        assertEquals(have.toLong(), downloader.lastResumeHashedBytes)
        assertArrayEquals(content, File(root, "Album/01 Song.flac").readBytes())
    }

    @Test fun badOrTooNewCheckpointFallsBackToFullPrefixHash() = runTest {
        val have = 100_000
        partial(have)
        val tooNew = com.abhranil.stashd.download.core.ResumableMd5().apply { update(content, 0, 200_000) }.saveState()
        server.enqueue(meta())
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $have-${content.size - 1}/${content.size}").setBody(body(have)))
        val out = downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart").copy(md5State = tooNew), dest, Recorder()) as FileOutcome.Done
        assertTrue(out.md5Verified)
        assertEquals(have.toLong(), downloader.lastResumeHashedBytes)
    }

    @Test fun changedPrefixCannotHideBehindASavedMd5Checkpoint() = runTest {
        val have = 250_000
        partial(have)
        val checkpoint = com.abhranil.stashd.download.core.ResumableMd5().apply { update(content, 0, 200_000) }.saveState()
        val corrupt = content.copyOf(have).also { it[1] = (it[1] + 1).toByte() }
        File(root, "Album/01 Song.flac.stashdpart").writeBytes(corrupt)
        server.enqueue(meta())
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $have-${content.size - 1}/${content.size}").setBody(body(have)))
        try {
            downloader.download(job(final = "01 Song.flac", temp = "01 Song.flac.stashdpart").copy(md5State = checkpoint), dest, Recorder())
            fail("a corrupt prefix was accepted")
        } catch (_: ChecksumMismatch) {}
        assertFalse(File(root, "Album/01 Song.flac").exists())
    }
}
