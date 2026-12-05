package com.drdisagree.teledrive.domain.model

import com.drdisagree.teledrive.core.common.AppBrand

data class DriveChannel(
    val chatId: Long,
    val title: String,
    val fileCount: Int,
    val remoteFileCount: Int,
    val storedBytes: Long,
    val backupFolders: Set<String>,
    val backupAllStorage: Boolean = true,
    val isImported: Boolean = false,
    val photoPath: String?,
    val isActive: Boolean,
    val isIndexed: Boolean,
    val lastOpenedAt: Long,
    val lockedFiles: Int = 0
) {

    val origin: DriveOrigin get() = DriveOrigin.fromTitle(title)

    /** The part the user chose, empty for a drive that was never named. */
    val label: String
        get() = if (isImported) DriveOrigin.visibleTitle(title) else AppBrand.stripPrefix(DriveOrigin.visibleTitle(title))

    val displayName: String
        get() = label.ifEmpty { AppBrand.NAME }

    companion object {
        const val DRIVE_PREFIX = "TeleDrive"
    }
}
