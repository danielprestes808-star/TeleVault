package com.drdisagree.teledrive.presentation.channels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.ExistingForum
import com.drdisagree.teledrive.presentation.common.CollectSnackbarMessages
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.common.add
import com.drdisagree.teledrive.presentation.common.resolve
import com.drdisagree.teledrive.presentation.components.BlockingProgressDialog
import com.drdisagree.teledrive.presentation.components.ChannelAvatar
import com.drdisagree.teledrive.presentation.components.CollectionShortcuts
import com.drdisagree.teledrive.presentation.components.EmptyState
import com.drdisagree.teledrive.presentation.components.keyboardCollection
import com.drdisagree.teledrive.presentation.components.keyboardCollectionItem
import com.drdisagree.teledrive.presentation.components.liftedTopAppBarColors
import com.drdisagree.teledrive.presentation.components.rememberKeyboardCollection
import com.drdisagree.teledrive.presentation.components.rememberToolbarLift
import com.drdisagree.teledrive.presentation.platform.LocalPlatformScreens
import com.drdisagree.teledrive.resources.pc_backup_create_group
import com.drdisagree.teledrive.resources.pc_backup_new_group_description
import com.drdisagree.teledrive.resources.pc_backup_default_name
import com.drdisagree.teledrive.resources.account_storage_mark_mobile
import com.drdisagree.teledrive.resources.account_storage_mark_pc
import com.drdisagree.teledrive.resources.channels_selected_mobile
import com.drdisagree.teledrive.resources.channels_selected_pc
import com.drdisagree.teledrive.resources.channels_registered
import com.drdisagree.teledrive.resources.account_storage_mobile
import com.drdisagree.teledrive.resources.account_storage_pc
import com.drdisagree.teledrive.resources.channels_account_destinations
import com.drdisagree.teledrive.resources.channels_destination_missing
import com.drdisagree.teledrive.resources.channels_pick_for_mobile
import com.drdisagree.teledrive.resources.channels_pick_for_pc
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.channels_channel_container
import com.drdisagree.teledrive.resources.channels_encrypted_files
import com.drdisagree.teledrive.resources.channels_create_one_teledrive_store
import com.drdisagree.teledrive.resources.channels_creates_private_channel_account
import com.drdisagree.teledrive.resources.channels_delete_confirm_hint
import com.drdisagree.teledrive.resources.channels_delete_message
import com.drdisagree.teledrive.resources.channels_delete_telegram
import com.drdisagree.teledrive.resources.channels_delete_group_telegram
import com.drdisagree.teledrive.resources.channels_delete_group_message
import com.drdisagree.teledrive.resources.channels_delete_title
import com.drdisagree.teledrive.resources.channels_drive_actions
import com.drdisagree.teledrive.resources.channels_drive_name
import com.drdisagree.teledrive.resources.channels_look_drives
import com.drdisagree.teledrive.resources.channels_new_drive
import com.drdisagree.teledrive.resources.channels_use_existing_group
import com.drdisagree.teledrive.resources.channels_existing_group_summary
import com.drdisagree.teledrive.resources.channels_existing_group_no_results
import com.drdisagree.teledrive.resources.channels_imported_group_label
import com.drdisagree.teledrive.resources.channels_no_drives_yet
import com.drdisagree.teledrive.resources.channels_topics_fix
import com.drdisagree.teledrive.resources.channels_topics_off
import com.drdisagree.teledrive.resources.channels_topics_on
import com.drdisagree.teledrive.resources.channels_open_drive
import com.drdisagree.teledrive.resources.channels_rename_drive
import com.drdisagree.teledrive.resources.channels_renames_channel_telegram_well
import com.drdisagree.teledrive.resources.common_back
import com.drdisagree.teledrive.resources.common_cancel
import com.drdisagree.teledrive.resources.common_create
import com.drdisagree.teledrive.resources.common_delete_forever
import com.drdisagree.teledrive.resources.common_rename
import com.drdisagree.teledrive.resources.common_storage_channels
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChannelsScreen(
    onBack: () -> Unit,
    viewModel: ChannelsViewModel = koinViewModel()
) {
    val pc = LocalPlatformScreens.current.supportsComputerBackup
    val channels by viewModel.channels.collectAsStateWithLifecycle()
    val account by viewModel.accountState.collectAsStateWithLifecycle()
    val origin = if (pc) DriveOrigin.COMPUTER else DriveOrigin.MOBILE
    val destinations = inferredDestinations(channels, account.destinations)
    val topics by viewModel.topics.collectAsStateWithLifecycle()
    val availableForums by viewModel.availableForums.collectAsStateWithLifecycle()
    val working by viewModel.working.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showCreate by remember { mutableStateOf(false) }
    var showDriveOptions by remember { mutableStateOf(false) }
    var showForumPicker by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DriveChannel?>(null) }
    var deleteTarget by remember { mutableStateOf<DriveChannel?>(null) }

    CollectSnackbarMessages(viewModel.messages, snackbarHostState)

    working?.let { BlockingProgressDialog(message = it.resolve()) }

    if (showCreate) {
        ChannelNameDialog(
            title = stringResource(if (pc) Res.string.pc_backup_create_group else Res.string.channels_new_drive),
            description = stringResource(
                if (pc) Res.string.pc_backup_new_group_description
                else Res.string.channels_creates_private_channel_account
            ),
            initialValue = if (pc) stringResource(Res.string.pc_backup_default_name) else "",
            confirmLabel = stringResource(Res.string.common_create),
            onConfirm = { label ->
                showCreate = false
                viewModel.create(label)
            },
            onDismiss = { showCreate = false }
        )
    }

    if (showForumPicker) {
        ExistingForumPickerDialog(
            forums = availableForums,
            origin = origin,
            destinations = destinations,
            onSelect = { chatId ->
                showForumPicker = false
                viewModel.useExistingForum(chatId, origin)
            },
            onDismiss = { showForumPicker = false }
        )
    }

    renameTarget?.let { channel ->
        ChannelNameDialog(
            title = stringResource(Res.string.channels_rename_drive),
            description = stringResource(Res.string.channels_renames_channel_telegram_well),
            confirmLabel = stringResource(Res.string.common_rename),
            initialValue = channel.label,
            onConfirm = { label ->
                renameTarget = null
                viewModel.rename(channel.chatId, label)
            },
            onDismiss = { renameTarget = null }
        )
    }

    deleteTarget?.let { channel ->
        DeleteChannelDialog(
            channel = channel,
            onConfirm = {
                deleteTarget = null
                viewModel.deleteRemotely(channel.chatId)
            },
            onDismiss = { deleteTarget = null }
        )
    }

    val listState = rememberLazyListState()
    val lifted by rememberToolbarLift(listState)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = liftedTopAppBarColors(lifted),
                title = { Text(stringResource(Res.string.common_storage_channels)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(Res.string.common_back)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(Res.string.channels_look_drives)
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            Box {
                ExtendedFloatingActionButton(
                    onClick = { showDriveOptions = true },
                    icon = {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = stringResource(Res.string.channels_new_drive)
                        )
                    },
                    text = { Text(stringResource(Res.string.channels_new_drive)) }
                )
                DropdownMenu(
                    expanded = showDriveOptions,
                    onDismissRequest = { showDriveOptions = false }
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(stringResource(if (pc) Res.string.pc_backup_create_group else Res.string.channels_new_drive))
                        },
                        onClick = {
                            showDriveOptions = false
                            showCreate = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.channels_use_existing_group)) },
                        onClick = {
                            showDriveOptions = false
                            showForumPicker = true
                            viewModel.findExistingForums()
                        }
                    )
                }
            }
        }
    ) { padding ->
        if (channels.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.CloudQueue,
                title = stringResource(Res.string.channels_no_drives_yet),
                description = stringResource(Res.string.channels_create_one_teledrive_store),
                modifier = Modifier.padding(padding)
            )
            return@Scaffold
        }

        val keyboard = rememberKeyboardCollection(listState)
        val shortcuts = CollectionShortcuts(
            onDelete = { index ->
                if (channels.size > 1) channels.getOrNull(index)?.let { deleteTarget = it }
            },
            onRename = { index -> channels.getOrNull(index)?.let { renameTarget = it } },
            onBack = onBack
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .keyboardCollection(keyboard, channels.size, shortcuts),
            contentPadding = padding.add(horizontal = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "account-backup-destinations") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(Res.string.channels_account_destinations),
                        style = MaterialTheme.typography.titleMedium
                    )
                    for (role in listOf(DriveOrigin.MOBILE, DriveOrigin.COMPUTER)) {
                        val group = channels.firstOrNull { it.chatId == destinations[role] }
                        Text(
                            stringResource(
                                if (role == DriveOrigin.MOBILE) Res.string.account_storage_mobile
                                else Res.string.account_storage_pc
                            ) + " · " + (group?.displayName ?: stringResource(Res.string.channels_destination_missing)),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    if (pc) {
                        Button(onClick = { showCreate = true }) {
                            Text(stringResource(Res.string.pc_backup_create_group))
                        }
                    }
                    OutlinedButton(onClick = {
                        showForumPicker = true
                        viewModel.findExistingForums()
                    }) {
                        Text(stringResource(
                            if (pc) Res.string.channels_pick_for_pc else Res.string.channels_pick_for_mobile
                        ))
                    }
                }
            }
            itemsIndexed(channels, key = { _, it -> it.chatId }) { index, channel ->
                ChannelRow(
                    channel = channel,
                    selectedFor = destinations.filterValues { it == channel.chatId }.keys,
                    topicsEnabled = topics[channel.chatId],
                    onFixTopics = { viewModel.fixTopics(channel.chatId) },
                    onOpen = { viewModel.switchTo(channel.chatId) },
                    onRename = { renameTarget = channel },
                    onSetOrigin = { viewModel.setOrigin(channel.chatId, it) },
                    onDelete = { deleteTarget = channel },
                    canDelete = channels.size > 1 || channel.isImported,
                    canEdit = true,
                    actionsFocusable = keyboard.current == index,
                    modifier = Modifier
                        .keyboardCollectionItem(keyboard, index)
                        .animateItem(
                        fadeInSpec = tween(ROW_FADE_MS),
                        fadeOutSpec = tween(ROW_FADE_MS),
                        placementSpec = spring(
                            stiffness = Spring.StiffnessMediumLow,
                            visibilityThreshold = IntOffset.VisibilityThreshold
                        )
                    )
                )
            }
        }
    }
}

