package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.logging.ActivityHistory
import com.drdisagree.teledrive.core.telegram.TelegramAccountRecord
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramMediaSource
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.domain.repository.SyncRepository
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class AccountSyncSource(
    val sourceId: Long,
    val driveId: Long,
    val deviceId: String,
    val cursor: Long? = null
)

data class AccountSyncState(
    val sources: Map<Long, AccountSyncSource> = emptyMap(),
    val destinations: Map<DriveOrigin, Long> = emptyMap(),
    val roots: Map<Pair<Long, DriveOrigin>, Set<String>> = emptyMap(),
    val references: Set<Long> = emptySet(),
    val hiddenReferences: Set<Long> = emptySet()
)

/** Saved Messages is the account-wide source of truth. Each source has one owning installation. */
class AccountSyncRegistry(
    private val telegram: TelegramClient,
    private val settings: SettingsRepository,
    private val index: SyncRepository? = null,
    private val fileDao: FileDao? = null
) {
    private val lock = Mutex()
    private val copying = Mutex()
    private val mutableState = MutableStateFlow(AccountSyncState())
    val state = mutableState.asStateFlow()

    suspend fun clearLocalView() = lock.withLock {
        mutableState.value = AccountSyncState()
    }

    suspend fun refresh(): AccountSyncState = lock.withLock {
        val preferences = devicePreferences()
        var records = telegram.readAccountRecords(MARKER)
        var snapshot = reduce(records)
        for (legacy in legacySources(preferences)) {
            if (legacy.sourceId in snapshot.sources) continue
            val record = telegram.appendAccountRecord(binding(legacy))
            records = records + record
            snapshot = reduce(records)
        }
        if (preferences.telegramSyncSources.isNotEmpty() || preferences.telegramSyncCursors.isNotEmpty()) {
            settings.update {
                it.copy(
                    telegramSyncSources = it.telegramSyncSources - preferences.telegramSyncSources,
                    telegramSyncCursors = it.telegramSyncCursors - preferences.telegramSyncCursors
                )
            }
        }
        snapshot.also { mutableState.value = it }
    }

    suspend fun assign(sourceId: Long, driveId: Long): AccountSyncSource = lock.withLock {
        require(sourceId != driveId)
        val snapshot = read()
        snapshot.sources[sourceId]?.let { return@withLock it }
        require(sourceId !in snapshot.destinations.values)
        val source = AccountSyncSource(sourceId, driveId, devicePreferences().telegramSyncDeviceId)
        val record = telegram.appendAccountRecord(binding(source))
        // Include the confirmed record if Telegram search has not indexed it yet.
        delay(350)
        read(listOf(record)).sources.getValue(sourceId)
    }

    suspend fun synchronize(
        driveId: Long,
        available: List<TelegramMediaSource>,
        files: FileRepository,
        onPage: (String, Int) -> Unit = { _, _ -> },
        onCopied: (Int) -> Unit = {}
    ) = copying.withLock {
        val account = refresh()
        val deviceId = settings.preferences.first().telegramSyncDeviceId
        if (available.any { account.sources[it.chatId]?.let { source ->
                source.driveId == driveId && source.deviceId == deviceId && source.cursor == null
            } == true } && index != null) {
            check(index.indexBackupDrive(driveId).isSuccess) { "Could not read the destination before copying" }
        }
        for (conversation in available) {
            val source = account.sources[conversation.chatId] ?: continue
            if (source.driveId != driveId || source.deviceId != deviceId) continue
            val previous = source.cursor ?: 0L
            var checked = 0
            var copied = 0
            var newest = previous
            var cursor = 0L
            do {
                val page = telegram.fetchDocuments(source.sourceId, cursor, 50)
                checked += page.documents.size
                onPage(conversation.title, page.documents.size)
                val newItems = page.documents.filter { it.messageId > previous }
                val remoteIds = newItems.map { it.uniqueFileId }.filter(String::isNotBlank).distinct()
                val alreadyStored = if (remoteIds.isEmpty()) mutableSetOf<String?>() else
                    fileDao?.byRemoteUniqueIds(remoteIds).orEmpty()
                        .filter { it.chatId == driveId && it.messageId != null && it.trashedAt == null }
                        .mapTo(mutableSetOf()) { it.remoteUniqueId }
                val missing = newItems.filter { it.uniqueFileId.isBlank() || alreadyStored.add(it.uniqueFileId) }
                val added = files.importTelegramMedia(driveId, conversation.title, missing)
                copied += added
                onCopied(added)
                newest = maxOf(newest, newItems.maxOfOrNull { it.messageId } ?: 0L)
                val next = page.nextFromMessageId
                if (next <= previous || next == cursor) break
                cursor = next
            } while (true)
            if (source.cursor == null || newest > previous) checkpoint(source, newest)
            ActivityHistory.add(ActivityHistory.Kind.SYNC, checked, copied)
        }
    }

    private suspend fun checkpoint(source: AccountSyncSource, cursor: Long) = lock.withLock {
        val current = read().sources[source.sourceId] ?: return@withLock
        if (current.deviceId != source.deviceId || current.driveId != source.driveId ||
            cursor <= (current.cursor ?: -1L)
        ) return@withLock
        val record = telegram.appendAccountRecord(
            "$MARKER\nprogress ${source.sourceId} ${source.driveId} ${source.deviceId} $cursor"
        )
        read(listOf(record))
    }

    suspend fun selectDestination(origin: DriveOrigin, chatId: Long): Unit = lock.withLock {
        require(origin != DriveOrigin.UNCLASSIFIED)
        val destinations = read().destinations
        if (destinations[origin] == chatId) return@withLock
        check(destinations.none { (role, selected) -> role != origin && selected == chatId })
        val record = telegram.appendAccountRecord("$MARKER\ndestination ${origin.name} $chatId")
        read(listOf(record))
    }

    suspend fun showInLibrary(chatId: Long, visible: Boolean) = lock.withLock {
        require(chatId != 0L)
        val current = read()
        if (if (visible) chatId !in current.references else chatId !in current.hiddenReferences) {
            val record = telegram.appendAccountRecord("$MARKER\nview $chatId ${if (visible) 1 else 0}")
            read(listOf(record))
            ActivityHistory.add(ActivityHistory.Kind.LIBRARY_CHANGE)
        }
        Unit
    }

    suspend fun registerRoots(chatId: Long, origin: DriveOrigin, ids: Set<String>) = lock.withLock {
        val missing = ids.filter { it.matches(ROOT_ID) && it !in mutableState.value.roots[chatId to origin].orEmpty() }
        if (missing.isEmpty()) return@withLock
        val snapshot = read()
        val records = (missing - snapshot.roots[chatId to origin].orEmpty()).chunked(24).map { group ->
            telegram.appendAccountRecord("$MARKER\nroots ${origin.name} $chatId ${group.joinToString(" ")}")
        }
        if (records.isNotEmpty()) read(records)
        Unit
    }

    private suspend fun read(confirmed: List<TelegramAccountRecord> = emptyList()): AccountSyncState =
        reduce(telegram.readAccountRecords(MARKER) + confirmed).also { mutableState.value = it }

    private suspend fun devicePreferences(): UserPreferences {
        val prefs = settings.preferences.first()
        if (prefs.telegramSyncDeviceId.isNotBlank()) return prefs
        val installation = UUID.randomUUID().toString()
        settings.update {
            if (it.telegramSyncDeviceId.isBlank()) it.copy(telegramSyncDeviceId = installation) else it
        }
        return settings.preferences.first()
    }

    companion object {
        private val ROOT_ID = Regex("[A-Za-z0-9_-]{1,100}")
        internal const val MARKER = "TeleVaultAccountRegistryV1"

        private fun binding(source: AccountSyncSource): String =
            "$MARKER\nsource ${source.sourceId} ${source.driveId} ${source.deviceId} ${source.cursor ?: -1}"

        internal fun reduce(records: List<TelegramAccountRecord>): AccountSyncState {
            val references = mutableSetOf<Long>()
            val hiddenReferences = mutableSetOf<Long>()
            val roots = mutableMapOf<Pair<Long, DriveOrigin>, MutableSet<String>>()
            val sources = mutableMapOf<Long, AccountSyncSource>()
            val destinations = mutableMapOf<DriveOrigin, Long>()
            for (record in records.distinctBy { it.messageId }.sortedBy { it.messageId }) {
                if (!record.text.startsWith("$MARKER\n")) continue
                val parts = record.text.substringAfter('\n').split(' ')
                when (parts.firstOrNull()) {
                    "view" -> {
                        if (parts.size != 3) continue
                        val chat = parts[1].toLongOrNull()?.takeIf { it != 0L } ?: continue
                        when (parts[2]) {
                            "1" -> { references.add(chat); hiddenReferences.remove(chat) }
                            "0" -> { references.remove(chat); hiddenReferences.add(chat) }
                        }
                    }
                    "source", "progress" -> {
                        if (parts.size != 5) continue
                        val id = parts[1].toLongOrNull() ?: continue
                        val drive = parts[2].toLongOrNull() ?: continue
                        val owner = parts[3]
                        if (id == 0L || drive == 0L || id == drive || !owner.matches(DEVICE_ID)) continue
                        val cursor = parts[4].toLongOrNull()?.takeIf { it >= 0L }
                        if (parts[0] == "source") {
                            // The first confirmed assignment wins, including simultaneous assignments.
                            sources.putIfAbsent(id, AccountSyncSource(id, drive, owner, cursor))
                        } else {
                            val existing = sources[id] ?: continue
                            if (owner == existing.deviceId && drive == existing.driveId &&
                                cursor != null && cursor > (existing.cursor ?: -1L)
                            ) sources[id] = existing.copy(cursor = cursor)
                        }
                    }
                    "roots" -> {
                        if (parts.size < 4) continue
                        val role = DriveOrigin.entries.firstOrNull { it.name == parts[1] && it != DriveOrigin.UNCLASSIFIED } ?: continue
                        val chat = parts[2].toLongOrNull() ?: continue
                        roots.getOrPut(chat to role) { mutableSetOf() }.addAll(parts.drop(3).filter(ROOT_ID::matches))
                    }
                    "destination" -> {
                        if (parts.size != 3) continue
                        val origin = DriveOrigin.entries.firstOrNull { it.name == parts[1] }
                        val drive = parts[2].toLongOrNull() ?: continue
                        if (origin != null && origin != DriveOrigin.UNCLASSIFIED && drive != 0L &&
                            destinations.none { (role, selected) -> role != origin && selected == drive }
                        ) {
                            destinations[origin] = drive
                        }
                    }
                }
            }
            return AccountSyncState(sources.toMap(), destinations.toMap(), roots, references.toSet(), hiddenReferences.toSet())
        }

        private fun legacySources(prefs: UserPreferences): List<AccountSyncSource> {
            val configured = prefs.telegramSyncSources.mapNotNull {
                val drive = it.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
                val source = it.substringAfter(':', "").toLongOrNull() ?: return@mapNotNull null
                AccountSyncSource(source, drive, prefs.telegramSyncDeviceId)
            }
            val copied = prefs.telegramSyncCursors.mapNotNull {
                val parts = it.split(':')
                if (parts.size != 3) return@mapNotNull null
                val drive = parts[0].toLongOrNull() ?: return@mapNotNull null
                val source = parts[1].toLongOrNull() ?: return@mapNotNull null
                val cursor = parts[2].toLongOrNull() ?: return@mapNotNull null
                AccountSyncSource(source, drive, prefs.telegramSyncDeviceId, cursor)
            }
            return (copied + configured).sortedByDescending { it.cursor ?: -1L }.distinctBy { it.sourceId }
        }

        private val DEVICE_ID = Regex("[0-9a-f-]{36}")
    }
}
