package com.drdisagree.teledrive.presentation.settings

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.koinInject
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.data.repository.AccountSyncRegistry
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.resources.*
import com.drdisagree.teledrive.presentation.platform.LocalPlatformScreens
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TextButton
import com.drdisagree.teledrive.resources.connections_title
import com.drdisagree.teledrive.resources.more_options_label
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.drdisagree.teledrive.presentation.components.liftedTopAppBarColors
import com.drdisagree.teledrive.presentation.components.rememberToolbarLift
import com.drdisagree.teledrive.presentation.navigation.LocalBottomBarInset
import com.drdisagree.teledrive.presentation.platform.LocalPlatformCapabilities
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.common_back
import com.drdisagree.teledrive.resources.settings
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: (() -> Unit)?,
    onLibrary: () -> Unit,
    onOpenSection: (SettingsSectionType) -> Unit
) {
    val scrollState = rememberScrollState()
    val lifted by rememberToolbarLift(scrollState)

    Scaffold(
        topBar = {
            TopAppBar(
                colors = liftedTopAppBarColors(lifted),
                title = { Text(stringResource(Res.string.connections_title)) },
                navigationIcon = {
                    onBack?.let {
                        IconButton(onClick = it) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(Res.string.common_back)
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .verticalScroll(scrollState)
        ) {
            Spacer(Modifier.height(8.dp))
            val capabilities = LocalPlatformCapabilities.current
            val platform = LocalPlatformScreens.current
            val auth = koinInject<com.drdisagree.teledrive.domain.repository.TelegramAuthRepository>()
            val authState by auth.authState.collectAsStateWithLifecycle()
            var accountName by remember(authState) { mutableStateOf("") }
            LaunchedEffect(authState) {
                if (authState == com.drdisagree.teledrive.core.telegram.TelegramAuthState.Ready) {
                    val result = auth.getCurrentUser()
                    if (result is com.drdisagree.teledrive.core.common.AppResult.Success) {
                        accountName = result.value.username?.takeIf { it.isNotBlank() }?.let { "@$it" }
                            ?: listOf(result.value.firstName, result.value.lastName).filter { it.isNotBlank() }.joinToString(" ")
                    }
                }
            }
            if (accountName.isNotBlank()) Text(accountName, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleMedium)
            val registry = koinInject<AccountSyncRegistry>()
            val account by registry.state.collectAsStateWithLifecycle()
            val channelRepo = koinInject<ChannelRepository>()
            val drives by remember(channelRepo) { channelRepo.observeChannels() }.collectAsStateWithLifecycle(emptyList())
            val role = if (platform.supportsComputerBackup) DriveOrigin.COMPUTER else DriveOrigin.MOBILE
            val destination = drives.find { it.chatId == account.destinations[role] }
            val hiddenSections = buildSet {
                if (!platform.supportsExplorerDrive) add(SettingsSectionType.EXPLORER_DRIVE)
                if (!platform.supportsComputerBackup) add(SettingsSectionType.PC_BACKUP)
                if (!capabilities.supportsAutoBackup) add(SettingsSectionType.BACKUP)
                if (!capabilities.requiresPermissions) add(SettingsSectionType.PERMISSIONS)
            }
            var more by rememberSaveable { mutableStateOf(false) }
            val connections = listOf(SettingsSectionType.PC_BACKUP, SettingsSectionType.BACKUP,
                SettingsSectionType.TELEGRAM_SOURCES, SettingsSectionType.EXPLORER_DRIVE, SettingsSectionType.CONNECT_DESKTOP)
            SettingsGroup {
                connections.filterNot { it in hiddenSections }.forEach { section ->
                    add {
                        val summary = when {
                            section in listOf(SettingsSectionType.PC_BACKUP, SettingsSectionType.BACKUP) && destination != null ->
                                stringResource(Res.string.backup_route, destination.displayName)
                            section == SettingsSectionType.TELEGRAM_SOURCES ->
                                stringResource(Res.string.copy_sources_count, account.sources.size)
                            else -> stringResource(section.subtitleRes)
                        }
                        SectionRow(section = section, summary = summary, onClick = { onOpenSection(section) })
                    }
                }
            }
            TextButton(onClick = onLibrary) { Text(stringResource(Res.string.library_links_count, account.references.size)) }
            TextButton(onClick = { more = !more }) { Text(stringResource(Res.string.more_options_label)) }
            if (more) SettingsGroup {
                SettingsSectionType.entries.filterNot { it in hiddenSections || it in connections }.forEach { section ->
                    add { SectionRow(section = section, onClick = { onOpenSection(section) }) }
                }
            }
            Spacer(
                Modifier.height(
                    24.dp + padding.calculateBottomPadding() + LocalBottomBarInset.current
                )
            )
        }
    }
}

@Composable
private fun SectionRow(section: SettingsSectionType, summary: String = stringResource(section.subtitleRes), onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = section.icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(section.titleRes), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