@Composable
private fun ChannelRow(
    channel: DriveChannel,
    selectedFor: Set<DriveOrigin>,
    topicsEnabled: Boolean?,
    onFixTopics: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onSetOrigin: (DriveOrigin) -> Unit,
    onDelete: () -> Unit,
    canDelete: Boolean,
    canEdit: Boolean,
    actionsFocusable: Boolean,
    modifier: Modifier = Modifier
) {
    var showMenu by remember { mutableStateOf(false) }
    val container by animateColorAsState(
        targetValue = if (channel.isActive) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = tween(CONTAINER_FADE_MS),
        label = stringResource(Res.string.channels_channel_container)
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(container)
            .clickable(enabled = !channel.isActive, role = Role.Button, onClick = onOpen)
            .focusable(enabled = channel.isActive)
            .semantics { selected = channel.isActive }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        ChannelAvatar(channel = channel)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp)
        ) {
            Text(
                text = channel.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            for (role in selectedFor) {
                Text(
                    stringResource(
                        if (role == DriveOrigin.MOBILE) Res.string.channels_selected_mobile
                        else Res.string.channels_selected_pc
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = channelSubtitle(
                    channel,
                    encrypted = channel.lockedFiles.takeIf { it > 0 && channel.fileCount == 0 }
                        ?.let { pluralStringResource(Res.plurals.channels_encrypted_files, it, it) },
                    importedLabel = channel.isImported.takeIf { it }
                        ?.let { stringResource(Res.string.channels_imported_group_label) }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (topicsEnabled != null) {
                Text(
                    text = stringResource(
                        if (topicsEnabled) Res.string.channels_topics_on
                        else Res.string.channels_topics_off
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (topicsEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (topicsEnabled == false) {
                    TextButton(
                        onClick = onFixTopics,
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = stringResource(Res.string.channels_topics_fix),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = channel.isActive,
            enter = scaleIn() + fadeIn(),
            exit = scaleOut() + fadeOut()
        ) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = stringResource(Res.string.channels_open_drive),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(end = 4.dp)
            )
        }
        Box {
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier.focusProperties { canFocus = actionsFocusable }
            ) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = stringResource(Res.string.channels_drive_actions)
                )
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.common_rename)) },
                    leadingIcon = {
                        Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null)
                    },
                    enabled = canEdit,
                    onClick = {
                        showMenu = false
                        onRename()
                    }
                )
                if (channel.origin != DriveOrigin.MOBILE) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.account_storage_mark_mobile)) },
                        onClick = { showMenu = false; onSetOrigin(DriveOrigin.MOBILE) }
                    )
                }
                if (channel.origin != DriveOrigin.COMPUTER) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.account_storage_mark_pc)) },
                        onClick = { showMenu = false; onSetOrigin(DriveOrigin.COMPUTER) }
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (channel.isImported) Res.string.channels_delete_group_telegram
                                else Res.string.channels_delete_telegram
                            )
                        )
                    },
                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                    enabled = canDelete,
                    onClick = {
                        showMenu = false
                        onDelete()
                    }
                )
            }
        }
    }
}

