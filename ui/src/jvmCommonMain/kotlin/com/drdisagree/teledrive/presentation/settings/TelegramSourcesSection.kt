package com.drdisagree.teledrive.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramMediaSource
import com.drdisagree.teledrive.data.repository.AccountSyncRegistry
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
internal fun TelegramSourcesSection(driveId: Long?, encrypted: Boolean) {
    val telegram = koinInject<TelegramClient>()
    val files = koinInject<FileRepository>()
    val registry = koinInject<AccountSyncRegistry>()
    val channels = koinInject<ChannelRepository>()
    val settings = koinInject<SettingsRepository>()
    val scope = rememberCoroutineScope()
    val account by registry.state.collectAsStateWithLifecycle()
    val drives by channels.observeChannels().collectAsStateWithLifecycle(emptyList())
    val prefs by settings.preferences.collectAsStateWithLifecycle(UserPreferences())
    var sources by remember { mutableStateOf(emptyList<TelegramMediaSource>()) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }

    var currentConversation by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(0) }
    val onPage: (String, Int) -> Unit = { title, count ->
        currentConversation = title
        checked += count
    }

    suspend fun load() {
        registry.refresh()
        sources = telegram.listMediaSources()
        loaded = true
    }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        imported = null
        currentConversation = ""
        checked = 0
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                loaded = false
                failed = true
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(driveId) {
        run { load() }
        while (true) {
            delay(60_000)
            if (loaded && !busy) {
                try {
                    registry.refresh()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    loaded = false
                    failed = true
                }
            }
        }
    }

    val known = sources.associateBy { it.chatId }
    val driveNames = drives.associate { it.chatId to it.displayName }
    val excluded = driveNames.keys + account.destinations.values + listOfNotNull(driveId)
    val offered = if (loaded) sources.filter { it.chatId !in account.sources && it.chatId !in excluded } else emptyList()
    val ownsSources = account.sources.values.any { it.driveId == driveId && it.deviceId == prefs.telegramSyncDeviceId }
    val automatic = driveId?.toString() in prefs.telegramSyncAutomaticDrives

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.telegram_sources_account_description))
        if (encrypted) Text(stringResource(Res.string.telegram_sources_encryption))
        TextButton(enabled = !busy, onClick = { run { load() } }) {
            Text(stringResource(Res.string.telegram_sources_load))
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text(stringResource(Res.string.telegram_sources_failed), color = MaterialTheme.colorScheme.error)
        if (currentConversation.isNotEmpty()) Text(stringResource(Res.string.sync_checked_count, currentConversation, checked))
        imported?.let { Text(stringResource(Res.string.telegram_sources_imported, it)) }

        Text(stringResource(Res.string.telegram_sources_already), style = MaterialTheme.typography.titleMedium)
        if (loaded && account.sources.isEmpty()) Text(stringResource(Res.string.telegram_sources_none_configured))
        for (source in account.sources.values) {
            val chat = known[source.sourceId]
            val own = source.deviceId == prefs.telegramSyncDeviceId
            val destination = driveNames[source.driveId] ?: stringResource(Res.string.telegram_sources_other_drive)
            ListItem(
                headlineContent = {
                    Text(chat?.let { sourceTitle(it) }
                        ?: stringResource(Res.string.telegram_sources_unknown, source.sourceId.toString()))
                },
                supportingContent = {
                    Text(stringResource(
                        when {
                            !own && source.cursor != null -> Res.string.telegram_sources_synced_elsewhere
                            !own -> Res.string.telegram_sources_another_device
                            source.cursor != null -> Res.string.telegram_sources_already_copied
                            else -> Res.string.telegram_sources_pending
                        }, destination
                    ))
                }
            )
        }

        if (loaded && ownsSources && driveId != null && !encrypted) {
            ListItem(
                headlineContent = { Text(stringResource(Res.string.telegram_sources_automatic)) },
                supportingContent = { Text(stringResource(Res.string.telegram_sources_automatic_help)) },
                trailingContent = {
                    Switch(checked = automatic, enabled = !busy, onCheckedChange = { enabled ->
                        scope.launch {
                            settings.update {
                                val id = driveId.toString()
                                it.copy(telegramSyncAutomaticDrives = if (enabled) {
                                    it.telegramSyncAutomaticDrives + id
                                } else {
                                    it.telegramSyncAutomaticDrives - id
                                })
                            }
                        }
                    })
                }
            )
            Button(enabled = !busy, onClick = { run {
                imported = 0
                registry.synchronize(driveId, sources, files, onPage) { imported = (imported ?: 0) + it }
            } }) {
                Text(stringResource(Res.string.telegram_sources_new_files))
            }
        }

        Text(stringResource(Res.string.telegram_sources_available), style = MaterialTheme.typography.titleMedium)
        if (loaded && offered.isEmpty()) Text(stringResource(Res.string.telegram_sources_none_available))
        if (offered.isNotEmpty()) {
            var search by remember { mutableStateOf("") }
            var chosen by remember(driveId) { mutableStateOf(emptySet<Long>()) }
            val selected = offered.filter { it.chatId in chosen }
            OutlinedTextField(value = search, onValueChange = { search = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(Res.string.conversation_search)) })
            Row {
                TextButton(enabled = !busy, onClick = {
                    chosen = offered.filter { it.isSavedMessages || it.isOwnedChannel }.map { it.chatId }.toSet()
                }) { Text(stringResource(Res.string.only_mine)) }
                TextButton(enabled = !busy && selected.isNotEmpty(), onClick = { chosen = emptySet() }) {
                    Text(stringResource(Res.string.clear_selection_label))
                }
            }
            if (selected.isNotEmpty()) {
                val first = selected.first()
                Text(stringResource(Res.string.copy_path_preview, driveNames[driveId].orEmpty(), sourceTitle(first)))
            }
            Button(enabled = !busy && selected.isNotEmpty() && driveId != null && !encrypted, onClick = {
                run {
                    val id = requireNotNull(driveId)
                    for (source in selected) registry.assign(source.chatId, id)
                    imported = 0
                    registry.synchronize(id, selected, files, onPage) { imported = (imported ?: 0) + it }
                    chosen = emptySet()
                }
            }) { Text(stringResource(Res.string.copy_selected_count, selected.size)) }
            val savedTitle = stringResource(Res.string.telegram_sources_saved)
            val visible = offered.filter { (if (it.isSavedMessages) savedTitle else it.title).contains(search.trim(), true) }
            if (visible.isEmpty()) Text(stringResource(Res.string.no_search_chats))
            for (source in visible) {
                ListItem(headlineContent = { Text(sourceTitle(source)) }, trailingContent = {
                    Checkbox(checked = source.chatId in chosen, enabled = !busy && driveId != null && !encrypted,
                        onCheckedChange = { chosen = if (it) chosen + source.chatId else chosen - source.chatId })
                })
            }
        }
    }
}

@Composable
private fun sourceTitle(source: TelegramMediaSource): String =
    if (source.isSavedMessages) stringResource(Res.string.telegram_sources_saved) else source.title
