package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.dispatchers.DispatcherProvider
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.Hashing
import com.drdisagree.teledrive.core.files.PlainLocalFileAccess
import com.drdisagree.teledrive.core.media.MediaPart
import com.drdisagree.teledrive.core.media.ThumbnailStore
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.entity.FileEntity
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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The scan decides with sizes and timestamps; the upload re-checks with the exact hash, which is
 * what stops a file that already lives in the drive from being sent a second time.
 */
class BackupDuplicateGuardTest {

    private val harness = SyncHarness()
    private val database = harness.database
    private val workDir: File = Files.createTempDirectory("dedupe").toFile()
    private val source = File(workDir, "photo.jpg").apply { writeBytes(ByteArray(2048) { 3 }) }
    private val uploads = mutableListOf<String>()

    @After
    fun tearDown() {
        harness.close()
        workDir.deleteRecursively()
    }

    @Test
    fun `a backup with the same content as a stored file is claimed instead of uploaded`() =
        runBlocking {
            record(
                id = "stored",
                localPath = null,
                messageId = 10L,
                contentHash = Hashing.sha256(source),
                state = BackupState.BACKED_UP
            )
            record(
                id = "duplicate",
                localPath = source.absolutePath,
                messageId = null,
                contentHash = null,
                state = BackupState.QUEUED
            )
            queue(transferId = "t1", fileId = "duplicate")

            val outcome = executor().execute(database.transferDao().byId("t1")!!)

            assertEquals(TransferOutcome.Completed, outcome)
            assertEquals(emptyList<String>(), uploads)
            assertEquals(TransferState.COMPLETED, database.transferDao().byId("t1")!!.state)
            assertNull(database.fileDao().byId("duplicate"))
            val record = database.backupDao().recordByPath(source.absolutePath, 1)
            assertEquals("stored", record?.fileId)
            assertEquals(Hashing.sha256(source), record?.contentHash)
        }

    @Test
    fun `a file that already carries a message is completed without uploading again`() = runBlocking {
        record(
            id = "already",
            localPath = source.absolutePath,
            messageId = 12L,
            contentHash = Hashing.sha256(source),
            state = BackupState.QUEUED
        )
        queue(transferId = "t1", fileId = "already")

        val outcome = executor().execute(database.transferDao().byId("t1")!!)

        assertEquals(TransferOutcome.Completed, outcome)
        assertEquals(emptyList<String>(), uploads)
        assertEquals(BackupState.BACKED_UP, database.fileDao().byId("already")?.backupState)
        assertEquals("already", database.backupDao().recordByPath(source.absolutePath, 1)?.fileId)
    }

    private suspend fun record(
        id: String,
        localPath: String?,
        messageId: Long?,
        contentHash: String?,
        state: BackupState
    ) {
        database.fileDao().upsert(
            FileEntity(
                id = id,
                folderId = null,
                name = "photo.jpg",
                sizeBytes = source.length(),
                mimeType = "image/jpeg",
                category = FileCategory.OTHER,
                localPath = localPath,
                contentHash = contentHash,
                chatId = 1,
                messageId = messageId,
                remoteFileId = messageId?.let { "remote-$it" },
                remoteUniqueId = messageId?.let { "unique-$it" },
                backupState = state,
                createdAt = 1,
                modifiedAt = 1,
                addedAt = 1
            )
        )
    }

    private suspend fun queue(transferId: String, fileId: String) {
        database.transferDao().upsert(
            TransferEntity(
                id = transferId,
                type = TransferType.BACKUP,
                fileId = fileId,
                displayName = "photo.jpg",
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
            ): kotlinx.coroutines.flow.Flow<com.drdisagree.teledrive.core.telegram.TelegramUploadEvent> {
                uploads += fileName
                error("uploadDocument must not be called for a duplicate")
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
            fileImporter = unused(),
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
