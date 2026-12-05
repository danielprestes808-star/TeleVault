package com.drdisagree.teledrive.presentation.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramMediaSource
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

internal fun UserPreferences.sourceIds(driveId: Long): Set<Long> = telegramSyncSources
    .mapNotNull { row -> row.takeIf { it.startsWith("$driveId:") }?.substringAfter(':')?.toLongOrNull() }
    .toSet()

internal suspend fun syncTelegramSources(
    driveId: Long,
    sources: List<TelegramMediaSource>,
    telegram: TelegramClient,
    files: FileRepository,
    settings: SettingsRepository,
    onCopied: (Int) -> Unit = {}
) {
    for (source in sources) {
        val key = "$driveId:${source.chatId}:"
        val previous = settings.preferences.first().telegramSyncCursors
            .firstOrNull { it.startsWith(key) }?.removePrefix(key)?.toLongOrNull() ?: 0L
        var newest = previous
        var cursor = 0L
        do {
            val page = telegram.fetchDocuments(source.chatId, cursor, 50)
            val newItems = page.documents.filter { it.messageId > previous }
            onCopied(files.importTelegramMedia(driveId, source.title, newItems))
            newest = maxOf(newest, newItems.maxOfOrNull { it.messageId } ?: 0L)
            val next = page.nextFromMessageId
            if (next <= previous || next == cursor) break
            cursor = next
        } while (true)
        if (newest > previous) settings.update {
            val entries = it.telegramSyncCursors
            val current = entries.firstOrNull { row -> row.startsWith(key) }
                ?.removePrefix(key)?.toLongOrNull() ?: 0L
            if (it.storageChatId != driveId || newest <= current) it
            else it.copy(telegramSyncCursors = entries.filterNot { row -> row.startsWith(key) }.toSet() + "$key$newest")
        }
    }
}

@Composable
internal fun TelegramSourceSync() {
    val settings = koinInject<SettingsRepository>()
    val telegram = koinInject<TelegramClient>()
    val files = koinInject<FileRepository>()
    val prefs by settings.preferences.collectAsStateWithLifecycle(UserPreferences())
    val auth by telegram.authState.collectAsStateWithLifecycle()
    val driveId = prefs.storageChatId
    val enabled = driveId != null && driveId.toString() in prefs.telegramSyncAutomaticDrives &&
        !prefs.encryptFiles && auth == TelegramAuthState.Ready
    val ids = driveId?.let { prefs.sourceIds(it) }.orEmpty()
    LaunchedEffect(enabled, driveId, ids) {
        if (!enabled || driveId == null || ids.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(15 * 60 * 1000L)
            try {
                val sources = telegram.listMediaSources().filter { it.chatId in ids && it.chatId != driveId }
                syncTelegramSources(driveId, sources, telegram, files, settings)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                SafeLog.w("TelegramSourceSync", "Automatic Telegram sync interrupted", error)
            }
        }
    }
}
