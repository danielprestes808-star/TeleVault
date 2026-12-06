package com.drdisagree.teledrive.presentation.files

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.presentation.channels.inferredDestinations
import com.drdisagree.teledrive.presentation.home.HomeViewModel
import com.drdisagree.teledrive.presentation.common.load
import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.resources.*
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun StorageBrowser(onTelegram: () -> Unit, onGallery: () -> Unit, onOpen: (String?) -> Unit, viewModel: HomeViewModel = koinViewModel()) {
    val drives by viewModel.accountDrives.collectAsStateWithLifecycle()
    val account by viewModel.accountState.collectAsStateWithLifecycle()
    val busy by viewModel.findingDrives.collectAsStateWithLifecycle()
    val roles = inferredDestinations(drives, account.destinations)
    fun origin(chat: DriveChannel) =
        roles.entries.firstOrNull { it.value == chat.chatId }?.key ?: chat.origin
    var chosen by rememberSaveable { mutableStateOf<DriveOrigin?>(null) }
    val current = chosen ?: drives.firstOrNull { it.isActive }?.let(::origin) ?: DriveOrigin.MOBILE
    val groups = drives.filter { origin(it) == current || account.roots[it.chatId to current].orEmpty().isNotEmpty() }.sortedBy { it.displayName.lowercase() }
    val checking by viewModel.checkingCopies.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        while (true) {
            viewModel.refreshAccountDrives(reportError = true)
            kotlinx.coroutines.delay(15 * 60 * 1000L)
        }
    }
    LaunchedEffect(viewModel) { viewModel.messages.collect { snackbar.showSnackbar(it.load()) } }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(Res.string.nav_files), style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onGallery) { Text(stringResource(Res.string.nav_gallery)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((role, label) in listOf(DriveOrigin.MOBILE to Res.string.storage_phone,
                        DriveOrigin.COMPUTER to Res.string.storage_pc, DriveOrigin.UNCLASSIFIED to Res.string.storage_other)) {
                        if (role != DriveOrigin.UNCLASSIFIED || drives.any { origin(it) == role }) {
                            FilterChip(selected = current == role, onClick = { chosen = role },
                                label = { Text(stringResource(label)) })
                        }
                    }
                }
                TextButton(onClick = onTelegram) { Text(stringResource(Res.string.telegram_library)) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!busy && groups.isEmpty()) item { Text(stringResource(Res.string.account_storage_no_device_drives)) }
            items(groups, key = { it.chatId }) { drive ->
                val folders by remember(drive.chatId) { viewModel.rootFolders(drive.chatId) }
                    .collectAsStateWithLifecycle(emptyList())
                val own = account.roots[drive.chatId to current].orEmpty()
                val known = account.roots.filterKeys { it.first == drive.chatId }.values.flatten().toSet()
                val other = account.roots.filterKeys { it.first == drive.chatId && it.second != current }.values.flatten().toSet()
                var expanded by rememberSaveable(drive.chatId, current) { mutableStateOf(false) }
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(drive.displayName, style = MaterialTheme.typography.titleMedium)
                        for (row in folders.filter { it.folder.id in own && it.folder.id !in other }) {
                            TextButton(enabled = !busy, onClick = {
                                viewModel.openAccountDrive(drive.chatId) { onOpen(row.folder.id) }
                            }) { Text(row.folder.name) }
                        }
                        TextButton(enabled = checking == null && !busy, onClick = { viewModel.checkCopies(drive.chatId) }) {
                            Text(stringResource(if (checking == drive.chatId) Res.string.storage_checking_copies
                                else Res.string.storage_check_copies))
                        }
                        if (origin(drive) == current) {
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(stringResource(Res.string.storage_other_content))
                            }
                            if (expanded) {
                                TextButton(enabled = checking == null && !busy,
                                    onClick = { viewModel.checkCopies(drive.chatId, saveIndex = true) }) {
                                    Text(stringResource(Res.string.save_group_index))
                                }
                                for (row in folders.filter { it.folder.id !in known || it.folder.id in own && it.folder.id in other }) {
                                    TextButton(enabled = !busy, onClick = {
                                        viewModel.openAccountDrive(drive.chatId) { onOpen(row.folder.id) }
                                    }) { Text(row.folder.name) }
                                }
                                TextButton(enabled = !busy, onClick = {
                                    viewModel.openAccountDrive(drive.chatId) { onOpen(null) }
                                }) { Text(stringResource(Res.string.storage_open_group)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
