package com.drdisagree.teledrive.presentation.platform

import androidx.compose.runtime.staticCompositionLocalOf
import com.drdisagree.teledrive.core.update.AppRelease

fun interface ReleaseInstaller {
    suspend fun install(release: AppRelease)
}

val LocalReleaseInstaller = staticCompositionLocalOf<ReleaseInstaller?> { null }
