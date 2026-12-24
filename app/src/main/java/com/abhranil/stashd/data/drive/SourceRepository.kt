package com.abhranil.stashd.data.drive

/** These markers cannot be Drive IDs. Shares use temporary access, picker selections persist. */
const val PICKER_ROOT_ID = "picker:documents"
const val SHARE_ROOT_ID = "picker:share"
internal const val SHARE_ID_PREFIX = "share:"

// The batch root is a local routing marker. Actual API IDs and grants come from the saved
// picks. A prefix impossible in a Drive ID keeps the policy durable across worker restarts.
internal const val SYNC_PREFIX = "sync:"
internal const val SYNC_PICKER_ROOT_ID = SYNC_PREFIX + PICKER_ROOT_ID
fun String.isDeviceSync(): Boolean = startsWith(SYNC_PREFIX)
fun String.isPickerSource(): Boolean = this == PICKER_ROOT_ID || this == SYNC_PICKER_ROOT_ID
fun String.isAndroidSource(): Boolean = isPickerSource() || this == SHARE_ROOT_ID

/** Route persisted file and folder IDs the same way after a restart, independent of sign-in state. */
class SourceRepository(private val drive: DriveRepository, private val documents: DriveRepository) : DriveRepository {
    private fun source(id: String) =
        if (id.startsWith("content://") || id.startsWith(SHARE_ID_PREFIX)) documents else drive

    override suspend fun resolve(link: DriveLink) = drive.resolve(link)
    override suspend fun listPage(folderId: String, resourceKey: String?, pageToken: String?) =
        source(folderId).listPage(folderId, resourceKey, pageToken)
    override suspend fun fileMetadata(fileId: String, resourceKey: String?) =
        source(fileId).fileMetadata(fileId, resourceKey)
    override suspend fun openDownload(fileId: String, resourceKey: String?, fromByte: Long) =
        source(fileId).openDownload(fileId, resourceKey, fromByte)
}
