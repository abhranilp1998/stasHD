package com.abhranil.stashd.download.core

import com.abhranil.stashd.data.drive.DriveDownload
import com.abhranil.stashd.data.drive.DriveError
import com.abhranil.stashd.data.drive.DriveItem
import com.abhranil.stashd.data.drive.DriveRepository
import com.abhranil.stashd.data.storage.NameSanitizer
import com.abhranil.stashd.download.storage.DestDir
import com.abhranil.stashd.download.storage.Destination
import com.abhranil.stashd.download.storage.StorageError
import com.abhranil.stashd.download.storage.storageAccess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Remote facts we expect the file to have; a resume is only valid while they still hold. */
data class RemoteFingerprint(val size: Long?, val md5: String?, val modifiedTime: Long) {
    fun differsFrom(other: RemoteFingerprint): Boolean =
        (size != null && other.size != null && size != other.size) ||
            (md5 != null && other.md5 != null && !md5.equals(other.md5, ignoreCase = true)) ||
            (modifiedTime > 0 && other.modifiedTime > 0 && modifiedTime != other.modifiedTime)

    companion object {
        fun of(item: DriveItem) = RemoteFingerprint(item.size, item.md5, item.modifiedTime)
    }
}

/** One file to fetch. [finalName]/[tempName] are null until the first start claims them (then stable across resumes). */
data class FileJob(
    val taskId: Long,
    val fileId: String,
    val resourceKey: String?,
    val dirSegments: List<String>,
    val plannedName: String,
    val expected: RemoteFingerprint,
    val finalName: String? = null,
    val tempName: String? = null,
    val skipExisting: Boolean = false,
    /** Legacy saved hash state. Resume verifies the actual bytes on disk instead of trusting it. */
    val md5State: String? = null,
    val verifiedBytes: Long? = null,
    val verifiedMd5: String? = null,
    val refreshOnStart: Boolean = false,
    /** A delayed cleanup may still target these names even if the corresponding files have disappeared. */
    val reservedNames: Set<String> = emptySet(),
)

sealed interface FileOutcome {
    data class Done(val finalName: String, val uri: String, val bytes: Long, val md5Verified: Boolean) : FileOutcome
    data class SkippedExisting(val name: String) : FileOutcome
}

/** Persisted by the runner; the downloader itself is stateless. */
interface FileJobListener {
    /** Names chosen on first start (collision-resolved); must be saved before bytes are written. */
    suspend fun namesClaimed(finalName: String, tempName: String)
    /** The remote file changed since planning; the partial was discarded and these are the new expectations. */
    suspend fun remoteChanged(now: RemoteFingerprint)
    /** Hot path (per 256 KB chunk): bytes in the temp file so far. The runner throttles persistence. */
    suspend fun progress(bytesDone: Long)
    /** Clears legacy hash state when a partial is discarded or restarted. */
    suspend fun checkpoint(md5State: String?) {}
    /** Durable rename intent, saved after verification and before touching the final filename. */
    suspend fun finalizationReady(finalName: String, tempName: String, bytes: Long, md5: String) {}
}

class ChecksumMismatch(val expected: String, val actual: String) : IOException("Checksum mismatch (expected $expected, got $actual)")

/**
 * Downloads ONE Drive file into a [Destination], resumably. Knows nothing about batches or schedulers.
 *  - temp file `<final>.stashdpart`, renamed to the final name only after size + md5 checks pass;
 *  - resumes with Range from the temp file's length, after re-checking the remote fingerprint
 *    (size/md5/modifiedTime) — a changed file restarts from 0;
 *  - a 200 to a Range request, a wrong Content-Range or a 416 short of the end restarts from 0;
 *  - free space is checked before each file (remaining bytes + margin); ENOSPC mid-write is reported as such.
 * Cancellation (pause) leaves the temp file in place for the next resume.
 */
