package com.drdisagree.teledrive.domain.repository

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.media.MediaAlbum
import com.drdisagree.teledrive.domain.model.BackupSession
import com.drdisagree.teledrive.domain.model.BackupTrigger
import kotlinx.coroutines.flow.Flow

interface BackupRepository {

    fun observeActiveSession(): Flow<BackupSession?>

    fun observeLastBackupAt(): Flow<Long?>

    fun observeRecentSessions(limit: Int): Flow<List<BackupSession>>

    /** Returns the session id, or null when there is nothing to back up. */
    suspend fun startBackup(trigger: BackupTrigger): AppResult<String?>

    suspend fun startComputerBackup(chatId: Long): AppResult<String?> =
        AppResult.Failure(com.drdisagree.teledrive.core.common.AppError.UnsupportedOperation("PC backup unavailable"))

    suspend fun pauseBackup(sessionId: String)

    suspend fun resumeBackup(sessionId: String)

    suspend fun cancelBackup(sessionId: String)

    suspend fun syncActiveSessionWithSelection()

    /** Called at startup so a session whose transfers finished while the app was dead settles. */
    suspend fun refreshActiveSession()

    /** Albums the device gallery reports; the drive creates one folder and topic for each. */
    suspend fun galleryAlbums(): List<MediaAlbum>

    /** Creates local album folders and their Telegram topics without uploading media. */
    suspend fun prepareGalleryTopics(chatId: Long): AppResult<Int>
}
