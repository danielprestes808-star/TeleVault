package com.drdisagree.teledrive.data.repository

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AccountDriveIndexTest {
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
