package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.telegram.ForumTopic
import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.FolderEntity
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.FileCategory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ForumTopicFolderSyncTest {

    private val harness = SyncHarness()
    private val database = harness.database
    private val telegram = harness.telegram

    @Test
    fun `same named topics share one folder after repeated indexing`() = runBlocking {
        telegram.forum = true
        telegram.forumTopics = listOf(ForumTopic(TEST_CHAT, 42, "Galeria"), ForumTopic(TEST_CHAT, 55, "Galeria"))
        telegram.documents = listOf(document(21, "").copy(topicId = 42), document(22, "").copy(topicId = 55))
        val sync = harness.newSync()
        repeat(2) { assertEquals(true, sync.indexBackupDrive(TEST_CHAT).isSuccess) }
        val folder = database.folderDao().allFolders(TEST_CHAT).single { it.name == "Galeria" }
        assertEquals(2, database.fileDao().filesInFolder(folder.id, TEST_CHAT).size)
    }

    @After
    fun tearDown() = harness.close()

    @Test
    fun `existing Telegram topics become folders before their media is indexed`() = runBlocking {
        telegram.forum = true
        telegram.forumTopics = listOf(ForumTopic(TEST_CHAT, 42, "Projects"))
        telegram.documents = listOf(document(20, "").copy(topicId = 42))
        database.fileDao().upsert(
            FileEntity(
                id = "existing-file",
                folderId = null,
                name = "file-20",
                sizeBytes = 4_000_000,
                mimeType = "application/octet-stream",
                category = FileCategory.OTHER,
                localPath = null,
                contentHash = null,
                chatId = TEST_CHAT,
                messageId = 20,
                remoteFileId = "remote-20",
                remoteUniqueId = "unique-20",
                backupState = BackupState.BACKED_UP,
                createdAt = 1_000,
                modifiedAt = 1_000,
                addedAt = 1_000
            )
        )

        harness.newSync().syncOnStart()

        val folder = database.folderDao().byTopic(TEST_CHAT, 42)
        assertNotNull(folder)
        assertEquals("Projects", folder!!.name)
        assertEquals(folder.id, database.fileDao().byId("existing-file")?.folderId)
    }

    @Test
    fun `a topic adopts an existing matching app folder`() = runBlocking {
        telegram.forum = true
        telegram.forumTopics = listOf(ForumTopic(TEST_CHAT, 73, "Receipts"))
        database.folderDao().upsert(
            FolderEntity(
                id = "receipts",
                chatId = TEST_CHAT,
                parentId = null,
                name = "Receipts",
                createdAt = 1_000,
                modifiedAt = 1_000
            )
        )
        telegram.documents = listOf(document(21, "").copy(topicId = 73))

        harness.newSync().fullResync()

        assertEquals("receipts", database.folderDao().byTopic(TEST_CHAT, 73)?.id)
        assertEquals("receipts", database.fileDao().filesWithRemote().single().folderId)
        assertEquals(1, database.folderDao().childrenOf(null, TEST_CHAT).size)
    }
}
