package com.abhranil.stashd.data.drive

/** These cannot be Drive IDs. Only the system document picker supplies content URIs. */
const val PICKER_ROOT_ID = "picker:documents"

/** Route persisted file and folder IDs the same way after a restart, independent of sign-in state. */
class SourceRepository(private val drive: DriveRepository, private val documents: DriveRepository) : DriveRepository {
    private fun source(id: String) = if (id.startsWith("content://")) documents else drive

    override suspend fun resolve(link: DriveLink) = drive.resolve(link)
    override suspend fun listPage(folderId: String, resourceKey: String?, pageToken: String?) =
        source(folderId).listPage(folderId, resourceKey, pageToken)
    override suspend fun fileMetadata(fileId: String, resourceKey: String?) =
        source(fileId).fileMetadata(fileId, resourceKey)
    override suspend fun openDownload(fileId: String, resourceKey: String?, fromByte: Long) =
        source(fileId).openDownload(fileId, resourceKey, fromByte)
}
