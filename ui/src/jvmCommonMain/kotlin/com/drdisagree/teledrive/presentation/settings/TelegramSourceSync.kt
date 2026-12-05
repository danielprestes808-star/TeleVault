package com.drdisagree.teledrive.presentation.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.repository.AccountSyncRegistry
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.presentation.platform.LocalPlatformScreens
import kotlinx.coroutines.flow.first
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

@Composable
internal fun TelegramSourceSync() {
    val settings = koinInject<SettingsRepository>()
    val telegram = koinInject<TelegramClient>()
    val files = koinInject<FileRepository>()
    val localChannels = koinInject<com.drdisagree.teledrive.data.local.dao.StorageChannelDao>()
    val registry = koinInject<AccountSyncRegistry>()
    val channels = koinInject<ChannelRepository>()
    val origin = if (LocalPlatformScreens.current.supportsComputerBackup) DriveOrigin.COMPUTER
        else DriveOrigin.MOBILE
    val prefs by settings.preferences.collectAsStateWithLifecycle(UserPreferences())
    val auth by telegram.authState.collectAsStateWithLifecycle()
    val driveId = prefs.storageChatId
    val automatic = driveId?.toString() in prefs.telegramSyncAutomaticDrives
    LaunchedEffect(auth, driveId, automatic, prefs.encryptFiles) {
        if (auth != TelegramAuthState.Ready) {
            registry.clearLocalView()
            return@LaunchedEffect
        }
        try {
            val account = registry.refresh()
            if (origin !in account.destinations) {
                val known = channels.observeChannels().first().filter { it.chatId !in account.destinations.values }
                val previous = if (origin == DriveOrigin.MOBILE) localChannels.phoneBackupDrives() else emptyList()
                val candidate = known.firstOrNull { it.isActive && it.chatId in previous }
                    ?: known.singleOrNull { it.chatId in previous }
                    ?: known.firstOrNull { it.isActive && (it.origin == origin ||
                        it.origin == DriveOrigin.UNCLASSIFIED && (it.isImported || origin == DriveOrigin.MOBILE)) }
                if (candidate != null) registry.selectDestination(origin, candidate.chatId)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            SafeLog.w("TelegramSourceSync", "Could not read the account sync registry", error)
        }
        if (driveId == null || !automatic || prefs.encryptFiles) return@LaunchedEffect
        while (true) {
            delay(15 * 60 * 1000L)
            try {
                registry.synchronize(driveId, telegram.listMediaSources(), files)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                SafeLog.w("TelegramSourceSync", "Automatic Telegram sync interrupted", error)
            }
        }
    }
}
