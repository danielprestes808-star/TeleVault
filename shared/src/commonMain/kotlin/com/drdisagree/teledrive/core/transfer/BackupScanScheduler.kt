package com.drdisagree.teledrive.core.transfer

/**
 * Handles the scan itself, not just the uploads.
 *
 * Android runs it in a worker so closing the app does not cancel a scan halfway and leave the rest
 * of the files for the next launch; every other platform returns false and the caller scans inline.
 */
interface BackupScanScheduler {

    /** Returns true when the scan was handed to the platform and the caller should stop. */
    fun scheduleScan(): Boolean
}

object InlineBackupScanScheduler : BackupScanScheduler {

    override fun scheduleScan(): Boolean = false
}
