package com.drdisagree.teledrive.presentation.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

interface PlatformScreens {

    val supportsExplorerDrive: Boolean get() = false

    @Composable
    fun ExplorerDrive(driveId: Long?) = Unit

    @Composable
    fun Preview(onBack: () -> Unit, onEditNote: (String, String) -> Unit)
}

val LocalPlatformScreens = staticCompositionLocalOf<PlatformScreens> {
    error("PlatformScreens is not provided")
}
