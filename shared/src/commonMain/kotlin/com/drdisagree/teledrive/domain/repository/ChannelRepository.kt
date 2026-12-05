package com.drdisagree.teledrive.domain.repository

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.domain.model.AlbumPolicy
import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.ExistingForum
import kotlinx.coroutines.flow.Flow

interface ChannelRepository {

    fun observeChannels(): Flow<List<DriveChannel>>

    suspend fun refresh(): AppResult<List<DriveChannel>>

    suspend fun refreshKnown(): AppResult<Unit>

    /** True only when the active drive's channel is confirmed gone. */
    suspend fun activeDriveMissing(): Boolean

    suspend fun pruneDeleted(): AppResult<Int>

    suspend fun create(label: String): AppResult<DriveChannel>

    suspend fun listAvailableForums(): AppResult<List<ExistingForum>>

    /** Registers a forum as an external drive; the app must never rename or delete that chat. */
    suspend fun useExistingForum(chatId: Long): AppResult<DriveChannel>

    /** [index] false lets onboarding defer indexing to the pass it runs at the end of setup. */
    suspend fun switchTo(chatId: Long, index: Boolean = true): AppResult<Unit>

    suspend fun rename(chatId: Long, label: String): AppResult<Unit>

    suspend fun setOrigin(chatId: Long, origin: DriveOrigin): AppResult<Unit>

    suspend fun originOf(chatId: Long): DriveOrigin

    suspend fun deleteRemotely(chatId: Long): AppResult<Unit>

    suspend fun backupFolders(chatId: Long): Set<String>

    /** Per-album backup policy of a drive; a missing album means "back up on any network". */
    suspend fun albumPolicies(chatId: Long): Map<String, AlbumPolicy>

    suspend fun setAlbumPolicy(chatId: Long, album: String, policy: AlbumPolicy)

    /** Creates the missing topics of root folders and returns how many were linked. */
    suspend fun repairTopics(chatId: Long): AppResult<Int>

    /** True when the drive is a forum, so its root folders can own topics. */
    suspend fun supportsTopics(chatId: Long): Boolean

    suspend fun setBackupFolders(chatId: Long, folders: Set<String>)

    suspend fun backupAllStorage(chatId: Long): Boolean

    suspend fun setBackupAllStorage(chatId: Long, enabled: Boolean)
}
