package com.drdisagree.teledrive.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.drdisagree.teledrive.resources.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.desktop.files.ExplorerMountController
import com.drdisagree.teledrive.desktop.files.MountFailure
import com.drdisagree.teledrive.presentation.platform.LocalUrlOpener
import com.drdisagree.teledrive.desktop.MountPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import java.awt.Desktop
import java.io.File
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
internal fun WindowsExplorerDrive(driveId: Long?) {
    val urlOpener = LocalUrlOpener.current
    val controller = koinInject<ExplorerMountController>()
    val state by controller.state.collectAsStateWithLifecycle()
    var writable by remember(driveId) { mutableStateOf(false) }
    fun freeLetters(): List<String> {
        val used = File.listRoots().map { it.path.first().uppercaseChar() }.toSet()
        return ('D'..'Z').filterNot { it in used }.map { it.toString() }
    }
    var available by remember(state.letter, state.failure) { mutableStateOf(freeLetters()) }
    var letter by remember(available) { mutableStateOf(if (MountPreferences.letter.toString() in available) MountPreferences.letter.toString() else available.firstOrNull().orEmpty()) }
    var choosing by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var openFailed by remember { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.ready) {
            Text(stringResource(Res.string.explorer_mounted, state.letter.toString()), style = MaterialTheme.typography.titleMedium)
        }
        if (state.ready && state.writable && driveId != state.driveId) {
            Text(stringResource(Res.string.explorer_write_paused))
        }
        if (state.letter == null) {
            TextButton(onClick = { showOptions = !showOptions }) {
                Text(stringResource(Res.string.explorer_options, letter))
            }
            if (showOptions) {
                Box {
                    TextButton(onClick = { available = freeLetters(); choosing = true }) {
                        Text(if (letter.isEmpty()) stringResource(Res.string.no_drive_letters)
                            else stringResource(Res.string.explorer_drive_letter) + " · " + letter + ":")
                    }
                    DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                        available.forEach { candidate ->
                            DropdownMenuItem(text = { Text(candidate + ":") }, onClick = { letter = candidate; MountPreferences.letter = candidate.single(); choosing = false })
                        }
                    }
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Switch(checked = writable, onCheckedChange = { writable = it })
                    Text(stringResource(Res.string.explorer_drive_writable))
                }
                var automatic by remember { mutableStateOf(MountPreferences.automatic) }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(checked = automatic, onCheckedChange = { automatic = it; MountPreferences.automatic = it })
                    Text(stringResource(Res.string.auto_mount_pc))
                }
                if (MountPreferences.launcher != null) {
                    val scope = rememberCoroutineScope()
                    var startup by remember { mutableStateOf<Boolean?>(null) }
                    LaunchedEffect(Unit) { startup = withContext(Dispatchers.IO) { MountPreferences.startsWithWindows() } }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Switch(checked = startup == true, enabled = startup != null, onCheckedChange = { enabled ->
                            startup = null
                            scope.launch {
                                startup = withContext(Dispatchers.IO) {
                                    MountPreferences.setStartup(enabled)
                                    MountPreferences.startsWithWindows()
                                }
                            }
                        })
                        Text(stringResource(Res.string.start_with_windows))
                    }
                }
                if (writable) Text(stringResource(Res.string.explorer_drive_write_help))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.letter == null) {
                Button(
                    enabled = driveId != null && letter.length == 1,
                    onClick = {
                        val id = driveId ?: return@Button
                        openFailed = false
                        controller.mount(id, letter.single(), writable)
                    }
                ) { Text(stringResource(Res.string.explorer_drive_mount)) }
            } else {
                TextButton(onClick = controller::unmount) {
                    Text(stringResource(Res.string.explorer_drive_unmount))
                }
                Button(enabled = state.ready, onClick = {
                    val root = File("${state.letter}:\\")
                    openFailed = runCatching { Desktop.getDesktop().open(root) }.isFailure
                }) { Text(stringResource(Res.string.explorer_drive_open)) }
            }
        }
        if (state.letter != null && !state.ready) Text(stringResource(Res.string.explorer_drive_wait))
        val error = when (state.failure) {
            MountFailure.RCLONE_MISSING -> Res.string.explorer_drive_missing_rclone
            MountFailure.WINFSP_MISSING -> Res.string.explorer_drive_missing_winfsp
            MountFailure.LETTER_IN_USE -> Res.string.explorer_drive_letter_used
            MountFailure.START_FAILED -> Res.string.explorer_drive_failed
            null -> if (openFailed) Res.string.explorer_drive_failed else null
        }
        if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
        if (state.ready) {
            var showCache by remember { mutableStateOf(false) }
            TextButton(onClick = { showCache = !showCache }) { Text(stringResource(Res.string.preview_cache_label)) }
            if (showCache) {
                var bytes by remember { mutableStateOf(controller.previewBytes()) }
                Text(stringResource(Res.string.preview_cache_used, bytes / 1024))
                TextButton(onClick = { controller.clearPreviews(); bytes = controller.previewBytes() }) {
                    Text(stringResource(Res.string.clear_preview_cache))
                }
            }
        }
        if (state.native) Text(stringResource(Res.string.native_mode_hint))
        if (state.native || state.failure == MountFailure.WINFSP_MISSING) {
            TextButton(onClick = {
                val installer = System.getProperty("compose.application.resources.dir")?.let { File(it, "winfsp/winfsp.msi") }
                if (installer?.isFile == true) runCatching { Desktop.getDesktop().open(installer) }
                    .onFailure { urlOpener.open("https://winfsp.dev/rel/") }
                else urlOpener.open("https://winfsp.dev/rel/")
            }) {
                Text(stringResource(Res.string.explorer_drive_get_winfsp))
            }
        }
    }
}
