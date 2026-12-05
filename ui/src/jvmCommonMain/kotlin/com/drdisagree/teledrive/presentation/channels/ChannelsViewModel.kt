package com.drdisagree.teledrive.presentation.channels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.app_drive_recreated
import com.drdisagree.teledrive.resources.channels_creating_drive
import com.drdisagree.teledrive.resources.channels_creating_topics
import com.drdisagree.teledrive.resources.channels_loading_existing_groups
import com.drdisagree.teledrive.resources.channels_deleting
import com.drdisagree.teledrive.resources.channels_looking_for_drives
import com.drdisagree.teledrive.resources.channels_opening_drive
import com.drdisagree.teledrive.resources.channels_removed_missing
import com.drdisagree.teledrive.resources.channels_renaming
import com.drdisagree.teledrive.resources.channels_topics_created
import com.drdisagree.teledrive.resources.channels_existing_group_ready
import com.drdisagree.teledrive.resources.message_created_drive
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.data.repository.AccountSyncRegistry
import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.ExistingForum
import com.drdisagree.teledrive.domain.repository.BackupRepository
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.presentation.common.UiText
import com.drdisagree.teledrive.presentation.common.toUiText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import com.drdisagree.teledrive.core.common.AppError

class ChannelsViewModel(
    private val channelRepository: ChannelRepository,
    private val backupRepository: BackupRepository,
    private val accountRegistry: AccountSyncRegistry
) : ViewModel() {

    val accountState = accountRegistry.state

    val channels: StateFlow<List<DriveChannel>> = channelRepository.observeChannels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _working = MutableStateFlow<UiText?>(null)
    val working: StateFlow<UiText?> = _working.asStateFlow()

    private val _messages = MutableSharedFlow<UiText>(extraBufferCapacity = 4)
    val messages = _messages.asSharedFlow()

    /** chatId -> forum drive, so the list can say whether folders become topics. */
    private val _topics = MutableStateFlow<Map<Long, Boolean>>(emptyMap())
    val topics: StateFlow<Map<Long, Boolean>> = _topics.asStateFlow()

    private val _availableForums = MutableStateFlow<List<ExistingForum>>(emptyList())
    val availableForums: StateFlow<List<ExistingForum>> = _availableForums.asStateFlow()

    init {
        refresh()
    }

    fun refresh() = run(UiText.Resource(Res.string.channels_looking_for_drives)) {
        val pruned = channelRepository.pruneDeleted()
        if (pruned is AppResult.Success && pruned.value > 0) {
            _messages.tryEmit(
                UiText.Resource(Res.string.channels_removed_missing, pruned.value)
            )
        }
        val result = channelRepository.refresh()
        if (result is AppResult.Success) {
            val known = result.value.map { it.chatId }.toSet()
            val destinations = accountRegistry.refresh().destinations.values.toSet()
            for (chatId in destinations - known) channelRepository.useExistingForum(chatId)
        }
        if (result is AppResult.Success && result.value.isEmpty() &&
            accountRegistry.state.value.destinations.isEmpty()
        ) {
            channelRepository.create(DEFAULT_DRIVE_LABEL).let { created ->
                if (created is AppResult.Success) {
                    channelRepository.switchTo(created.value.chatId)
                    _messages.tryEmit(UiText.Resource(Res.string.app_drive_recreated))
                }
            }
        }
        result
    }

    private suspend fun loadTopics() {
        val known = mutableMapOf<Long, Boolean>()
        for (channel in channels.value) {
            known[channel.chatId] = channelRepository.supportsTopics(channel.chatId)
        }
        _topics.value = known
    }

    fun create(label: String) = run(UiText.Resource(Res.string.channels_creating_drive)) {
        when (val result = channelRepository.create(label)) {
            is AppResult.Success -> {
                _messages.tryEmit(
                    UiText.Resource(Res.string.message_created_drive,
                        result.value.displayName
                    )
                )
                val group = result.value
                val switched = channelRepository.switchTo(group.chatId)
                if (switched is AppResult.Success && group.origin != DriveOrigin.UNCLASSIFIED) {
                    accountRegistry.selectDestination(group.origin, group.chatId)
                }
                switched
            }

            is AppResult.Failure -> result
        }
    }

    fun findExistingForums() = run(
        UiText.Resource(Res.string.channels_loading_existing_groups)
    ) {
        accountRegistry.refresh()
        when (val result = channelRepository.listAvailableForums()) {
            is AppResult.Success -> {
                _availableForums.value = result.value
                result
            }
            is AppResult.Failure -> result
        }
    }

    fun useExistingForum(chatId: Long, origin: DriveOrigin) = run(
        UiText.Resource(Res.string.channels_opening_drive)
    ) {
        val alreadyRegistered = channels.value.any { it.chatId == chatId }
        when (val result = channelRepository.useExistingForum(chatId)) {
            is AppResult.Failure -> result
            is AppResult.Success -> {
                accountRegistry.selectDestination(origin, chatId)
                val switched = channelRepository.switchTo(chatId)
                if (switched is AppResult.Success) {
                    if (origin == DriveOrigin.MOBILE && !alreadyRegistered) {
                        backupRepository.prepareGalleryTopics(chatId)
                    }
                }
                switched
            }
        }
    }

    fun switchTo(chatId: Long) =
        run(UiText.Resource(Res.string.channels_opening_drive)) { channelRepository.switchTo(chatId) }

    fun setOrigin(chatId: Long, origin: DriveOrigin) =
        run(UiText.Resource(Res.string.channels_renaming)) { channelRepository.setOrigin(chatId, origin) }

    fun rename(chatId: Long, label: String) = run(UiText.Resource(Res.string.channels_renaming)) {
        channelRepository.rename(chatId, label)
    }

    fun deleteRemotely(chatId: Long) = run(UiText.Resource(Res.string.channels_deleting)) {
        channelRepository.deleteRemotely(chatId)
    }

    fun fixTopics(chatId: Long) = run(UiText.Resource(Res.string.channels_creating_topics)) {
        when (val result = channelRepository.repairTopics(chatId)) {
            is AppResult.Success -> {
                _messages.tryEmit(
                    UiText.Resource(Res.string.channels_topics_created, result.value)
                )
                result
            }

            is AppResult.Failure -> result
        }
    }

    private fun run(label: UiText, block: suspend () -> AppResult<*>) {
        if (_working.value != null) return
        _working.value = label
        viewModelScope.launch {
            val result = try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppResult.Failure(AppError.Unknown(error.message))
            } finally {
                _working.value = null
            }
            if (result is AppResult.Failure) _messages.tryEmit(result.error.toUiText())
            runCatching { loadTopics() }
        }
    }

    private companion object {
        const val DEFAULT_DRIVE_LABEL = ""
    }
}
