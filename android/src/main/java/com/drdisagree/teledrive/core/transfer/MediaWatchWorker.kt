package com.drdisagree.teledrive.core.transfer

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.drdisagree.teledrive.core.common.AppError
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.domain.model.BackupTrigger
import com.drdisagree.teledrive.domain.repository.BackupRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.TelegramAuthRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * Only scans; the trigger belongs to MediaTriggerService, so a run can never cancel the work that
 * woke it.
 */
class MediaWatchWorker(
    appContext: Context,
    params: WorkerParameters,
    private val backupRepository: BackupRepository,
    private val telegramAuthRepository: TelegramAuthRepository,
    private val settingsRepository: SettingsRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = settingsRepository.preferences.first()
        SafeLog.d(
            TAG,
            "Media change seen: auto=${prefs.autoBackupEnabled} " +
                    "instant=${prefs.instantBackupEnabled} wifiOnly=${prefs.backupWifiOnly}"
        )
        if (!prefs.autoBackupEnabled || !prefs.instantBackupEnabled) {
            return Result.success()
        }

        val started = telegramAuthRepository.startFromStoredCredentials()
        if (started is AppResult.Failure || started.getOrNull() != true) return Result.success()

        val ready = withTimeoutOrNull(AUTH_TIMEOUT_MS.milliseconds) {
            telegramAuthRepository.authState.first { it == TelegramAuthState.Ready }
        } != null
        if (!ready) {
            SafeLog.d(TAG, "Telegram not ready yet, retrying later")
            return Result.retry()
        }

        return when (val result = backupRepository.startBackup(BackupTrigger.AUTOMATIC)) {
            is AppResult.Success -> {
                SafeLog.d(TAG, "Instant backup scan finished")
                Result.success()
            }

            is AppResult.Failure -> {
                SafeLog.w(TAG, "Instant backup scan failed: ${result.error}")
                if (result.error.isRetryableScanFailure()) Result.retry() else Result.failure()
            }
        }
    }

    companion object {
        private const val TAG = "MediaWatchWorker"
        private const val AUTH_TIMEOUT_MS = 45_000L
        const val UNIQUE_NAME = "media_watch"
    }
}

private fun AppError.isRetryableScanFailure(): Boolean =
    this is AppError.NetworkUnavailable ||
            this is AppError.Timeout ||
            this is AppError.RateLimited
