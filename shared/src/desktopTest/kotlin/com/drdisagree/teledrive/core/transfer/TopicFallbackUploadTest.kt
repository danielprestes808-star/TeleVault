package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.dispatchers.DispatcherProvider
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.FileImporter
import com.drdisagree.teledrive.core.files.PlainLocalFileAccess
import com.drdisagree.teledrive.core.media.MediaPart
import com.drdisagree.teledrive.core.media.ThumbnailStore
import com.drdisagree.teledrive.core.telegram.RemoteDocument
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramException
import com.drdisagree.teledrive.core.telegram.TelegramUploadEvent
import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.FolderEntity
import com.drdisagree.teledrive.data.local.entity.TransferEntity
import com.drdisagree.teledrive.data.remote.telegram.ManifestCodec
import com.drdisagree.teledrive.data.repository.ActiveChannel
import com.drdisagree.teledrive.data.repository.FakeSettings
import com.drdisagree.teledrive.data.repository.FolderPathResolver
import com.drdisagree.teledrive.data.repository.SyncHarness
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferType
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.testing.unused
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A topic Telegram no longer accepts used to fail every upload in that folder; the folder now falls
 * back to the chat's general topic and keeps working.
 */
class TopicFallbackUploadTest {

    private val harness = SyncHarness()
    private val database = harness.database
    private val workDir: File = Files.createTempDirectory("topic-fallback").toFile()
    private val source = File(workDir, "clip.mp4").apply { writeBytes(ByteArray(4096) { 9 }) }
    private val attemptedTopics = mutableListOf<Int?>()

    @After
    fun tearDown() {
        harness.close()
        workDir.deleteRecursively()
    }

    @Test
    fun `an upload refused by its topic lands in the general topic`() = runBlocking {
        database.folderDao().upsert(
            FolderEntity(
                id = "folder",
                chatId = 1,
                parentId = null,
                name = "Camera",
                topicId = 99,
                createdAt = 1,
                modifiedAt = 1
            )
        )
        database.fileDao().upsert(
            FileEntity(
                id = "f1",
                folderId = "folder",
                name = "clip.mp4",
                sizeBytes = source.length(),
                mimeType = "video/mp4",
                category = FileCategory.OTHER,
                localPath = source.absolutePath,
                contentHash = null,
                chatId = 1,
                messageId = null,
                remoteFileId = null,
                remoteUniqueId = null,
                backupState = BackupState.QUEUED,
                createdAt = 1,
                modifiedAt = 1,
                addedAt = 1
            )
        )
        database.transferDao().upsert(
            TransferEntity(
                id = "t1",
                type = TransferType.BACKUP,
                fileId = "f1",
                displayName = "clip.mp4",
                localPath = null,
                chatId = 1,
                messageId = null,
                remoteFileId = null,
                sizeBytes = source.length(),
                state = TransferState.RUNNING,
                createdAt = 1,
                updatedAt = 1
            )
        )

        val outcome = executor().execute(database.transferDao().byId("t1")!!)

        assertEquals(TransferOutcome.Completed, outcome)
        assertEquals(listOf<Int?>(99, null), attemptedTopics)
        assertNull(database.folderDao().byId("folder")?.topicId)
        assertEquals(77L, database.fileDao().byId("f1")?.messageId)
        assertEquals(TransferState.COMPLETED, database.transferDao().byId("t1")!!.state)
    }

    private fun executor(): TransferExecutor {
        val settings = FakeSettings(UserPreferences(storageChatId = 1))
        val codec = ManifestCodec(StreamCrypto(), unused())
        val telegram = object : TelegramClient by unused() {
            override fun uploadDocument(
                chatId: Long,
                localPath: String,
                fileName: String,
                mimeType: String,
                caption: String,
                thumbnailPath: String?,
                topicId: Int?
            ): Flow<TelegramUploadEvent> {
                attemptedTopics += topicId
                if (topicId != null) throw TelegramException(400, "TOPIC_CLOSED")
                return flowOf(
                    TelegramUploadEvent.Completed(
                        RemoteDocument(
                            chatId = chatId,
                            messageId = 77L,
                            remoteFileId = "remote-77",
                            uniqueFileId = "unique-77",
                            fileName = fileName,
                            mimeType = mimeType,
                            sizeBytes = source.length(),
                            caption = caption,
                            dateSeconds = 1
                        )
                    )
                )
            }
        }
        val thumbnails = object : ThumbnailStore {
            override suspend fun thumbnailBytes(fileId: String): ByteArray? = null
            override suspend fun uploadThumbnailFile(fileId: String): File? = null
            override suspend fun storeFromDecrypted(fileId: String, plain: File) = Unit
            override suspend fun storeFromStream(
                fileId: String,
                parts: List<MediaPart>,
                encrypted: Boolean
            ) = Unit
        }
        val paths = object : AppStoragePaths by unused() {
            override val filesDir: File = workDir
            override val cacheDir: File = workDir
        }
        val dispatchers = object : DispatcherProvider {
            override val main = Dispatchers.Unconfined
            override val io = Dispatchers.IO
            override val default = Dispatchers.Default
        }
        val icons = ApkIconUploader(unused(), unused(), StreamCrypto(), unused(), unused())
        return TransferExecutor(
            messages = namedErrorMessages(),
            storagePaths = paths,
            telegramClient = telegram,
            transferDao = database.transferDao(),
            fileDao = database.fileDao(),
            backupDao = database.backupDao(),
            manifestCodec = codec,
            folderPathResolver = FolderPathResolver(
                database.folderDao(),
                ActiveChannel(settings),
                database.folderTombstoneDao()
            ),
            thumbnailStore = thumbnails,
            streamCrypto = StreamCrypto(),
            wrappedKeyRepository = unused(),
            downloadWriter = unused(),
            fileImporter = object : FileImporter by unused() {
                override fun isStaged(path: String): Boolean = false
            },
            settingsRepository = settings,
            filePartDao = database.filePartDao(),
            partUploader = PartUploader(
                paths, telegram, database.filePartDao(), codec, StreamCrypto(), unused(),
                thumbnails, dispatchers, icons
            ),
            partDownloader = PartDownloader(
                telegram, database.filePartDao(), StreamCrypto(), unused(), dispatchers
            ),
            apkIconUploader = icons,
            localCopyDeleter = unused(),
            localFileAccess = PlainLocalFileAccess,
            uploadVerifier = UploadVerifier(telegram, StreamCrypto(), unused())
        )
    }
}
