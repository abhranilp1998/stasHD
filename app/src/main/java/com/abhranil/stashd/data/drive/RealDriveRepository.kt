package com.abhranil.stashd.data.drive

import com.abhranil.stashd.data.auth.TokenProvider
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resumeWithException

/** Base URL is injectable so tests can point at MockWebServer. */
class DriveApiConfig(val baseUrl: HttpUrl = DEFAULT_BASE_URL.toHttpUrl()) {
    companion object { const val DEFAULT_BASE_URL = "https://www.googleapis.com/drive/v3/" }
}

/**
 * Drive REST v3 over OkHttp.
 * - Token from [TokenProvider] on every call, never stored here; on 401 the token is cleared and the call retried once.
 * - Resource keys go in [ResourceKeys.HEADER] for the folder being listed / item being fetched.
 * - Shared drives: supportsAllDrives + includeItemsFromAllDrives on every call.
 */
@Singleton
class RealDriveRepository @Inject constructor(
    private val client: OkHttpClient,
    private val json: Json,
    private val tokens: TokenProvider,
    private val config: DriveApiConfig,
) : DriveRepository {

    override suspend fun resolve(link: DriveLink): DriveItem {
        requireValidId(link.id)
        val url = config.baseUrl.newBuilder().addPathSegment("files").addPathSegment(link.id)
            .addQueryParameter("fields", FILE_FIELDS)
            .addQueryParameter("supportsAllDrives", "true")
            .build()
        val item = get(url, ResourceKeys.header(link.id to link.resourceKey), link.id) {
            json.decodeFromString<FileJson>(it).toItem()
        }
        // The link's own key wins if the API omitted it (it only returns keys the caller may see).
        val withKey = if (item.resourceKey == null && item.id == link.id) item.copy(resourceKey = link.resourceKey) else item
        // A pasted link to a shortcut: browse the target.
        val target = withKey.shortcut ?: return withKey
        return resolve(DriveLink(target.id, target.resourceKey, target.mimeType == DriveItem.MIME_FOLDER))
    }

    override suspend fun listPage(folderId: String, resourceKey: String?, pageToken: String?): DrivePage {
        requireValidId(folderId)
        val url = config.baseUrl.newBuilder().addPathSegment("files")
            .addQueryParameter("q", "'$folderId' in parents and trashed = false")
            .addQueryParameter("fields", "nextPageToken,incompleteSearch,files($FILE_FIELDS)")
            .addQueryParameter("pageSize", "1000")
            .addQueryParameter("orderBy", "folder,name_natural")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("includeItemsFromAllDrives", "true")
            .apply { if (pageToken != null) addQueryParameter("pageToken", pageToken) }
            .build()
        return get(url, ResourceKeys.header(folderId to resourceKey), folderId) { body ->
            val page = json.decodeFromString<FileListJson>(body)
            DrivePage(page.files.map { it.toItem() }, page.nextPageToken?.takeIf { it.isNotBlank() }, page.incompleteSearch)
        }
    }

    override suspend fun fileMetadata(fileId: String, resourceKey: String?): DriveItem {
        requireValidId(fileId)
        val url = config.baseUrl.newBuilder().addPathSegment("files").addPathSegment(fileId)
            .addQueryParameter("fields", FILE_FIELDS)
            .addQueryParameter("supportsAllDrives", "true")
            .build()
        return get(url, ResourceKeys.header(fileId to resourceKey), fileId) { json.decodeFromString<FileJson>(it).toItem() }
    }

    override suspend fun openDownload(fileId: String, resourceKey: String?, fromByte: Long): DriveDownload {
        requireValidId(fileId)
        val url = config.baseUrl.newBuilder().addPathSegment("files").addPathSegment(fileId)
            .addQueryParameter("alt", "media")
            .addQueryParameter("supportsAllDrives", "true")
            .build()
        return execute(url, ResourceKeys.header(fileId to resourceKey), extra = {
            // identity: no transparent gzip, so byte offsets and Content-Length mean what they say.
            header("Accept-Encoding", "identity")
            if (fromByte > 0) header("Range", "bytes=$fromByte-")
        }) { response, call ->
            when (response.code) {
                206 -> {
                    val cr = response.header("Content-Range")
                    val range = cr?.let(CONTENT_RANGE::matchEntire)?.groupValues
                        ?: throw DriveError.RangeMismatch(fromByte, cr)
                    val start = range[1].toLongOrNull()
                    val end = range[2].toLongOrNull()
                    val total = range[3].toLongOrNull()
                    val length = response.body?.contentLength()?.takeIf { it >= 0 }
                    if (start != fromByte || end == null || end < fromByte ||
                        (range[3] != "*" && (total == null || end >= total)) ||
                        (length != null && length - 1 != end - fromByte)
                    ) throw DriveError.RangeMismatch(fromByte, cr)
                    Download(response, fromByte, total, call)
                }
                200 -> Download(response, 0L, response.body?.contentLength()?.takeIf { it >= 0 }, call)
                416 -> throw DriveError.RangeNotSatisfiable(response.header("Content-Range")?.substringAfter('/')?.toLongOrNull())
                else -> throw errorFor(response, fileId)
            }
        }
    }

    private class Download(private val response: Response, override val offset: Long, override val totalSize: Long?, private val call: Call) : DriveDownload {
        override val source = response.body!!.source()
        override fun close() = response.close()
        // Call.cancel closes the socket. The downloader closes the buffered body after its reader exits;
        // closing it concurrently with read would violate Okio's timeout/buffer invariants.
        override fun cancel() { call.cancel() }
    }

    private suspend fun <T> get(url: HttpUrl, resourceKeyHeader: String?, id: String, parse: (String) -> T): T =
        execute(url, resourceKeyHeader) { response, _ ->
            response.use {
                if (!response.isSuccessful) throw errorFor(response, id)
                parse(response.body?.string().orEmpty())
            }
        }

    /** Always clear a rejected token, including the second 401, so Resume must reauthorize. */
    private suspend fun <T> execute(
        url: HttpUrl,
        resourceKeyHeader: String?,
        extra: Request.Builder.() -> Unit = {},
        read: (Response, Call) -> T,
    ): T {
        for (attempt in 0..1) {
            val token = tokens.token()
            val request = Request.Builder().url(url)
                .header("Authorization", "Bearer $token")
                .apply { if (resourceKeyHeader != null) header(ResourceKeys.HEADER, resourceKeyHeader) }
                .apply(extra)
                .build()
            try {
                return client.newCall(request).awaitResponse(read)
            } catch (e: DriveError.Unauthorized) {
                tokens.invalidate(token)
                if (attempt == 1) throw e
            }
        }
        throw DriveError.Unauthorized()
    }

    private fun errorFor(response: Response, id: String): DriveError {
        val body = runCatching { json.decodeFromString<ErrorEnvelopeJson>(response.body?.string().orEmpty()).error }.getOrNull()
        val reason = body?.errors?.firstOrNull()?.reason.orEmpty()
        val retryAfter = response.header("Retry-After")?.toLongOrNull()?.times(1000)
        return when {
            response.code == 404 -> DriveError.NotFound(id)
            response.code == 403 && reason == "downloadQuotaExceeded" -> DriveError.RateLimited(300_000)
            response.code == 429 -> DriveError.RateLimited(retryAfter)
            response.code == 403 && reason in RATE_REASONS -> DriveError.RateLimited(retryAfter)
            response.code == 403 && reason == "fileNotDownloadable" -> DriveError.NotDownloadable(id)
            response.code == 403 && reason in CANNOT_DOWNLOAD_REASONS -> DriveError.CannotDownload(reason)
            response.code == 403 -> DriveError.Forbidden(reason, body?.message.orEmpty())
            response.code == 400 -> DriveError.BadRequest(body?.message.orEmpty())
            else -> DriveError.Server(response.code)
        }
    }

    private fun requireValidId(id: String) {
        // Ids are interpolated into the q expression; refuse anything that isn't a Drive id.
        if (!ID.matches(id)) throw DriveError.BadRequest("Not a Drive id")
    }

    companion object {
        private val ID = Regex("^[A-Za-z0-9_-]{1,200}$")
        private val RATE_REASONS = setOf("rateLimitExceeded", "userRateLimitExceeded")
        private val CANNOT_DOWNLOAD_REASONS = setOf("cannotDownloadFile", "cannotDownloadAbusiveFile")
        private val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")
    }
}

/**
 * Read and decode JSON on OkHttp's dispatcher. Home and Browser call from the main thread, and
 * receiving headers does not mean the body has arrived. Keep cancellation wired through the read.
 * A successful media request transfers ownership of the open response to the downloader.
 */
private suspend fun <T> Call.awaitResponse(read: (Response, Call) -> T): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            val result = try {
                if (response.code == 401) throw DriveError.Unauthorized()
                read(response, call)
            } catch (e: Exception) {
                response.close()
                cont.resumeWithException(e)
                return
            }
            // Cancellation can win after the callback but before the downloader receives its stream.
            cont.resume(result) { _, _, _ -> response.close() }
        }
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
    })
}
