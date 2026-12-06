package com.drdisagree.teledrive.presentation.home

import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.common.runCatchingCancellable
import com.drdisagree.teledrive.data.local.dao.StorageChannelDao
import com.drdisagree.teledrive.data.mapper.toDomain
import com.drdisagree.teledrive.domain.model.DriveFile
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.network.NetworkMonitor
import com.drdisagree.teledrive.core.network.NetworkStatus
import com.drdisagree.teledrive.core.permissions.PermissionChecker
import com.drdisagree.teledrive.core.power.PowerMonitor
import com.drdisagree.teledrive.core.publish.PublishScheduler
import com.drdisagree.teledrive.core.security.AppLockManager
import com.drdisagree.teledrive.core.transfer.BackupGate
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.dao.FolderDao
import com.drdisagree.teledrive.data.repository.ActiveChannel
import com.drdisagree.teledrive.data.repository.AccountSyncRegistry
import com.drdisagree.teledrive.core.transfer.BackupScanScheduler
import com.drdisagree.teledrive.domain.model.BackupTrigger
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.domain.model.StorageSlice
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.domain.repository.BackupRepository
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.SyncRepository
import com.drdisagree.teledrive.domain.repository.TelegramAuthRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.presentation.common.UiText
import com.drdisagree.teledrive.presentation.common.toUiText
import com.drdisagree.teledrive.resources.index_saved
import com.drdisagree.teledrive.resources.storage_cleanup_result
import com.drdisagree.teledrive.resources.telegram_sources_failed
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.home_backing_up_new_files
import com.drdisagree.teledrive.resources.home_nothing_new_to_back_up
import com.drdisagree.teledrive.resources.home_queued_files
import com.drdisagree.teledrive.resources.home_switched_drive
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BackupCardPreview(val media: List<DriveFile> = emptyList(), val lastBackup: Long? = null)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val fileRepository: FileRepository,
    private val transferRepository: TransferRepository,
    private val backupRepository: BackupRepository,
    private val backupScanScheduler: BackupScanScheduler,
    private val syncRepository: SyncRepository,
    private val telegramAuthRepository: TelegramAuthRepository,
    private val networkMonitor: NetworkMonitor,
    private val permissionChecker: PermissionChecker,
    private val appLockManager: AppLockManager,
    private val settingsRepository: SettingsRepository,
    private val fileDao: FileDao,
    private val storageChannels: StorageChannelDao,
    private val telegram: TelegramClient,
    private val activeChannel: ActiveChannel,
    private val accountRegistry: AccountSyncRegistry,
    private val channelRepository: ChannelRepository,
    private val powerMonitor: PowerMonitor,
    private val folderDao: FolderDao,
    private val publishScheduler: PublishScheduler
) : ViewModel() {

    private val missingPermissions = MutableStateFlow(permissionChecker.missingCritical())
    private val _scanning = MutableStateFlow(false)
    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)

    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    val messages: SharedFlow<UiText> = _messages.asSharedFlow()

    private val activeDrive: Flow<DriveChannel?> = activeChannel.observe()
        .flatMapLatest { chatId ->
            channelRepository.observeChannels().map { channels ->
                channels.firstOrNull { it.chatId == chatId }
            }
        }

    val accountDrives: StateFlow<List<DriveChannel>> = channelRepository.observeChannels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun rootFolders(chatId: Long) = folderDao.observeChildrenWithCountsScoped(null, chatId, false, false)

    fun backupPreview(chatId: Long): Flow<BackupCardPreview> {
        val remoteDate = storageChannels.latestBackedUpMessage(chatId).distinctUntilChanged()
            .mapLatest { messageId ->
                messageId?.let {
                    runCatchingCancellable { telegram.getDocument(chatId, it)?.dateSeconds }
                        .getOrNull()?.takeIf { seconds -> seconds > 0 }?.times(1000L)
                }
            }.onStart { emit(null) }
        return combine(storageChannels.recentBackupMedia(chatId), storageChannels.lastRecordedBackup(chatId), remoteDate) {
                media, recorded, remote ->
            BackupCardPreview(media.map { it.toDomain() }, listOfNotNull(recorded, remote).maxOrNull())
        }.distinctUntilChanged()
    }

    val accountState = accountRegistry.state

    private val _findingDrives = MutableStateFlow(false)
    val findingDrives: StateFlow<Boolean> = _findingDrives.asStateFlow()

    val checkingCopies = MutableStateFlow<Long?>(null)

    fun checkCopies(chatId: Long, saveIndex: Boolean = false) {
        if (!checkingCopies.compareAndSet(null, chatId)) return
        viewModelScope.launch {
            try {
                when (val result = if (saveIndex) syncRepository.saveDriveIndex(chatId) else syncRepository.indexBackupDrive(chatId)) {
                    is AppResult.Success -> _messages.emit(if (saveIndex) UiText.Resource(Res.string.index_saved)
                        else UiText.Resource(Res.string.storage_cleanup_result, result.value.archivedCopies))
                    is AppResult.Failure -> _messages.emit(result.error.toUiText())
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                _messages.emit(UiText.Resource(Res.string.telegram_sources_failed))
            } finally {
                checkingCopies.value = null
            }
        }
    }

    private var indexJob: kotlinx.coroutines.Job? = null

    fun refreshAccountDrives(reportError: Boolean = true) {
        if (_findingDrives.value) return
        _findingDrives.value = true
        viewModelScope.launch {
            try {
                val selected = accountRegistry.refresh().destinations.values.toSet()
                val result = channelRepository.refresh()
                when (result) {
                    is AppResult.Success -> {
                        val known = result.value.map { it.chatId }.toSet()
                        for (chatId in selected - known) channelRepository.useExistingForum(chatId)
                        for (drive in result.value) {
                            for ((role, evidence) in storageChannels.backupRootEvidence(drive.chatId).groupBy { it.origin }) {
                                accountRegistry.registerRoots(drive.chatId, DriveOrigin.valueOf(role), evidence.map { it.rootId }.toSet())
                            }
                        }
                        indexJob?.cancel()
                        indexJob = viewModelScope.launch {
                            for (chatId in selected) {
                                val indexed = runCatchingCancellable { syncRepository.indexBackupDrive(chatId) }
                                val result = indexed.getOrNull()
                                if (reportError && result is AppResult.Failure) {
                                    _messages.tryEmit(result.error.toUiText())
                                } else if (reportError && indexed.isFailure) {
                                    _messages.tryEmit(UiText.Resource(Res.string.telegram_sources_failed))
                                }
                            }
                        }
                    }
                    is AppResult.Failure -> if (reportError) _messages.tryEmit(result.error.toUiText())
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                if (reportError) _messages.tryEmit(UiText.Resource(Res.string.telegram_sources_failed))
            } finally {
                _findingDrives.value = false
            }
        }
    }

    fun openAccountDrive(chatId: Long, opened: () -> Unit) {
        if (_findingDrives.value) return
        _findingDrives.value = true
        viewModelScope.launch {
            try {
                when (val result = channelRepository.switchTo(chatId)) {
                    is AppResult.Success -> opened()
                    is AppResult.Failure -> _messages.tryEmit(result.error.toUiText())
                }
            } finally {
                _findingDrives.value = false
            }
        }
    }

    val driveCount: StateFlow<Int> = channelRepository.observeChannels()
        .map { it.size }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 1)

    fun cycleDrive(direction: Int) {
        viewModelScope.launch {
            val channels = channelRepository.observeChannels().first()
            if (channels.size < 2) return@launch
            val index = channels.indexOfFirst { it.isActive }
            if (index < 0) return@launch
            val target = channels[(index + direction).mod(channels.size)]
            if (channelRepository.switchTo(target.chatId) is AppResult.Success) {
                _messages.tryEmit(
                    UiText.Resource(Res.string.home_switched_drive, target.displayName)
                )
            }
        }
    }

    @OptIn(FlowPreview::class)
    private val counts: Flow<HomeCounts> = activeChannel.observe().flatMapLatest { chatId ->
        fileDao.observeHomeAggregates(chatId)
            .debounce(COUNTS_DEBOUNCE_MS.milliseconds)
            .distinctUntilChanged()
            .map { aggregates ->
                HomeCounts(
                    total = aggregates.total,
                    remoteBytes = aggregates.remoteBytes,
                    backedUp = aggregates.backedUp,
                    pending = aggregates.queued,
                    failed = aggregates.failed,
                    localOnly = aggregates.localOnly,
                    offlineBytes = aggregates.offlineBytes
                )
            }
    }

    private val countsAndStorage: Flow<Triple<HomeCounts, List<StorageSlice>, Long?>> = combine(
        counts,
        fileRepository.observeStorageByCategory(),
        backupRepository.observeLastBackupAt()
    ) { totals, slices, lastBackupAt -> Triple(totals, slices, lastBackupAt) }

    val uiState: StateFlow<HomeUiState> = combine(
        countsAndStorage,
        fileRepository.observeRecent(12),
        fileRepository.observeFavoriteFolders(),
        combine(
            transferRepository.observeActiveCount(),
            transferRepository.observeRunningBackupBytes()
        ) { count, runningBackupBytes -> count to runningBackupBytes },
        combine(
            backupRepository.observeActiveSession(),
            telegramAuthRepository.connectionState,
            networkMonitor.status,
            missingPermissions,
            combine(
                settingsRepository.preferences,
                syncRepository.syncing,
                activeDrive,
                powerMonitor.charging,
                ::HomeSettings
            )
        ) { session, connection, network, missing, settings ->
            val (prefs, syncing, drive, charging) = settings
            HomeMisc(
                syncing,
                session,
                connection,
                network,
                missing,
                drive,
                prefs.autoBackupEnabled,
                prefs.appLockEnabled,
                prefs.showArchivedFiles,
                prefs.showHiddenFiles,
                prefs.showRecentFiles,
                BackupGate.hold(prefs, network, charging)
            )
        }
    ) { countsWithStorage, recents, favorites, activeTransfers, misc ->
        val (counts, storage, lastBackupAt) = countsWithStorage
        val (activeTransferCount, runningBackupBytes) = activeTransfers
        val (syncing, session, connection, network, missing, drive) = misc
        val appLockEnabled = misc.appLockEnabled
        val showArchived = misc.showArchivedSection
        val showHidden = misc.showHiddenSection
        HomeUiState(
            loading = false,
            connection = connection,
            offline = network == NetworkStatus.UNAVAILABLE,
            totalFiles = counts.total,
            remoteBytes = counts.remoteBytes,
            backedUpCount = counts.backedUp,
            pendingCount = counts.pending,
            localOnlyCount = counts.localOnly,
            failedCount = counts.failed,
            recentFiles = recents,
            favoriteFolders = favorites,
            activeBackup = session,
            backupTransferredBytes = (
                (session?.transferredBytes ?: 0L) + runningBackupBytes
            ).coerceAtMost(session?.totalBytes ?: 0L),
            missingPermissions = missing,
            backupFoldersSelected = drive?.let {
                it.backupAllStorage || it.backupFolders.isNotEmpty()
            } == true,
            activeChannel = drive,
            storage = storage,
            autoBackupEnabled = misc.autoBackupEnabled,
            lastBackupAt = lastBackupAt,
            appLockEnabled = appLockEnabled,
            rebuilding = syncing,
            showArchivedSection = showArchived,
            showHiddenSection = showHidden,
            showRecentSection = misc.showRecentSection,
            activeTransferCount = activeTransferCount,
            offlineBytes = counts.offlineBytes,
            backupHold = misc.backupHold
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** A folder scan never reaches files added by hand, or canceled or failed on their way up. */
    fun backUpPending() {
        if (_scanning.value) return
        viewModelScope.launch {
            _scanning.value = true
            val message = when (val result = transferRepository.enqueuePendingUploads()) {
                is AppResult.Success -> if (result.value == 0) {
                    UiText.Resource(Res.string.home_nothing_new_to_back_up)
                } else {
                    UiText.PluralResource(
                        Res.plurals.home_queued_files, result.value,
                        result.value
                    )
                }

                is AppResult.Failure -> result.error.toUiText()
            }
            _scanning.value = false
            _messages.tryEmit(message)
        }
    }

    val pendingSync: StateFlow<PendingSync> = combine(
        fileDao.observePendingPublishCount(),
        folderDao.observePendingPublishCount()
    ) { files, folders -> PendingSync(files, folders > 0) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PendingSync())

    fun syncNow() = publishScheduler.kick()

    val sections: StateFlow<HomeSections> = settingsRepository.preferences
        .map(HomeSections::of)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeSections.of(UserPreferences()))

    fun claimFirstConnect(): Boolean = firstConnectClaimed.compareAndSet(false, true)

    private val lockedPromptDismissed = MutableStateFlow(false)

    val lockedFilesPrompt: StateFlow<Int> = combine(
        activeChannel.observe(),
        syncRepository.lockedFileCounts,
        lockedPromptDismissed
    ) { chatId, counts, dismissed ->
        if (dismissed || chatId == null) 0 else counts[chatId] ?: 0
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun dismissLockedFilesPrompt() {
        lockedPromptDismissed.value = true
    }

    fun scanNow() {
        if (_scanning.value) return
        // Android scans in a worker, so leaving the screen does not cancel half the scan.
        if (backupScanScheduler.scheduleScan()) {
            _messages.tryEmit(UiText.Resource(Res.string.home_backing_up_new_files))
            return
        }
        viewModelScope.launch {
            _scanning.value = true
            val message = when (val result = backupRepository.startBackup(BackupTrigger.MANUAL)) {
                is AppResult.Success ->
                    if (result.value == null) {
                        UiText.Resource(Res.string.home_nothing_new_to_back_up)
                    } else {
                        UiText.Resource(Res.string.home_backing_up_new_files)
                    }

                is AppResult.Failure -> result.error.toUiText()
            }
            _scanning.value = false
            _messages.tryEmit(message)
        }
    }

    fun pauseBackup(sessionId: String) {
        viewModelScope.launch { backupRepository.pauseBackup(sessionId) }
    }

    fun resumeBackup(sessionId: String) {
        viewModelScope.launch { backupRepository.resumeBackup(sessionId) }
    }

    fun cancelBackup(sessionId: String) {
        viewModelScope.launch { backupRepository.cancelBackup(sessionId) }
    }

    fun lockNow() = appLockManager.lockNow()

    fun refreshPermissions() {
        missingPermissions.value = permissionChecker.missingCritical()
    }

    private companion object {
        const val COUNTS_DEBOUNCE_MS = 300L
        val firstConnectClaimed = AtomicBoolean(false)
    }
}
