package com.drdisagree.teledrive.presentation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.drdisagree.teledrive.presentation.platform.LocalReleaseInstaller
import com.drdisagree.teledrive.resources.about_update_install
import com.drdisagree.teledrive.resources.about_update_installing
import com.drdisagree.teledrive.resources.about_update_install_failed
import com.drdisagree.teledrive.resources.about_update_open_release
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.dp
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.about_update_download
import com.drdisagree.teledrive.resources.about_update_from
import com.drdisagree.teledrive.resources.about_update_later
import com.drdisagree.teledrive.resources.about_update_title
import com.drdisagree.teledrive.core.update.AppRelease
import com.drdisagree.teledrive.presentation.common.MarkdownText

@Composable
fun UpdateDialog(
    release: AppRelease,
    currentVersion: String,
    onOpenUrl: (String) -> Unit,
    onDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val installer = LocalReleaseInstaller.current?.takeIf { release.sha256 != null }
    val scope = rememberCoroutineScope()
    var installing by remember(release.version) { mutableStateOf(false) }
    var failed by remember(release.version) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!installing) onDismiss() },
        title = { Text(stringResource(Res.string.about_update_title, release.version)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(
                        Res.string.about_update_from,
                        currentVersion,
                        release.version
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (installing) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator()
                    Text(stringResource(Res.string.about_update_installing))
                }
                if (failed) {
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(Res.string.about_update_install_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { onOpenUrl(release.pageUrl) }) {
                        Text(stringResource(Res.string.about_update_open_release))
                    }
                }
                if (release.notes.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    MarkdownText(
                        text = release.notes,
                        onOpenUrl = onOpenUrl
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !installing,
                onClick = {
                    if (installer == null) {
                        onDownload()
                    } else {
                        failed = false
                        installing = true
                        scope.launch {
                            try {
                                installer.install(release)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                failed = true
                            } finally {
                                installing = false
                            }
                        }
                    }
                },
                shapes = ButtonDefaults.shapes()
            ) {
                Text(stringResource(if (installer == null) Res.string.about_update_download else Res.string.about_update_install))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, enabled = !installing, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.about_update_later))
            }
        }
    )
}
