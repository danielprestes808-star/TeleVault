package com.drdisagree.teledrive.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
    var letter by remember { mutableStateOf("T") }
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
                OutlinedTextField(
                    value = letter,
                    onValueChange = { letter = it.uppercase().filter { character -> character in 'D'..'Z' }.takeLast(1) },
                    label = { Text(stringResource(Res.string.explorer_drive_letter)) },
                    singleLine = true
                )
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Switch(checked = writable, onCheckedChange = { writable = it })
                    Text(stringResource(Res.string.explorer_drive_writable))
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
        if (state.failure == MountFailure.WINFSP_MISSING) {
            TextButton(onClick = { urlOpener.open("https://winfsp.dev/rel/") }) {
                Text(stringResource(Res.string.explorer_drive_get_winfsp))
            }
        }
    }
}
