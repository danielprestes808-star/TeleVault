package com.drdisagree.teledrive.core.transfer

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.domain.model.BackupTrigger
import com.drdisagree.teledrive.domain.repository.BackupRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.first

/** Scans in the background, then hands the queue to [TransferQueueWorker] for the uploads. */
class BackupScanWorker(
    appContext: Context,
    params: WorkerParameters,
    private val backupRepository: BackupRepository,
    private val settingsRepository: SettingsRepository,
    private val transferScheduler: TransferScheduler
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = settingsRepository.preferences.first()
        val result = backupRepository.startBackup(BackupTrigger.MANUAL)
        SafeLog.d(TAG, "Background scan finished: $result")
        transferScheduler.kick(prefs.allowMeteredTransfers)
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "backup_scan"
        private const val TAG = "BackupScanWorker"
    }
}

class WorkBackupScanScheduler(
    private val context: Context,
    private val settingsRepository: SettingsRepository
) : BackupScanScheduler {

    override fun scheduleScan(): Boolean = runCatching {
        val prefs = kotlinx.coroutines.runBlocking {
            settingsRepository.preferences.first()
        }
        val request = OneTimeWorkRequestBuilder<BackupScanWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiresCharging(prefs.backupChargingOnly)
                    .setRequiredNetworkType(
                        if (prefs.backupWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                    )
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            BackupScanWorker.UNIQUE_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
        true
    }.onFailure { SafeLog.w("BackupScanScheduler", "Could not schedule the scan", it) }
        .getOrDefault(false)
}
