package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.common.AppError
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.telegram.StorageChannel
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramException
import com.drdisagree.teledrive.data.local.dao.StorageChannelDao
import com.drdisagree.teledrive.data.local.entity.StorageChannelEntity
import com.drdisagree.teledrive.domain.model.AlbumPolicy
import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.ExistingForum
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.domain.repository.ExclusionRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.SyncRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.withTimeoutOrNull

/** Switching only points the app at another chat id; nothing is deleted or downloaded again. */
class ChannelRepositoryImpl(
    private val channelDao: StorageChannelDao,
    private val telegramClient: TelegramClient,
    private val settingsRepository: SettingsRepository,
    private val syncRepository: SyncRepository,
    private val channelOwnership: ChannelOwnership,
    private val exclusionRepository: ExclusionRepository,
    private val accountRegistry: AccountSyncRegistry? = null
) : ChannelRepository {

    override fun observeChannels(): Flow<List<DriveChannel>> = combine(
        channelDao.observeAll(),
        settingsRepository.preferences.map { it.storageChatId },
        syncRepository.lockedFileCounts
    ) { channels, activeId, locked ->
        channels.map { channel -> channel.toDomain(activeId, locked[channel.chatId] ?: 0) }
    }

    override suspend fun refresh(): AppResult<List<DriveChannel>> = runTelegram {
        val remote = discoverChannels()
            ?: return@runTelegram AppResult.Failure(
                AppError.TelegramError(DISCOVERY_TIMEOUT_CODE, "Telegram did not respond")
            )
        val found = remote.mapTo(mutableSetOf()) { it.chatId }
        for (id in accountRegistry?.state?.value?.destinations?.values.orEmpty()) {
            if (id in found || channelDao.byId(id) != null) continue
            val registered = com.drdisagree.teledrive.core.common.runCatchingCancellable {
                telegramClient.getForumSupergroup(id)
            }.getOrNull() ?: continue
            channelDao.upsert(StorageChannelEntity(chatId = id, title = registered.title,
                remoteFileCount = registered.documentCount, isImported = true,
                addedAt = System.currentTimeMillis(), lastOpenedAt = 0))
        }
        val now = System.currentTimeMillis()
        for (channel in remote) {
            val known = channelDao.byId(channel.chatId)
            if (known == null) {
                channelDao.upsert(
                    StorageChannelEntity(
                        chatId = channel.chatId,
                        title = channel.title,
                        remoteFileCount = channel.documentCount,
                        addedAt = now,
                        lastOpenedAt = 0
                    )
                )
            } else {
                if (known.title != channel.title) {
                    channelDao.setTitle(channel.chatId, channel.title)
                }
                if (known.remoteFileCount != channel.documentCount) {
                    channelDao.setRemoteFileCount(channel.chatId, channel.documentCount)
                }
            }
            seedDefaultsOnce(channel.chatId)
            refreshPhoto(channel.chatId)
        }
        val activeId = settingsRepository.preferences.first().storageChatId
        if (activeId != null && channelDao.byId(activeId)?.lastOpenedAt == 0L) {
            channelDao.touch(activeId, now)
        }
        val remoteIds = remote.map { it.chatId }.toSet()
        channelDao.all()
            .filter { it.chatId !in remoteIds && it.chatId != activeId }
            .forEach { stale ->
                if (telegramClient.chatExists(stale.chatId) == false) {
                    SafeLog.w(TAG, "Dropping a drive no longer on the account #${stale.chatId}")
                    forget(stale.chatId)
                }
            }
        AppResult.Success(channelDao.all().map { it.toDomain(activeId) })
    }

    /**
     * Right after sign in TDLib has not loaded the chat list, so discovery retries until every
     * known drive is found.
     */
    private suspend fun discoverChannels(): List<StorageChannel>? {
        val confirmed = accountRegistry?.state?.value?.destinations?.values.orEmpty().toSet()
        val knownIds = channelDao.all().filterNot { it.isImported || it.chatId in confirmed }.map { it.chatId }
        val found = withTimeoutOrNull(DISCOVERY_BUDGET_MS.milliseconds) {
            var pass: List<StorageChannel> = emptyList()
            repeat(DISCOVERY_ATTEMPTS) { attempt ->
                pass = telegramClient.listStorageChannels(knownIds)
                if ((pass.isNotEmpty() || confirmed.isNotEmpty()) && pass.map { it.chatId }.containsAll(knownIds)) {
                    return@withTimeoutOrNull pass
                }
                if (attempt < DISCOVERY_ATTEMPTS - 1) delay(DISCOVERY_RETRY_MS.milliseconds)
            }
            pass
        }
        if (found == null) {
            SafeLog.w(TAG, "Drive discovery ran out of time")
            return null
        }
        if (found.isEmpty()) SafeLog.d(TAG, "No drive channels found on this account")
        return found
    }

    override suspend fun refreshKnown(): AppResult<Unit> = runTelegram {
        for (channel in channelDao.all()) {
            seedDefaultsOnce(channel.chatId)
            refreshPhoto(channel.chatId)
        }
        AppResult.Success(Unit)
    }

    override suspend fun activeDriveMissing(): Boolean {
        val activeId = settingsRepository.preferences.first().storageChatId ?: return false
        return runCatching { telegramClient.chatExists(activeId) }.getOrNull() == false
    }

    override suspend fun pruneDeleted(): AppResult<Int> = runTelegram {
        var removed = 0
        for (channel in channelDao.all()) {
            if (telegramClient.chatExists(channel.chatId) == false) {
                forget(channel.chatId)
                removed++
                SafeLog.d(TAG, "Dropped a drive whose channel is gone")
            }
        }
        val activeId = settingsRepository.preferences.first().storageChatId
        if (removed > 0 && activeId != null && channelDao.fileCount(activeId) == 0) {
            channelDao.touch(activeId, System.currentTimeMillis())
            seedDefaultsOnce(activeId)
            syncRepository.fullResync()
        }
        AppResult.Success(removed)
    }

    override suspend fun create(label: String): AppResult<DriveChannel> = runTelegram {
        val created = telegramClient.createStorageChannel(label)
        val now = System.currentTimeMillis()
        channelDao.upsert(
            StorageChannelEntity(
                chatId = created.chatId,
                title = created.title,
                addedAt = now,
                lastOpenedAt = 0
            )
        )
        seedDefaultsOnce(created.chatId)
        SafeLog.d(TAG, "Registered a new drive channel")
        AppResult.Success(channelDao.byId(created.chatId)!!.toDomain(activeId = null))
    }

    override suspend fun listAvailableForums(): AppResult<List<ExistingForum>> = runTelegram {
        val registered = channelDao.all().mapTo(mutableSetOf()) { it.chatId }
        AppResult.Success(
            telegramClient.listForumSupergroups()
                .map { ExistingForum(it.chatId, it.title, it.chatId in registered) }
                .sortedWith(compareByDescending<ExistingForum> { it.registered }.thenBy { it.title.lowercase() })
        )
    }

    override suspend fun useExistingForum(chatId: Long): AppResult<DriveChannel> = runTelegram {
        val forum = telegramClient.getForumSupergroup(chatId)
        if (!forum.isForum) {
            return@runTelegram AppResult.Failure(
                AppError.UnsupportedOperation("Choose a Telegram supergroup with Topics enabled.")
            )
        }
        var channel = channelDao.byId(chatId)
        if (channel == null) {
            val now = System.currentTimeMillis()
            channelDao.upsert(
                StorageChannelEntity(
                    chatId = forum.chatId,
                    title = forum.title,
                    photoPath = forum.photoPath,
                    isImported = true,
                    addedAt = now,
                    lastOpenedAt = 0
                )
            )
            seedDefaultsOnce(chatId)
            channel = channelDao.byId(chatId)
        }
        AppResult.Success(
            channel!!.toDomain(settingsRepository.preferences.first().storageChatId)
        )
    }

    override suspend fun switchTo(chatId: Long, index: Boolean): AppResult<Unit> {
        val current = settingsRepository.preferences.first().storageChatId
        if (current == chatId) return AppResult.Success(Unit)

        val known = channelDao.byId(chatId) ?: return AppResult.Failure(AppError.NotFound)
        settingsRepository.update { it.copy(storageChatId = chatId) }
        channelDao.touch(chatId, System.currentTimeMillis())
        channelOwnership.claimUnowned(chatId)
        seedDefaultsOnce(chatId)

        if (!index) return AppResult.Success(Unit)

        return if (channelDao.fileCount(chatId) == 0) {
            when (val result = syncRepository.fullResync()) {
                is AppResult.Success -> AppResult.Success(Unit)
                is AppResult.Failure -> AppResult.Failure(result.error)
            }
        } else {
            SafeLog.d(TAG, "Switched to an already indexed drive")
            AppResult.Success(Unit)
        }.also { if (known.lastOpenedAt == 0L) syncRepository.incrementalSync() }
    }

    override suspend fun rename(chatId: Long, label: String): AppResult<Unit> = runTelegram {
        val channel = channelDao.byId(chatId)
        val title = if (channel?.isImported == true) {
            telegramClient.renameForumSupergroup(chatId, DriveOrigin.fromTitle(channel.title).tagged(label.trim()))
        } else {
            telegramClient.renameStorageChannel(chatId, label)
        }
        channelDao.setTitle(chatId, title)
        AppResult.Success(Unit)
    }

    override suspend fun originOf(chatId: Long): DriveOrigin =
        accountRegistry?.state?.value?.destinations?.entries?.firstOrNull { it.value == chatId }?.key
            ?: channelDao.byId(chatId)?.let { DriveOrigin.fromTitle(it.title) } ?: DriveOrigin.UNCLASSIFIED

    override suspend fun setOrigin(chatId: Long, origin: DriveOrigin): AppResult<Unit> = runTelegram {
        val channel = channelDao.byId(chatId) ?: return@runTelegram AppResult.Failure(AppError.NotFound)
        val title = if (channel.isImported) {
            telegramClient.renameForumSupergroup(chatId, origin.tagged(DriveOrigin.visibleTitle(channel.title).take(110)))
        } else {
            telegramClient.renameStorageChannel(chatId, channel.title, origin)
        }
        channelDao.setTitle(chatId, title)
        AppResult.Success(Unit)
    }

    override suspend fun deleteRemotely(chatId: Long): AppResult<Unit> {
        if (channelDao.all().size <= 1 && channelDao.byId(chatId)?.isImported != true) {
            return AppResult.Failure(AppError.LastDriveRemaining)
        }
        return deleteConfirmed(chatId)
    }

    private suspend fun deleteConfirmed(chatId: Long): AppResult<Unit> = runTelegram {
        try {
            telegramClient.deleteStorageChannel(chatId)
        } catch (e: TelegramException) {
            if (telegramClient.chatExists(chatId) != false) throw e
            SafeLog.w(TAG, "Drive channel was already gone, removing it here")
        }
        forget(chatId)
        AppResult.Success(Unit)
    }

    /**
     * The first drive to ask adopts folders configured in the device preferences, so an upgrade
     * keeps them.
     */
    override suspend fun backupFolders(chatId: Long): Set<String> {
        val row = channelDao.byId(chatId) ?: return emptySet()
        val stored = row.backupFolders.toFolderSet()
        if (stored.isNotEmpty()) return stored

        val legacy = settingsRepository.preferences.first().backupFolders
        if (legacy.isEmpty()) return emptySet()
        val legacyRole = if (legacy.all { it.startsWith("/storage/") || it.startsWith("/sdcard/") ||
            it.startsWith("content://") }) DriveOrigin.MOBILE else DriveOrigin.COMPUTER
        if (originOf(chatId) != legacyRole) return emptySet()
        setBackupFolders(chatId, legacy)
        setBackupAllStorage(chatId, false)
        settingsRepository.update { it.copy(backupFolders = it.backupFolders - legacy) }
        SafeLog.d(TAG, "Adopted ${legacy.size} backup folders from device settings")
        return legacy
    }

    override suspend fun setBackupFolders(chatId: Long, folders: Set<String>) {
        channelDao.setBackupFolders(chatId, folders.joinToString(FOLDER_SEPARATOR))
    }

    override suspend fun backupAllStorage(chatId: Long): Boolean =
        channelDao.byId(chatId)?.backupAllStorage ?: true

    override suspend fun setBackupAllStorage(chatId: Long, enabled: Boolean) {
        channelDao.setBackupAllStorage(chatId, enabled)
    }

    override suspend fun albumPolicies(chatId: Long): Map<String, AlbumPolicy> {
        val row = channelDao.byId(chatId) ?: return emptyMap()
        return AlbumPolicyCodec.decode(row.albumSettings)
    }

    override suspend fun setAlbumPolicy(chatId: Long, album: String, policy: AlbumPolicy) {
        val row = channelDao.byId(chatId) ?: return
        val updated = AlbumPolicyCodec.decode(row.albumSettings).toMutableMap()
        if (policy == AlbumPolicy()) updated.remove(album) else updated[album] = policy
        channelDao.setAlbumSettings(chatId, AlbumPolicyCodec.encode(updated))
    }

    override suspend fun supportsTopics(chatId: Long): Boolean =
        runCatching { telegramClient.isForum(chatId) }.getOrDefault(false)

    override suspend fun repairTopics(chatId: Long): AppResult<Int> = runTelegram {
        AppResult.Success(syncRepository.repairFolderTopics(chatId))
    }

    /**
     * Fetched on every refresh so a changed picture propagates; a failed fetch keeps the last one.
     */
    private suspend fun refreshPhoto(chatId: Long) {
        val current = runCatching { telegramClient.fetchChannelPhoto(chatId) }
            .getOrElse { return }
        if (current != channelDao.byId(chatId)?.photoPath) {
            channelDao.setPhotoPath(chatId, current)
        }
    }

    private suspend fun seedDefaultsOnce(chatId: Long) {
        if (channelDao.byId(chatId)?.defaultsSeeded != false) return
        exclusionRepository.ensureDefaults(chatId)
        channelDao.markDefaultsSeeded(chatId)
    }

    private suspend fun forget(chatId: Long) {
        channelDao.deleteFiles(chatId)
        channelDao.deleteFolders(chatId)
        channelDao.delete(chatId)
        if (settingsRepository.preferences.first().storageChatId == chatId) {
            val fallback = channelDao.all().firstOrNull()
            settingsRepository.update { it.copy(storageChatId = fallback?.chatId) }
            fallback?.let { channelOwnership.claimUnowned(it.chatId) }
        }
        SafeLog.d(TAG, "Removed a drive from this device")
    }

    private suspend fun StorageChannelEntity.toDomain(
        activeId: Long?,
        lockedFiles: Int = 0
    ) = DriveChannel(
        chatId = chatId,
        title = title,
        fileCount = channelDao.fileCount(chatId),
        remoteFileCount = remoteFileCount,
        storedBytes = channelDao.storedBytes(chatId),
        backupFolders = backupFolders.toFolderSet(),
        backupAllStorage = backupAllStorage,
        isImported = isImported,
        photoPath = photoPath?.takeIf { File(it).exists() },
        isActive = chatId == activeId,
        isIndexed = lastOpenedAt > 0 || channelDao.fileCount(chatId) > 0,
        lastOpenedAt = lastOpenedAt,
        lockedFiles = lockedFiles
    )

    private fun String.toFolderSet(): Set<String> =
        split(FOLDER_SEPARATOR).filter { it.isNotBlank() }.toSet()

    private inline fun <T> runTelegram(block: () -> AppResult<T>): AppResult<T> = try {
        block()
    } catch (e: TelegramException) {
        AppResult.Failure(
            if (e.isUserRestricted) {
                AppError.TelegramAccountRestricted
            } else if (e.isChannelLimit) {
                AppError.ChannelLimitReached
            } else if (e.isRateLimit) {
                AppError.RateLimited(e.retryAfterSeconds ?: 0)
            } else {
                AppError.TelegramError(e.code, e.message)
            }
        )
    }

    private companion object {
        const val TAG = "ChannelRepository"
        const val DISCOVERY_BUDGET_MS = 60_000L
        const val DISCOVERY_TIMEOUT_CODE = 408
        const val DISCOVERY_ATTEMPTS = 4
        const val DISCOVERY_RETRY_MS = 1_500L
        const val FOLDER_SEPARATOR = "\n"
    }
}
