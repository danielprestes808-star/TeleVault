package com.drdisagree.teledrive.presentation.albums

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.media.MediaAlbumSource
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.dao.FolderDao
import com.drdisagree.teledrive.domain.model.AlbumPolicy
import com.drdisagree.teledrive.domain.model.estimateEtaSeconds
import com.drdisagree.teledrive.domain.repository.BackupRepository
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlbumRow(
    val name: String,
    val itemCount: Int,
    val coverKey: String?,
    val enabled: Boolean,
    val wifiOnly: Boolean,
    val uploadedCount: Int = 0,
    val totalBytes: Long = 0,
    val uploadedBytes: Long = 0,
    val etaSeconds: Long? = null
) {
    val progress: Float
        get() = if (itemCount > 0) uploadedCount.toFloat() / itemCount else 0f

    val isComplete: Boolean get() = itemCount > 0 && uploadedCount >= itemCount

    val remainingBytes: Long get() = (totalBytes - uploadedBytes).coerceAtLeast(0)
}

data class AlbumsUiState(
    val loading: Boolean = true,
    val rows: List<AlbumRow> = emptyList(),
    val error: String? = null,
    val backingUp: Boolean = false
) {
    val isEmpty: Boolean get() = !loading && rows.isEmpty() && error == null

    val totalBytes: Long get() = rows.sumOf { it.totalBytes }
    val uploadedBytes: Long get() = rows.sumOf { it.uploadedBytes }
}

/**
 * Lists the device's gallery albums with the policy each one carries and how much of it is already
 * in the drive. The album is the unit the backup walks, so the switches here change what the next
 * run copies without touching folders.
 */
class AlbumsViewModel(
    private val albumSource: MediaAlbumSource,
    private val channelRepository: ChannelRepository,
    private val settingsRepository: SettingsRepository,
    private val backupRepository: BackupRepository,
    private val fileDao: FileDao,
    private val folderDao: FolderDao
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlbumsUiState())
    val uiState: StateFlow<AlbumsUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            // A running session changes the numbers under the rows, so the list follows it instead
            // of waiting for the user to come back to the screen.
            backupRepository.observeActiveSession().collect { session ->
                _uiState.update { it.copy(backingUp = session != null) }
                if (session != null) refreshProgress()
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            val chatId = settingsRepository.preferences.first().storageChatId
            val policies = if (chatId != null) {
                runCatching { channelRepository.albumPolicies(chatId) }
                    .onFailure { SafeLog.w(TAG, "Could not read album policies", it) }
                    .getOrDefault(emptyMap())
            } else {
                emptyMap()
            }
            val albums = runCatching { albumSource.albums() }
                .onFailure { SafeLog.w(TAG, "Could not read gallery albums", it) }
                .getOrNull()
            if (albums == null) {
                _uiState.update {
                    it.copy(loading = false, error = "Could not read the gallery")
                }
                return@launch
            }
            val folders = chatId?.let { id ->
                runCatching { folderDao.allFolders(id).associate { it.name to it.id } }
                    .getOrDefault(emptyMap())
            } ?: emptyMap()
            val speed = currentSpeed()

            val rows = albums
                .sortedByDescending { album -> album.items.maxOfOrNull { it.modifiedAt } ?: 0L }
                .map { album ->
                    val policy = policies[album.name] ?: AlbumPolicy()
                    val folderId = folders[album.name]
                    val uploadedCount = folderId?.let { countUploaded(it) } ?: 0
                    val uploadedBytes = folderId?.let { bytesUploaded(it) } ?: 0L
                    val totalBytes = album.items.sumOf { it.sizeBytes }
                    AlbumRow(
                        name = album.name,
                        itemCount = album.items.size,
                        coverKey = album.items.firstOrNull()?.key,
                        enabled = policy.enabled,
                        wifiOnly = policy.wifiOnly,
                        uploadedCount = uploadedCount.coerceAtMost(album.items.size),
                        totalBytes = totalBytes,
                        uploadedBytes = uploadedBytes.coerceAtMost(totalBytes),
                        etaSeconds = estimateEtaSeconds(
                            (totalBytes - uploadedBytes).coerceAtLeast(0),
                            speed
                        )
                    )
                }
            _uiState.update { it.copy(loading = false, rows = rows, error = null) }
        }
    }

    /** Cheap path used while a session runs: only the counters change. */
    private suspend fun refreshProgress() {
        val chatId = settingsRepository.preferences.first().storageChatId ?: return
        val folders = runCatching { folderDao.allFolders(chatId).associate { it.name to it.id } }
            .getOrDefault(emptyMap())
        val speed = currentSpeed()
        _uiState.update { state ->
            state.copy(
                rows = state.rows.map { row ->
                    val folderId = folders[row.name] ?: return@map row
                    val uploadedCount = countUploaded(folderId).coerceAtMost(row.itemCount)
                    val uploadedBytes = bytesUploaded(folderId).coerceAtMost(row.totalBytes)
                    row.copy(
                        uploadedCount = uploadedCount,
                        uploadedBytes = uploadedBytes,
                        etaSeconds = estimateEtaSeconds(
                            (row.totalBytes - uploadedBytes).coerceAtLeast(0),
                            speed
                        )
                    )
                }
            )
        }
    }

    private suspend fun currentSpeed(): Long {
        val session = runCatching { backupRepository.observeActiveSession().first() }
            .getOrNull() ?: return 0
        val elapsedMs = (System.currentTimeMillis() - session.startedAt).coerceAtLeast(1)
        if (session.transferredBytes <= 0) return 0
        return session.transferredBytes * 1000 / elapsedMs
    }

    private suspend fun countUploaded(folderId: String): Int =
        runCatching { fileDao.uploadedCountInFolder(folderId) }.getOrDefault(0)

    private suspend fun bytesUploaded(folderId: String): Long =
        runCatching { fileDao.uploadedBytesInFolder(folderId) }.getOrDefault(0)

    fun setEnabled(album: String, enabled: Boolean) =
        updatePolicy(album) { it.copy(enabled = enabled) }

    fun setWifiOnly(album: String, wifiOnly: Boolean) =
        updatePolicy(album) { it.copy(wifiOnly = wifiOnly) }

    private fun updatePolicy(album: String, transform: (AlbumPolicy) -> AlbumPolicy) {
        viewModelScope.launch {
            val chatId = settingsRepository.preferences.first().storageChatId ?: return@launch
            val current = _uiState.value.rows.firstOrNull { it.name == album } ?: return@launch
            val policy = transform(AlbumPolicy(current.enabled, current.wifiOnly))
            _uiState.update { state ->
                state.copy(
                    rows = state.rows.map { row ->
                        if (row.name != album) row
                        else row.copy(enabled = policy.enabled, wifiOnly = policy.wifiOnly)
                    }
                )
            }
            runCatching { channelRepository.setAlbumPolicy(chatId, album, policy) }
                .onFailure { SafeLog.w(TAG, "Could not save the policy of $album", it) }
        }
    }

    private companion object {
        const val TAG = "AlbumsViewModel"
    }
}
