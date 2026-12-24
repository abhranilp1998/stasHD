package com.abhranil.stashd.data.drive

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.IntentCompat
import com.abhranil.stashd.BuildConfig
import java.net.URI

/** Receive data, never commands. The only allowed effects are showing a review or a message. */
sealed interface IncomingShare {
    class Files(val uris: List<Uri>) : IncomingShare
    class Link(val url: String) : IncomingShare
    class Invalid(val message: String) : IncomingShare

    companion object {
        const val MAX_FILES = 100
        private const val INVALID = "Share files or a Google Drive link, or choose Files below."
        private const val ACCESS = "This app didn’t share readable files. Choose Files instead."

        fun read(intent: Intent): IncomingShare? {
            val multiple = intent.action == Intent.ACTION_SEND_MULTIPLE
            if (!multiple && intent.action != Intent.ACTION_SEND) return null
            return try {
                val clip = intent.clipData
                if ((clip?.itemCount ?: 0) > MAX_FILES) return tooMany()
                val clipped = if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                val streams = when {
                    !intent.hasExtra(Intent.EXTRA_STREAM) -> clipped
                    multiple -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        ?: return Invalid(ACCESS)
                    else -> listOf(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                        ?: return Invalid(ACCESS))
                }
                if (streams.size > MAX_FILES) return tooMany()
                if (streams.isEmpty()) {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: clip?.getItemAt(0)?.text
                    if (multiple || text == null || text.length > 4096) return Invalid(INVALID)
                    return driveHandoffUrl(text.toString())?.let(::Link) ?: Invalid(INVALID)
                }
                if (!multiple && streams.size != 1) return Invalid(ACCESS)
                if (clipped.isNotEmpty() && clipped.toSet() != streams.toSet()) return Invalid(ACCESS)
                if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return Invalid(ACCESS)
                if (streams.any { uri ->
                        val host = uri.authority.orEmpty()
                        uri.scheme != "content" || host.isBlank() || '@' in host ||
                            host.startsWith(BuildConfig.APPLICATION_ID) || DocumentsContract.isTreeUri(uri) ||
                            uri.toString().length > 8192
                    }) return Invalid(ACCESS)
                Files(streams.distinct())
            } catch (_: RuntimeException) {
                // A malformed parcel or a non-URI item must never trigger partial intake.
                Invalid(INVALID)
            }
        }

        private fun tooMany() = Invalid("Share up to $MAX_FILES files at once, or choose Files instead.")
    }
}

/** Construct a fresh HTTPS URL. Do not forward arbitrary pasted paths, parameters or intent flags. */
fun driveHandoffUrl(input: String): String? {
    if (input.length > 4096) return null
    val text = input.trim()
    val uri = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.userInfo != null || uri.port != -1 || uri.host != "drive.google.com") return null
    val link = LinkParser.parse(uri.toString()) ?: return null
    val path = when {
        uri.rawPath.matches(Regex("/drive/(?:u/[0-9]+/)?folders/[A-Za-z0-9_-]+/?")) -> "/drive/folders/${link.id}"
        uri.rawPath.matches(Regex("/file/d/[A-Za-z0-9_-]+(?:/view|/preview)?/?")) -> "/file/d/${link.id}/view"
        uri.rawPath == "/open" -> "/open?id=${link.id}"
        else -> return null
    }
    val key = link.resourceKey
    if (key != null && !key.matches(Regex("[A-Za-z0-9_-]{1,512}"))) return null
    val extra = if (key == null) "" else (if ('?' in path) "&" else "?") + "resourcekey=$key"
    return "https://drive.google.com$path$extra"
}
