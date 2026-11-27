package com.drdisagree.teledrive.presentation.albums

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.media.MediaAlbumSource
import com.drdisagree.teledrive.domain.model.AlbumPolicy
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
    val wifiOnly: Boolean
)

data class AlbumsUiState(
    val loading: Boolean = true,
    val rows: List<AlbumRow> = emptyList(),
    val error: String? = null
) {
    val isEmpty: Boolean get() = !loading && rows.isEmpty() && error == null
}

/**
 * Lists the device's gallery albums with the policy each one carries. The album is the unit the
 * backup walks, so the switches here change what the next run copies without touching folders.
 */
class AlbumsViewModel(
    private val albumSource: MediaAlbumSource,
    private val channelRepository: ChannelRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AlbumsUiState())
    val uiState: StateFlow<AlbumsUiState> = _uiState.asStateFlow()

    init {
        refresh()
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
            val rows = albums
                .sortedByDescending { album -> album.items.maxOfOrNull { it.modifiedAt } ?: 0L }
                .map { album ->
                    val policy = policies[album.name] ?: AlbumPolicy()
                    AlbumRow(
                        name = album.name,
                        itemCount = album.items.size,
                        coverKey = album.items.firstOrNull()?.key,
                        enabled = policy.enabled,
                        wifiOnly = policy.wifiOnly
                    )
                }
            _uiState.update { it.copy(loading = false, rows = rows, error = null) }
        }
    }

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
