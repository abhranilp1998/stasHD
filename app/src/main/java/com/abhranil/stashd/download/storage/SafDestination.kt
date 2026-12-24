package com.abhranil.stashd.download.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import androidx.documentfile.provider.DocumentFile
import com.abhranil.stashd.data.storage.NameSanitizer
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Storage Access Framework destination (the folder picked with OpenDocumentTree, persisted permission).
 * Directory listings are cached per directory so collision checks don't re-query the provider per file.
 */
class SafDestination(private val context: Context, private val treeUri: Uri) : Destination {
    private val resolver get() = context.contentResolver
    private val dirs = HashMap<List<String>, Dir>()
    private val mappings = context.getSharedPreferences("destination_paths", Context.MODE_PRIVATE)

    override fun checkAccess() {
        val granted = resolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission && it.isWritePermission }
        val root = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
        if (!granted || root == null || !root.exists() || !root.canWrite()) {
            throw StorageError.AccessRevoked(if (!granted) "permission revoked" else "folder missing")
        }
    }

    override fun availableBytes(): Long? = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        resolver.openFileDescriptor(doc, "r")?.use { pfd ->
            val st = Os.fstatvfs(pfd.fileDescriptor)
            st.f_bavail * st.f_frsize
        }
    }.getOrNull()

    @Suppress("UseKtx") // Checked commit result is required; KTX edit returns Unit.
    override fun dir(segments: List<String>): DestDir = guard {
        dirs.getOrPut(segments) {
            var cur = DocumentFile.fromTreeUri(context, treeUri) ?: throw StorageError.AccessRevoked("folder missing")
            for ((index, raw) in segments.withIndex()) {
                val key = treeUri.toString() + "|" + org.json.JSONArray(segments.take(index + 1)).toString()
                val stored = mappings.getString(key, null)
                val name = stored ?: NameSanitizer.sanitize(raw)
                val existing = cur.findFile(name)
                if (stored != null && existing != null && !existing.isDirectory)
                    throw StorageError.AccessRevoked("A file replaced the folder $name. Choose another destination.")
                val chosen = existing?.takeIf { it.isDirectory } ?: run {
                    val used = cur.listFiles().mapNotNull { it.name }.toSet()
                    val unique = NameSanitizer.dedupe(name, used)
                    cur.createDirectory(unique) ?: throw StorageError.AccessRevoked("can't create folder $unique")
                }
                val actual = chosen.name ?: throw StorageError.AccessRevoked("provider did not name the folder")
                if (!mappings.edit().putString(key, actual).commit()) throw IOException("Could not remember destination path")
                cur = chosen
            }
            Dir(cur)
        }
    }

    private inner class Dir(private val doc: DocumentFile) : DestDir {
        private var cache: MutableMap<String, DocumentFile>? = null
        private fun entries(): MutableMap<String, DocumentFile> =
            cache ?: doc.listFiles().filter { it.name != null }.associateByTo(HashMap()) { it.name!! }.also { cache = it }

        override fun list(): Map<String, Long> = guard {
            entries().mapValues { (_, file) ->
                // Only a known file size can satisfy Skip existing. A folder or missing size must
                // still reserve the name, including when copying an empty source file.
                val size = DocumentsContract.Document.COLUMN_SIZE
                val type = DocumentsContract.Document.COLUMN_MIME_TYPE
                resolver.query(file.uri, arrayOf(size, type), null, null, null)?.use { row ->
                    val index = row.getColumnIndex(size)
                    val mime = row.getColumnIndex(type)
                    if (!row.moveToFirst() || index < 0 || row.isNull(index) || mime < 0 ||
                        row.getString(mime) == DocumentsContract.Document.MIME_TYPE_DIR) -1L
                    else row.getLong(index)
                } ?: -1L
            }
        }
        override fun size(name: String): Long? = guard { entries()[name]?.length() }
        override fun isFile(name: String): Boolean = guard { entries()[name]?.isFile == true }
        override fun uri(name: String): String? = guard { entries()[name]?.uri?.toString() }

        override fun openWrite(name: String, append: Boolean): OutputStream = guard {
            val existing = entries()[name]
            val f = existing ?: (doc.createFile("application/octet-stream", name)
                ?: throw StorageError.AccessRevoked("can't create $name")).also { created ->
                // Some providers adjust the display name; track what we actually got.
                entries()[created.name ?: name] = created
                if (created.name != name) throw IOException("provider renamed $name to ${created.name}")
            }
            // A newly created document is empty and some streaming providers only support "w".
            val mode = when {
                append -> "wa"
                existing != null -> "wt"
                else -> "w"
            }
            resolver.openOutputStream(f.uri, mode) ?: throw StorageError.AccessRevoked("can't open $name")
        }

        override fun openRead(name: String): InputStream = guard {
            val f = entries()[name] ?: throw FileNotFoundException(name)
            resolver.openInputStream(f.uri) ?: throw FileNotFoundException(name)
        }

        override fun delete(name: String) {
            guard {
                val file = entries()[name] ?: return@guard
                // A shared destination can change between leaving the app and retrying cleanup.
                if (!file.isFile) throw StorageError.AccessRevoked("unfinished file replaced by a folder")
                if (!file.delete()) throw IOException("Could not remove unfinished file $name")
                entries().remove(name)
            }
        }

        override fun rename(from: String, to: String): String = guard {
            val f = entries()[from] ?: throw FileNotFoundException(from)
            check(to !in entries()) { "$to exists" }
            val newUri = DocumentsContract.renameDocument(resolver, f.uri, to) ?: throw IOException("rename failed")
            val renamed = DocumentFile.fromSingleUri(context, newUri)
            if (renamed?.name != to) throw IOException("provider renamed to ${renamed?.name}")
            entries().remove(from)
            cache = null // re-list lazily; the renamed doc's tree-uri form differs per provider
            newUri.toString()
        }
    }

    /** Provider failures need destination recovery, even if they surface as generic I/O exceptions. */
    private inline fun <T> guard(block: () -> T): T = try {
        storageAccess(block)
    } catch (e: IllegalArgumentException) {
        throw StorageError.AccessRevoked("folder no longer exists", e)
    } catch (e: UnsupportedOperationException) {
        throw StorageError.AccessRevoked("the provider does not support this operation. Choose another folder.", e)
    }
}
