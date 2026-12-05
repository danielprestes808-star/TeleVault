package com.drdisagree.teledrive.presentation.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.ui.draw.clip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.presentation.components.FileThumbnail
import kotlinx.coroutines.flow.Flow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.presentation.channels.inferredDestinations
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AccountStorageDashboard(
    state: HomeUiState,
    drives: List<DriveChannel>,
    selected: Map<DriveOrigin, Long>,
    busy: Boolean,
    onRefresh: () -> Unit,
    previewFor: (Long) -> Flow<BackupCardPreview>,
    onOpenMedia: (Long, String) -> Unit,
    onOpenDrive: (Long) -> Unit,
    onTransfers: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val destinations = inferredDestinations(drives, selected)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 1120.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().background(
                    Brush.horizontalGradient(listOf(colors.secondaryContainer, colors.surfaceContainerHighest)),
                    RoundedCornerShape(24.dp)
                ).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Filled.Storage, contentDescription = null, tint = colors.onSecondaryContainer)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(Res.string.account_storage_title), style = MaterialTheme.typography.headlineSmall)
                        state.activeChannel?.let {
                            Text(stringResource(Res.string.account_storage_active, it.displayName))
                        }
                    }
                    IconButton(enabled = !busy, onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(Res.string.account_storage_refresh))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StorageMetric(state.totalFiles.toString(), stringResource(Res.string.account_storage_files))
                    StorageMetric(Formatters.bytes(state.remoteBytes), stringResource(Res.string.account_storage_remote))
                    TextButton(onClick = onTransfers) {
                        Text(stringResource(Res.string.home_active_transfers, state.activeTransferCount))
                    }
                }
            }

            if (!busy && drives.isEmpty()) {
                Text(stringResource(Res.string.account_storage_empty), style = MaterialTheme.typography.bodyMedium)
            }
            DriveOrigin.entries.forEach { origin ->
                val chosen = destinations[origin]
                val matches = drives.filter { drive ->
                    val role = destinations.entries.firstOrNull { it.value == drive.chatId }?.key
                    (role ?: drive.origin) == origin
                }.sortedWith(compareByDescending<DriveChannel> { it.chatId == chosen }.thenBy { it.displayName.lowercase() })
                if (matches.isNotEmpty() || origin != DriveOrigin.UNCLASSIFIED) {
                    val (label, icon) = when (origin) {
                        DriveOrigin.MOBILE -> Res.string.account_storage_mobile to Icons.Filled.PhoneAndroid
                        DriveOrigin.COMPUTER -> Res.string.account_storage_pc to Icons.Filled.Computer
                        DriveOrigin.UNCLASSIFIED -> Res.string.account_storage_other to Icons.Filled.Storage
                    }
                    DriveGroup(stringResource(label), icon, matches, chosen, busy, previewFor, onOpenMedia, onOpenDrive)
                }
            }
        }
    }
}

@Composable
private fun StorageMetric(value: String, label: String) {
    Column(
        Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun DriveGroup(
    title: String,
    icon: ImageVector,
    drives: List<DriveChannel>,
    selectedId: Long?,
    busy: Boolean,
    previewFor: (Long) -> Flow<BackupCardPreview>,
    onOpenMedia: (Long, String) -> Unit,
    onOpenDrive: (Long) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        if (drives.isEmpty() && !busy) {
            Text(
                stringResource(Res.string.account_storage_no_device_drives),
                modifier = Modifier.padding(start = 32.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        drives.forEach { drive ->
            val preview by remember(drive.chatId, previewFor) { previewFor(drive.chatId) }
                .collectAsStateWithLifecycle(BackupCardPreview())
            Card(
                onClick = { onOpenDrive(drive.chatId) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (drive.isActive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else MaterialTheme.colorScheme.surfaceContainer)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(drive.displayName, style = MaterialTheme.typography.titleSmall)
                        if (drive.chatId == selectedId) {
                            Text(
                                stringResource(Res.string.account_storage_selected_destination),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            if (drive.isIndexed) stringResource(Res.string.account_storage_drive_stats,
                                drive.fileCount, Formatters.bytes(drive.storedBytes))
                            else stringResource(Res.string.account_storage_open_to_index),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    TextButton(enabled = !busy, onClick = { onOpenMedia(drive.chatId, "$title · ${drive.displayName}") }) {
                        Text(stringResource(Res.string.backup_media_action))
                    }
                }
                if (preview.media.isNotEmpty() || preview.lastBackup != null) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (preview.media.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                preview.media.forEach { file ->
                                    key(file.id) {
                                        FileThumbnail(file, Modifier.size(56.dp).clip(MaterialTheme.shapes.small))
                                    }
                                }
                            }
                        }
                        preview.lastBackup?.let { date ->
                            Text(stringResource(Res.string.backup_card_last, Formatters.dateTime(date)),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