private fun channelSubtitle(
    channel: DriveChannel,
    encrypted: String?,
    importedLabel: String?
): String = buildString {
    val count = if (channel.isIndexed) channel.fileCount else channel.remoteFileCount
    if (encrypted != null) {
        append(encrypted)
    } else {
        append(if (count == 1) "1 file" else "$count files")
        if (channel.isIndexed) {
            append(" · ")
            append(Formatters.bytes(channel.storedBytes))
        } else {
            append(" · opens on first use")
        }
    }
    if (channel.backupFolders.isNotEmpty()) {
        append(" · ")
        append(
            if (channel.backupFolders.size == 1) {
                "1 backup folder"
            } else {
                "${channel.backupFolders.size} backup folders"
            }
        )
    }
    if (importedLabel != null) {
        append(" · ")
        append(importedLabel)
    }
}

@Composable
private fun ExistingForumPickerDialog(
    forums: List<ExistingForum>,
    origin: DriveOrigin,
    destinations: Map<DriveOrigin, Long>,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(
            if (origin == DriveOrigin.COMPUTER) Res.string.channels_pick_for_pc else Res.string.channels_pick_for_mobile
        )) },
        text = {
            Column {
                Text(
                    stringResource(Res.string.channels_existing_group_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                if (forums.isEmpty()) {
                    Text(
                        stringResource(Res.string.channels_existing_group_no_results),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        itemsIndexed(forums, key = { _, forum -> forum.chatId }) { _, forum ->
                            val selectedFor = destinations.filterValues { it == forum.chatId }.keys
                            TextButton(
                                onClick = { onSelect(forum.chatId) },
                                enabled = selectedFor.none { it != origin },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        DriveOrigin.visibleTitle(forum.title),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        stringResource(
                                            when {
                                                DriveOrigin.MOBILE in selectedFor -> Res.string.channels_selected_mobile
                                                DriveOrigin.COMPUTER in selectedFor -> Res.string.channels_selected_pc
                                                forum.registered -> Res.string.channels_registered
                                                else -> Res.string.channels_imported_group_label
                                            }
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.common_cancel))
            }
        }
    )
}

/**
 * Deleting destroys every file in the drive, so the name has to be typed; a tap is too easy by
 * accident.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeleteChannelDialog(
    channel: DriveChannel,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var typed by remember { mutableStateOf("") }
    val matches = typed.trim().equals(channel.displayName, ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.channels_delete_title, channel.displayName)) },
        text = {
            Column {
                Text(
                    text = if (channel.isImported) {
                        stringResource(
                            Res.string.channels_delete_group_message,
                            channel.displayName
                        )
                    } else {
                        stringResource(
                            Res.string.channels_delete_message,
                            channel.fileCount,
                            Formatters.bytes(channel.storedBytes)
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = {
                        Text(
                            stringResource(
                                Res.string.channels_delete_confirm_hint,
                                channel.displayName
                            )
                        )
                    },
                    singleLine = true,
                    isError = typed.isNotEmpty() && !matches,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                shapes = ButtonDefaults.shapes(),
                enabled = matches,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) { Text(stringResource(Res.string.common_delete_forever)) }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shapes = ButtonDefaults.shapes()
            ) { Text(stringResource(Res.string.common_cancel)) }
        }
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChannelNameDialog(
    title: String,
    description: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    initialValue: String = ""
) {
    var label by remember { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(Res.string.channels_drive_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(label.trim()) },
                shapes = ButtonDefaults.shapes(),
                enabled = label.isNotBlank()
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shapes = ButtonDefaults.shapes()
            ) { Text(stringResource(Res.string.common_cancel)) }
        }
    )
}

private const val ROW_FADE_MS = 180
private const val CONTAINER_FADE_MS = 220
