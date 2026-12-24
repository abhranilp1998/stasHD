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
    /** A user-requested sync must compare content, including numbered copies saved earlier. */
    val syncToDevice: Boolean = false,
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
 *  - resumes writes from the saved length after checking the remote fingerprint. With a source
 *    checksum only the tail is requested. Otherwise read the source once, including the prefix;
 *  - verifies the saved file after closing the writer, including any previously retained bytes;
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
            if (job.syncToDevice || (job.refreshOnStart && job.skipExisting)) initialFresh = RemoteFingerprint.of(fresh(job))
            val existing = dir.list()
            if (job.syncToDevice) {
                matchingCopy(job, dir, existing, checkNotNull(initialFresh))?.let {
                    return@withContext FileOutcome.SkippedExisting(it)
                }
            } else if (job.skipExisting && (initialFresh ?: job.expected).size != null && existing[job.plannedName] == (initialFresh ?: job.expected).size) {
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
                val hashed = digestFile(dir, finalName, digest)
                if (hashed == completedBytes && digest.digest().toHex().equals(completedMd5, ignoreCase = true)) {
                    val uri = dir.uri(finalName)
                    if (uri != null) return@withContext FileOutcome.Done(finalName, uri, completedBytes, expected.md5 != null)
                }
            }
        }
        var offset = dir.size(tempName) ?: 0L
        if (offset > 0 || job.refreshOnStart || job.syncToDevice) {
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

        // A partial in a shared directory can change without changing length. Without a source
        // checksum the reference must come from the entire source, never the existing partial.
        val sourceDigest = if (expected.md5 == null) MessageDigest.getInstance("MD5") else null
        if (offset == 0L && job.md5State != null) listener.checkpoint(null)

        suspend fun discardRange() {
            dir.delete(tempName)
            offset = 0
            listener.progress(0)
            listener.checkpoint(null)
        }

        var restarts = 0
        var mediaSize: Long? = null
        var retained = offset
        while (true) {
            coroutineContext.ensureActive()
            val requestOffset = if (sourceDigest == null) offset else 0L
            val download: DriveDownload? = try {
                drive.openDownload(job.fileId, job.resourceKey, requestOffset)
            } catch (e: DriveError.RangeNotSatisfiable) {
                if (requestOffset > 0 && expected.size == offset && (e.totalSize == null || e.totalSize == offset)) null
                else { if (restarts++ > 0) throw e; discardRange(); continue }
            } catch (e: DriveError.RangeMismatch) {
                if (restarts++ > 0) throw e
                discardRange()
                continue
            }
            if (download != null) download.use { d ->
                if (d.offset == 0L && requestOffset > 0) discardRange() // server ignored Range: start over
                else if (d.offset != requestOffset) throw DriveError.RangeMismatch(requestOffset, d.offset.toString())
                mediaSize = d.totalSize
                retained = offset
                offset = cancellableRead(d::cancel) { copyStream(d, dir, tempName, retained, sourceDigest, listener) }
            }
            break
        }

        if (sourceDigest != null && (job.refreshOnStart || job.syncToDevice)) {
            val after = RemoteFingerprint.of(fresh(job))
            if (after.differsFrom(expected) || (after.size != null && after.size != offset)) {
                discardRange()
                listener.remoteChanged(after)
                throw ChecksumMismatch("stable source", "source changed during transfer")
            }
        }
        // A successful write and matching length do not guarantee that the provider kept the
        // correct bytes. Read back once, through EOF, even when Drive supplies a checksum.
        val saved = MessageDigest.getInstance("MD5")
        val writtenSize = digestFile(dir, tempName, saved)
        lastResumeHashedBytes = minOf(retained, writtenSize)
        val actual = saved.digest().toHex()
        val reference = expected.md5 ?: checkNotNull(sourceDigest).digest().toHex()
        if ((expected.size != null && offset != expected.size) || (mediaSize != null && offset != mediaSize) || writtenSize != offset) {
            val size = expected.size ?: mediaSize ?: offset
            discardRange()
            throw ChecksumMismatch("$size bytes", "$writtenSize bytes on disk")
        }
        val verified = expected.md5 != null
        if (!actual.equals(reference, ignoreCase = true)) {
            discardRange()
            throw ChecksumMismatch(reference, actual)
        }

        if (dir.size(finalName) != null) { // something appeared under our name meanwhile
            finalName = NameSanitizer.dedupe(finalName, dir.list().keys + job.reservedNames)
        }
        listener.finalizationReady(finalName, tempName, offset, actual)
        coroutineContext.ensureActive()
        val uri = dir.rename(tempName, finalName)
        FileOutcome.Done(finalName, uri, offset, verified)
    }

    /** Compare candidate files in place before claiming any temporary name or requiring free space. */
    private suspend fun matchingCopy(
        job: FileJob, dir: DestDir, existing: Map<String, Long>, expected: RemoteFingerprint,
    ): String? {
        val copies = NameSanitizer.copyNames(job.plannedName)
        val candidates = existing.filter { (name, size) ->
            name !in job.reservedNames && copies.matches(name) &&
                (expected.size == null || size < 0 || size == expected.size) && dir.isFile(name)
        }
        if (candidates.isEmpty()) return null
        val reference = if (expected.md5 != null) ContentDigest("MD5", expected.md5, expected.size)
            else sourceDigest(job, expected)
        for ((name, size) in candidates.entries.sortedBy { it.key != job.plannedName }) {
            coroutineContext.ensureActive()
            if (size >= 0 && reference.bytes != null && size != reference.bytes) continue
            val digest = MessageDigest.getInstance(reference.algorithm)
            val length = digestFile(dir, name, digest)
            if (reference.bytes != null && length != reference.bytes) continue
            if (!digest.digest().toHex().equals(reference.hash, ignoreCase = true)) continue
            // A large local comparison can take minutes. Detect changes before recording a skip.
            val after = RemoteFingerprint.of(fresh(job))
            if (after.differsFrom(expected) || (after.size != null && after.size != length) ||
                (expected.md5 != null && after.md5 == null)) {
                throw ChecksumMismatch("stable source", "source changed during comparison")
            }
            return name
        }
        return null
    }

    private data class ContentDigest(val algorithm: String, val hash: String, val bytes: Long?)

    /** Providers rarely supply a checksum. Stream once for all candidate names, with bounded memory. */
    private suspend fun sourceDigest(job: FileJob, expected: RemoteFingerprint): ContentDigest =
        drive.openDownload(job.fileId, job.resourceKey, 0L).use { download ->
            if (download.offset != 0L) throw DriveError.RangeMismatch(0L, download.offset.toString())
            cancellableRead(download::cancel) {
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(BUFFER)
                var bytes = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = download.source.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    bytes += n
                }
                if ((expected.size != null && expected.size != bytes) ||
                    (download.totalSize != null && download.totalSize != bytes)) {
                    throw ChecksumMismatch("complete source", "$bytes bytes received")
                }
                ContentDigest("SHA-256", digest.digest().toHex(), bytes)
            }
        }

    private suspend fun fresh(job: FileJob): DriveItem {
        val meta = drive.fileMetadata(job.fileId, job.resourceKey)
        if (meta.isGoogleDoc) throw DriveError.NotDownloadable(job.fileId)
        if (!meta.canDownload) throw DriveError.CannotDownload("canDownload=false")
        return meta
    }

    private suspend fun <T> cancellableRead(cancel: () -> Unit, read: suspend () -> T): T = coroutineScope {
        // await is cancellable even while the IO child is blocked in read. Close the stream
        // before this scope waits for the child, so Pause/Cancel can finish and safely touch its files.
        val transfer = async(io) {
            try { read() }
            catch (e: Exception) { coroutineContext.ensureActive(); throw e }
        }
        try { transfer.await() } catch (e: CancellationException) { runCatching { cancel() }; throw e }
    }

    private suspend fun copyStream(d: DriveDownload, dir: DestDir, temp: String, start: Long, sourceDigest: MessageDigest?, listener: FileJobListener): Long {
        var offset = d.offset
        val buf = ByteArray(BUFFER)
        // Hash the retained prefix from this same open source stream. Keep the destination
        // untouched while reading it, including on a network failure or cancellation.
        while (offset < start) {
            coroutineContext.ensureActive()
            val n = d.source.read(buf, 0, minOf(start - offset, buf.size.toLong()).toInt())
            if (n == -1) return offset
            checkNotNull(sourceDigest).update(buf, 0, n)
            offset += n
        }
        coroutineContext.ensureActive()
        val out = storageAccess { dir.openWrite(temp, append = start > 0) }
        // Some providers only report a failed write on close. Keep source reads outside storageAccess.
        AutoCloseable { storageAccess { out.close() } }.use {
            while (true) {
                coroutineContext.ensureActive()
                val n = d.source.read(buf) // network IOExceptions propagate as retryable
                if (n == -1) break
                storageAccess { out.write(buf, 0, n) }
                sourceDigest?.update(buf, 0, n)
                offset += n
                listener.progress(offset)
            }
            storageAccess { out.flush() }
        }
        return offset
    }

    /** For tests: bytes of the retained prefix covered by the last saved-file digest. */
    @Volatile var lastResumeHashedBytes: Long = 0
        private set

    private suspend fun digestFile(dir: DestDir, name: String, digest: MessageDigest): Long = storageAccess {
        dir.openRead(name).use { input ->
            cancellableRead(input::close) {
                val buf = ByteArray(BUFFER)
                var length = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n == -1) break
                    digest.update(buf, 0, n)
                    length += n
                }
                length
            }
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
