package com.drdisagree.teledrive.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramMediaSource
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
internal fun TelegramSourcesSection(driveId: Long?, encrypted: Boolean) {
    val telegram = koinInject<TelegramClient>()
    val files = koinInject<FileRepository>()
    val scope = rememberCoroutineScope()
    var sources by remember(driveId) { mutableStateOf(emptyList<TelegramMediaSource>()) }
    val settings = koinInject<SettingsRepository>()
    val preferences by settings.preferences.collectAsStateWithLifecycle(UserPreferences())
    val selected = driveId?.let { preferences.sourceIds(it) }.orEmpty()
    val automatic = driveId?.toString() in preferences.telegramSyncAutomaticDrives
    var busy by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.telegram_sources_description))
        if (encrypted) Text(stringResource(Res.string.telegram_sources_encryption))
        TextButton(
            enabled = !busy && driveId != null && !encrypted,
            onClick = {
                busy = true
                failed = false
                imported = null
                scope.launch {
                    try {
                        sources = telegram.listMediaSources().filterNot { it.chatId == driveId }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        busy = false
                    }
                }
            }
        ) { Text(stringResource(Res.string.telegram_sources_load)) }

        if (driveId != null && selected.isNotEmpty()) {
            ListItem(
                headlineContent = { Text(stringResource(Res.string.telegram_sources_automatic)) },
                supportingContent = { Text(stringResource(Res.string.telegram_sources_automatic_help)) },
                trailingContent = {
                    Switch(
                        checked = automatic,
                        enabled = !busy && !encrypted,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                settings.update {
                                    val key = driveId.toString()
                                    it.copy(telegramSyncAutomaticDrives = if (enabled) {
                                        it.telegramSyncAutomaticDrives + key
                                    } else {
                                        it.telegramSyncAutomaticDrives - key
                                    })
                                }
                            }
                        }
                    )
                }
            )
        }
        if (sources.any { it.chatId in selected }) {
            Button(
                enabled = !busy && !encrypted,
                onClick = {
                    busy = true
                    failed = false
                    imported = 0
                    scope.launch {
                        try {
                            val id = requireNotNull(driveId)
                            syncTelegramSources(id, sources.filter { it.chatId in selected }, telegram, files, settings) { count ->
                                imported = (imported ?: 0) + count
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            busy = false
                        }
                    }
                }
            ) { Text(stringResource(Res.string.telegram_sources_sync_now)) }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        imported?.let { Text(stringResource(Res.string.telegram_sources_imported, it)) }
        if (failed) Text(stringResource(Res.string.telegram_sources_failed))
    }
    for (source in sources) {
        key(source.chatId) {
            ListItem(
                headlineContent = {
                    Text(if (source.isSavedMessages) stringResource(Res.string.telegram_sources_saved) else source.title)
                },
                leadingContent = {
                    Checkbox(
                        checked = source.chatId in selected,
                        enabled = !busy && !encrypted,
                        onCheckedChange = { checked ->
                            if (driveId != null) scope.launch {
                                settings.update {
                                    val key = "$driveId:${source.chatId}"
                                    it.copy(telegramSyncSources = if (checked) {
                                        it.telegramSyncSources + key
                                    } else {
                                        it.telegramSyncSources - key
                                    })
                                }
                            }
                        }
                    )
                }
            )
        }
    }
}
