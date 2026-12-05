package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.files.NoteStore
import com.drdisagree.teledrive.core.telegram.RemoteDocument
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.testing.unused
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TelegramMediaImportTest {
    @Test
    fun `copies a source message once into the drive forum topic`() = runBlocking {
        SyncHarness().use { harness ->
            harness.telegram.forum = true
            val copied = mutableListOf<RemoteDocument>()
            val telegram = object : TelegramClient by harness.telegram {
                override suspend fun copyMediaMessage(
                    source: RemoteDocument,
                    chatId: Long,
                    caption: String,
                    topicId: Int?
                ): RemoteDocument = source.copy(
                    chatId = chatId,
                    messageId = 100L,
                    caption = caption,
                    topicId = topicId
                ).also { copied.add(it) }
            }
            val repository = FileRepositoryImpl(
                fileDao = harness.database.fileDao(),
                folderDao = harness.database.folderDao(),
                publishScheduler = harness.scheduler,
                localCopyDeleter = unused(),
                telegramClient = telegram,
                manifestCodec = harness.codec,
                folderPathResolver = harness.folderPaths,
                activeChannel = harness.activeChannel,
                noteStore = NoteStore(harness.storagePaths),
                streamCrypto = StreamCrypto(),
                wrappedKeyRepository = unused(),
                settingsRepository = harness.settings,
                fileImporter = unused(),
                mediaMetadataExtractor = unused()
            )
            val photo = document(5, "").copy(chatId = TEST_CHAT + 1, mimeType = "image/jpeg")
            assertEquals(1, repository.importTelegramMedia(TEST_CHAT, "Fotos pessoais", listOf(photo)))
            assertEquals(0, repository.importTelegramMedia(TEST_CHAT, "Fotos pessoais", listOf(photo)))

            val folders = harness.database.folderDao()
            val root = folders.childrenOf(null, TEST_CHAT).single()
            assertEquals("Telegram", root.name)
            assertEquals(harness.telegram.forumTopics.single().topicId, copied.single().topicId)
            assertEquals(root.topicId, copied.single().topicId)
            val source = folders.childrenOf(root.id, TEST_CHAT).single()
            val category = folders.childrenOf(source.id, TEST_CHAT).single()
            assertEquals("Fotos pessoais", source.name)
            assertEquals("Fotos", category.name)
            val file = harness.database.fileDao().filesWithRemote().single()
            assertEquals(category.id, file.folderId)
            assertEquals(100L, file.messageId)
        }
    }
}
