package com.drdisagree.teledrive.desktop.ui

import androidx.compose.runtime.Composable
import com.drdisagree.teledrive.presentation.platform.PlatformScreens

object DesktopPlatformScreens : PlatformScreens {

    override val supportsComputerBackup = true

    override val supportsExplorerDrive: Boolean =
        System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    @Composable
    override fun ExplorerDrive(driveId: Long?) {
        if (supportsExplorerDrive) {
            WindowsExplorerDrive(driveId)
        }
    }

    @Composable
    override fun Preview(onBack: () -> Unit, onEditNote: (String, String) -> Unit) {
        DesktopPreviewScreen(onBack = onBack)
    }
}
