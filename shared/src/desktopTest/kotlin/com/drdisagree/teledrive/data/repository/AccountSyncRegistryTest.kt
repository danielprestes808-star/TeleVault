package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.telegram.TelegramAccountRecord
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.testing.unused
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountSyncRegistryTest {
    @Test
    fun `library references use last selection without assigning backup ownership`() {
        val state = AccountSyncRegistry.reduce(listOf(record(4, "view -22 1"), record(3, "view -10 0"),
            record(1, "view -10 1"), record(2, "view -22 0"), record(5, "view -22 invalid")))
        assertEquals(setOf(-22L), state.references)
        assertEquals(setOf(-10L), state.hiddenReferences)
        assertEquals(emptyMap<Long, AccountSyncSource>(), state.sources)
    }

    @Test
    fun `one conversation has one owner regardless of download order`() {
        val pc = "11111111-1111-1111-1111-111111111111"
        val phone = "22222222-2222-2222-2222-222222222222"
        val state = AccountSyncRegistry.reduce(listOf(
            record(5, "progress 16 -20 $phone 99"),
            record(3, "source 16 -20 $phone -1"),
            record(4, "progress 16 -10 $pc 40"),
            record(2, "source 16 -10 $pc 30"),
            record(6, "progress 16 -10 $pc 25")
        ))

        assertEquals(AccountSyncSource(16, -10, pc, 40), state.sources.getValue(16))
    }

    @Test
    fun `phone and PC selections are shared and cannot occupy the same group`() {
        val state = AccountSyncRegistry.reduce(listOf(
            record(1, "destination MOBILE -10"),
            record(2, "destination COMPUTER -10"),
            record(3, "destination COMPUTER -20"),
            record(4, "destination MOBILE -30")
        ))

        assertEquals(mapOf(DriveOrigin.MOBILE to -30L, DriveOrigin.COMPUTER to -20L), state.destinations)
    }

    @Test
    fun `other installations see migrated sources and cannot assign them again`() = runBlocking {
        val history = mutableListOf<TelegramAccountRecord>()
        val telegram = object : TelegramClient by unused() {
            override suspend fun readAccountRecords(marker: String) = history.toList()
            override suspend fun appendAccountRecord(text: String): TelegramAccountRecord =
                TelegramAccountRecord(history.size + 1L, text).also { history.add(it) }
        }
        val pc = AccountSyncRegistry(telegram, FakeSettings(UserPreferences(
            telegramSyncCursors = setOf("-10:16:31")
        )))
        val phone = AccountSyncRegistry(telegram, FakeSettings(UserPreferences()))
        val migrated = pc.refresh().sources.getValue(16)
        assertEquals(31L, migrated.cursor)
        assertEquals(migrated, phone.refresh().sources.getValue(16))
        assertEquals(migrated, phone.assign(sourceId = 16, driveId = -20))
        assertEquals(1, history.size)
    }

    private fun record(id: Long, entry: String) =
        TelegramAccountRecord(id, "${AccountSyncRegistry.MARKER}\n$entry")
}