class FileDownloader(
    private val drive: DriveRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val spaceMarginBytes: Long = SPACE_MARGIN,
) {
    suspend fun download(job: FileJob, dest: Destination, listener: FileJobListener): FileOutcome = withContext(io) {
        dest.checkAccess()
        val dir = dest.dir(job.dirSegments)

        var initialFresh: RemoteFingerprint? = null
        var finalName = job.finalName
        var tempName = job.tempName
        if (finalName == null || tempName == null) {
            if (job.refreshOnStart && job.skipExisting) initialFresh = RemoteFingerprint.of(fresh(job))
            val existing = dir.list()
            if (job.skipExisting && (initialFresh ?: job.expected).size != null && existing[job.plannedName] == (initialFresh ?: job.expected).size) {
                return@withContext FileOutcome.SkippedExisting(job.plannedName)
            }
            val taken = existing.keys + job.reservedNames
            val claimed = taken.filter { it.endsWith(TEMP_SUFFIX, ignoreCase = true) }.map { it.dropLast(TEMP_SUFFIX.length) }
            finalName = NameSanitizer.dedupe(job.plannedName, taken + claimed)
            tempName = finalName + TEMP_SUFFIX
            listener.namesClaimed(finalName, tempName)
        }

        var expected = job.expected
        // Rename and Room cannot share a transaction. Adopt only a file whose full digest matches the
        // verification recorded before that rename; a same-size unrelated file is never accepted.
        if (job.finalName != null && job.tempName != null && dir.size(tempName) == null) {
            val completedBytes = job.verifiedBytes ?: expected.size
            val completedMd5 = job.verifiedMd5 ?: expected.md5
            if (completedBytes != null && completedMd5 != null && dir.size(finalName) == completedBytes) {
                val digest = MessageDigest.getInstance("MD5")
                val hashed = digestRange(dir, finalName, 0, completedBytes, digest)
                if (hashed == completedBytes && digest.digest().toHex().equals(completedMd5, ignoreCase = true)) {
                    val uri = dir.uri(finalName)
                    if (uri != null) return@withContext FileOutcome.Done(finalName, uri, completedBytes, expected.md5 != null)
                }
            }
        }
        var offset = dir.size(tempName) ?: 0L
        if (offset > 0 || job.refreshOnStart) {
            val now = initialFresh ?: RemoteFingerprint.of(fresh(job))
            if (now.differsFrom(expected)) {
                dir.delete(tempName); offset = 0
            }
            if (now != expected) {
                expected = now
                listener.remoteChanged(now)
            }
        }
        if (expected.size != null && offset > expected.size!!) { dir.delete(tempName); offset = 0 }
        listener.progress(offset)

        dest.availableBytes()?.let { free ->
            val need = (expected.size ?: offset) - offset
            if (free < need + spaceMarginBytes) throw StorageError.InsufficientSpace(need, free)
        }

        val md5 = try { if (offset > 0) resumeDigest(dir, tempName, offset) else MessageDigest.getInstance("MD5") }
        catch (e: ChecksumMismatch) { listener.progress(0); throw e }
        if (offset == 0L && job.md5State != null) listener.checkpoint(null)

        suspend fun discardRange() {
            dir.delete(tempName)
            offset = 0
            md5.reset()
            listener.progress(0)
            listener.checkpoint(null)
        }

        var restarts = 0
        var mediaSize: Long? = null
        while (true) {
            coroutineContext.ensureActive()
            val download: DriveDownload? = try {
                drive.openDownload(job.fileId, job.resourceKey, offset)
            } catch (e: DriveError.RangeNotSatisfiable) {
                if (expected.size == offset && (e.totalSize == null || e.totalSize == offset)) null
                else { if (restarts++ > 0) throw e; discardRange(); continue }
            } catch (e: DriveError.RangeMismatch) {
                if (restarts++ > 0) throw e
                discardRange()
                continue
            }
            if (download != null) download.use { d ->
                if (d.offset == 0L && offset > 0) discardRange() // server ignored Range: start over
                mediaSize = d.totalSize
                offset = stream(d, dir, tempName, offset, md5, listener)
            }
            break
        }

        val reportedSize = dir.size(tempName)
        val actual = md5.digest().toHex()
        // Picker sources may have no checksum and DocumentFile.length() reports 0 for an
        // unknown length. Check the actual saved stream before exposing the final filename.
        val writtenSize = if (expected.md5 == null || (reportedSize == 0L && offset > 0)) {
            val saved = MessageDigest.getInstance("MD5")
            val length = digestRange(dir, tempName, 0, Long.MAX_VALUE, saved)
            val savedHash = saved.digest().toHex()
            if (savedHash != actual) {
                dir.delete(tempName)
                listener.progress(0)
                throw ChecksumMismatch(actual, savedHash)
            }
            length
        } else reportedSize
        if ((expected.size != null && offset != expected.size) || (mediaSize != null && offset != mediaSize) || writtenSize != offset) {
            dir.delete(tempName)
            listener.progress(0)
            throw ChecksumMismatch("${expected.size ?: mediaSize ?: offset} bytes", "${writtenSize ?: 0} bytes on disk")
        }
        val verified = expected.md5 != null
        if (verified && !actual.equals(expected.md5, ignoreCase = true)) {
            dir.delete(tempName)
            listener.progress(0)
            throw ChecksumMismatch(expected.md5!!, actual)
        }

        if (dir.size(finalName) != null) { // something appeared under our name meanwhile
            finalName = NameSanitizer.dedupe(finalName, dir.list().keys + job.reservedNames)
        }
        listener.finalizationReady(finalName, tempName, offset, actual)
        coroutineContext.ensureActive()
        val uri = dir.rename(tempName, finalName)
        FileOutcome.Done(finalName, uri, offset, verified)
    }

    private suspend fun fresh(job: FileJob): DriveItem {
        val meta = drive.fileMetadata(job.fileId, job.resourceKey)
        if (meta.isGoogleDoc) throw DriveError.NotDownloadable(job.fileId)
        if (!meta.canDownload) throw DriveError.CannotDownload("canDownload=false")
        return meta
    }

    private suspend fun stream(d: DriveDownload, dir: DestDir, temp: String, start: Long, md5: MessageDigest, listener: FileJobListener): Long = coroutineScope {
        // await is cancellable even while the IO child is blocked in read. Cancel the underlying call
        // before this scope waits for the child, so Pause/Cancel can finish and safely touch its files.
        val transfer = async(io) {
            try { copyStream(d, dir, temp, start, md5, listener) }
            catch (e: Exception) { coroutineContext.ensureActive(); throw e }
        }
        try { transfer.await() } catch (e: CancellationException) { d.cancel(); throw e }
    }

    private suspend fun copyStream(d: DriveDownload, dir: DestDir, temp: String, start: Long, md5: MessageDigest, listener: FileJobListener): Long {
        var offset = start
        val buf = ByteArray(BUFFER)
        val out = storageAccess { dir.openWrite(temp, append = start > 0) }
        // Some providers only report a failed write on close. Keep source reads outside storageAccess.
        AutoCloseable { storageAccess { out.close() } }.use {
            while (true) {
                coroutineContext.ensureActive()
                val n = d.source.read(buf) // network IOExceptions propagate as retryable
                if (n == -1) break
                storageAccess { out.write(buf, 0, n) }
                md5.update(buf, 0, n)
                offset += n
                listener.progress(offset)
            }
            storageAccess { out.flush() }
        }
        return offset
    }

    /**
     * Hash the bytes actually on disk. A saved hash midstate cannot detect a changed/corrupt prefix;
     * trusting it could report a valid Drive checksum for a corrupt file in a shared SAF directory.
     */
    internal suspend fun resumeDigest(dir: DestDir, temp: String, length: Long): MessageDigest {
        val md5 = MessageDigest.getInstance("MD5")
        lastResumeHashedBytes = digestRange(dir, temp, 0, length, md5)
        if (lastResumeHashedBytes != length) {
            dir.delete(temp)
            throw ChecksumMismatch("$length partial bytes", "$lastResumeHashedBytes partial bytes")
        }
        return md5
    }

    /** For tests: bytes re-read from disk by the last [resumeDigest]. */
    @Volatile var lastResumeHashedBytes: Long = 0
        private set

    private suspend fun digestRange(dir: DestDir, temp: String, from: Long, length: Long, md5: MessageDigest): Long = storageAccess {
        if (length <= 0) return@storageAccess 0L
        dir.openRead(temp).use { input ->
            var skip = from
            while (skip > 0) {
                coroutineContext.ensureActive()
                val s = input.skip(skip)
                if (s <= 0) { if (input.read() == -1) return@use 0L else skip-- } else skip -= s
            }
            val buf = ByteArray(BUFFER)
            var left = length
            while (left > 0) {
                coroutineContext.ensureActive()
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n == -1) break
                md5.update(buf, 0, n); left -= n
            }
            length - left
        }
    }

    companion object {
        const val TEMP_SUFFIX = ".stashdpart"
        const val BUFFER = 256 * 1024
        /** Keep this much free beyond the file so the phone doesn't hit zero. */
        const val SPACE_MARGIN = 200L * 1024 * 1024
        fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}
