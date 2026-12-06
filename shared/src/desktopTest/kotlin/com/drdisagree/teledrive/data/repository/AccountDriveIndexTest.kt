package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.data.local.entity.BackupRecordEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AccountDriveIndexTest {
    @Test
    fun `root origin follows recorded source and group even with nested folders`() = runBlocking {
        SyncHarness().use { h ->
            h.telegram.documents = listOf(document(1, h.caption(manifest("mobile", "one.jpg", folderPath = "Photos/Camera"))),
                document(2, h.caption(manifest("desktop", "two.jpg", folderPath = "Pictures/Camera"))))
            assertTrue(h.newSync().indexBackupDrive(TEST_CHAT).isSuccess)
            suspend fun record(id: String, path: String, file: String, group: Long) {
                h.database.backupDao().upsertRecord(BackupRecordEntity(id, path, file, 1, 1, null, 1, group))
            }
            record("a", "/storage/emulated/0/Camera/one.jpg", "mobile", TEST_CHAT)
            record("b", "C:/Users/Test/Pictures/two.jpg", "desktop", TEST_CHAT)
            record("c", "/storage/emulated/0/two.jpg", "desktop", TEST_CHAT + 1)
            val roots = h.database.folderDao().childrenOf(null, TEST_CHAT).associateBy { it.name }
            val evidence = h.database.storageChannelDao().backupRootEvidence(TEST_CHAT).associate { it.rootId to it.origin }
            assertEquals(mapOf(roots.getValue("Photos").id to "MOBILE", roots.getValue("Pictures").id to "COMPUTER"), evidence)
        }
    }

    @Test
    fun `index another backup and trash only confirmed extra copies`() = runBlocking {
        SyncHarness().use { harness ->
            val phone = TEST_CHAT + 1
            fun file(message: Long, id: String, hash: String) = document(message,
                harness.caption(manifest(id, "same.jpg", folderPath = "Phone/DCIM")
                    .copy(contentHash = hash))).copy(chatId = phone)
            harness.telegram.documents = listOf(
                file(1, "original", "a".repeat(64)), file(2, "copy", "a".repeat(64)),
                file(3, "different", "b".repeat(64)), document(4, "").copy(chatId = phone)
            )
            val sync = harness.newSync()
            repeat(2) { assertTrue(sync.indexBackupDrive(phone).isSuccess) }
            val files = harness.database.fileDao()
            assertEquals(TEST_CHAT, harness.activeChannel.id())
            assertNull(files.byId("original")!!.trashedAt)
            assertNotNull(files.byId("copy")!!.trashedAt)
            assertNull(files.byId("different")!!.trashedAt)
            assertEquals(phone, files.byId("original")!!.chatId)
            assertNotNull(files.byId("original")!!.folderId)
            assertTrue(harness.telegram.deletedMessages.isEmpty())
        }
    }
}
