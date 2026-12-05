package com.drdisagree.teledrive.presentation.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.presentation.platform.LocalFolderPicker
import com.drdisagree.teledrive.presentation.platform.PickResult
import com.drdisagree.teledrive.resources.*
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
internal fun PcBackupSection(driveId: Long?, viewModel: SettingsViewModel, onOpenChannels: () -> Unit) {
    val channels = koinInject<ChannelRepository>()
    val picker = LocalFolderPicker.current
    val folders by viewModel.backupFolders.collectAsStateWithLifecycle()
    var groupName by remember(driveId) { mutableStateOf<String?>(null) }
    var forum by remember(driveId) { mutableStateOf(false) }

    LaunchedEffect(driveId) {
        if (driveId != null) {
            groupName = channels.observeChannels().first().firstOrNull { it.chatId == driveId }?.displayName
            forum = channels.supportsTopics(driveId)
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(stringResource(Res.string.pc_backup_instructions))
        groupName?.let { Text(stringResource(Res.string.pc_backup_destination, it)) }
        OutlinedButton(onClick = onOpenChannels) { Text(stringResource(Res.string.pc_backup_choose_group)) }
        if (!forum) {
            Text(stringResource(Res.string.pc_backup_requires_topics))
        } else {
            for (folder in folders.sorted()) {
                ListItem(
                    headlineContent = { Text(folder) },
                    trailingContent = {
                        TextButton(onClick = { viewModel.removeBackupFolder(folder) }) {
                            Text(stringResource(Res.string.pc_backup_remove_folder))
                        }
                    }
                )
            }
            OutlinedButton(onClick = { picker.pick { result ->
                if (result is PickResult.Picked) viewModel.addBackupFolder(result.path)
            } }) {
                Text(stringResource(Res.string.settings_add_another_folder))
            }
            Button(enabled = folders.isNotEmpty() && driveId != null, onClick = {
                driveId?.let(viewModel::startComputerBackup)
            }) {
                Text(stringResource(Res.string.settings_manual_backup_title))
            }
        }
    }
}
