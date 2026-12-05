package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.common.AppError
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.dispatchers.DispatcherProvider
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.Hashing
import com.drdisagree.teledrive.core.files.StorageInspector
import com.drdisagree.teledrive.core.media.MediaAlbum
import com.drdisagree.teledrive.core.media.MediaAlbumSource
import com.drdisagree.teledrive.core.network.NetworkMonitor
import com.drdisagree.teledrive.core.network.NetworkStatus
import kotlinx.coroutines.flow.flowOf
import com.drdisagree.teledrive.core.media.MediaInfo
import com.drdisagree.teledrive.core.media.MediaItem
import com.drdisagree.teledrive.core.media.NoMediaAlbums
import com.drdisagree.teledrive.core.media.MediaMetadataExtractor
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramLimits
import com.drdisagree.teledrive.core.transfer.CountingBackupSessionTracker
import com.drdisagree.teledrive.core.transfer.TransferScheduler
import com.drdisagree.teledrive.data.local.dao.BackupDao
import com.drdisagree.teledrive.data.local.entity.BackupRecordEntity
import com.drdisagree.teledrive.domain.model.BackupSessionStatus
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.BackupTrigger
import com.drdisagree.teledrive.domain.model.Exclusion
import com.drdisagree.teledrive.domain.model.ExclusionType
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.domain.repository.ExclusionRepository
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.usecase.DecideBackupActionUseCase
import com.drdisagree.teledrive.domain.usecase.EvaluateExclusionsUseCase
import com.drdisagree.teledrive.domain.usecase.ValidateUploadUseCase
import com.drdisagree.teledrive.testing.unused
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupScanTest {

    private val harness = SyncHarness()
    private val database = harness.database
    private val root: File = Files.createTempDirectory("storage").toFile()
    private val media = File(root, "WhatsApp/Media").apply { mkdirs() }
    private var kicks = 0
    private val topicRequests = mutableListOf<String>()

    @After
    fun tearDown() {
        harness.close()
        root.deleteRecursively()
    }

    @Test
    fun `computer backup keeps the chosen folder as a topic and preserves subfolders`() = runBlocking {
        val nested = File(media, "Projects").apply { mkdirs() }
        val document = File(nested, "report.txt").apply { writeText("report") }

        val result = backups(exclude = null, selectedFolders = setOf(media.absolutePath))
            .startComputerBackup(TEST_CHAT)

        assertTrue(result is AppResult.Success && result.value != null)
        val folders = database.folderDao()
        val topic = folders.childrenOf(null, TEST_CHAT).single()
        assertEquals("Media", topic.name)
        assertEquals(listOf(topic.id), topicRequests)
        val folder = folders.childrenOf(topic.id, TEST_CHAT).single()
        assertEquals("Projects", folder.name)
        assertEquals(folder.id, database.fileDao().byLocalPath(document.absolutePath, TEST_CHAT)?.folderId)
        assertEquals(1, harness.folderPaths.topicIdOf(folder.id))
    }

    @Test
    fun `a scan creates drive folders only for files it backs up`() = runBlocking {
        File(media, "Images").mkdirs()
        File(media, "Images/a.jpg").writeText("a")
        File(media, "Private").mkdirs()
        File(media, "Private/b.jpg").writeText("b")

        backups(exclude = File(media, "Private").absolutePath).startBackup(BackupTrigger.MANUAL)

        val names = database.folderDao().allFolders(TEST_CHAT).map { it.name }
        assertTrue(names.any { it.endsWith("Images") })
        assertTrue(names.none { "Private" in it })
    }

    @Test
    fun `a scan reports backup history errors instead of treating history as empty`() = runBlocking {
        File(media, "a.jpg").writeText("a")
        val brokenBackupDao = object : BackupDao by database.backupDao() {
            override suspend fun recordsFor(chatId: Long?): List<BackupRecordEntity> =
                error("history unavailable")
        }

        val result = backups(exclude = null, backupDao = brokenBackupDao)
            .startBackup(BackupTrigger.MANUAL)

        assertEquals(AppResult.Failure(AppError.Unknown("history unavailable")), result)
        assertNull(database.backupDao().activeSession())
        assertTrue(database.transferDao().nextQueued(10).isEmpty())
    }

    @Test
    fun `queueing files that are already queued still wakes the queue`() = runBlocking {
        File(media, "a.jpg").writeText("a")
        backups(exclude = null).startBackup(BackupTrigger.MANUAL)
        val fileId = database.fileDao().byLocalPath(File(media, "a.jpg").absolutePath, TEST_CHAT)!!.id
        val before = kicks

        transfers().enqueueBackupBatch(listOf(fileId), "later")

        assertEquals(before + 1, kicks)
    }

    @Test
    fun `a backed up photo is dated by when it was taken, not when the file was written`() =
        runBlocking {
            val photo = File(media, "old.jpg").apply { writeText("a") }
            val taken = 1_683_000_000_000L

            backups(exclude = null, capturedAt = taken).startBackup(BackupTrigger.MANUAL)

            val entity = database.fileDao().byLocalPath(photo.absolutePath, TEST_CHAT)!!
            assertEquals(taken, entity.createdAt)
            assertEquals(photo.lastModified(), entity.modifiedAt)
        }

    @Test
    fun `a different file at a backed up path keeps the old backup and gets a numbered name`() =
        runBlocking {
            val path = File(media, "doc.pdf").apply { writeText("first") }
            backups(exclude = null).startBackup(BackupTrigger.MANUAL)
            val old = database.fileDao().byLocalPath(path.absolutePath, TEST_CHAT)!!
            markBackedUp(old.id, path)

            path.delete()
            path.writeText("a different document")
            backups(exclude = null).startBackup(BackupTrigger.MANUAL)

            val kept = database.fileDao().byId(old.id)!!
            assertEquals(10L, kept.messageId)
            assertEquals("doc.pdf", kept.name)
            assertNull(kept.localPath)
            val added = database.fileDao().byLocalPath(path.absolutePath, TEST_CHAT)!!
            assertNotEquals(old.id, added.id)
            assertEquals("doc (1).pdf", added.name)
            assertNull(added.messageId)
        }

    @Test
    fun `an unchanged backed up file is not uploaded again`() = runBlocking {
        val path = File(media, "doc.pdf").apply { writeText("first") }
        backups(exclude = null).startBackup(BackupTrigger.MANUAL)
        val old = database.fileDao().byLocalPath(path.absolutePath, TEST_CHAT)!!
        markBackedUp(old.id, path)

        assertEquals(
            AppResult.Success(null),
            backups(exclude = null).startBackup(BackupTrigger.MANUAL)
        )
        assertEquals(old.id, database.fileDao().byLocalPath(path.absolutePath, TEST_CHAT)!!.id)
    }

    @Test
    fun `gallery albums become folders and a later scan queues only new media`() = runBlocking {
        File(media, "a.jpg").writeText("a")
        val dcim = File(root, "DCIM/Camera").apply { mkdirs() }
        val camera = MediaAlbum(
            name = "Camera",
            items = listOf(
                galleryItem("1", "IMG_1.jpg", 3, 1_000),
                galleryItem("2", "IMG_2.jpg", 4, 2_000)
            )
        )
        val source = FixedAlbums(camera)

        backups(
            exclude = null,
            albums = source,
            selectedFolders = setOf(dcim.absolutePath)
        ).startBackup(BackupTrigger.MANUAL)

        val folder = database.folderDao().allFolders(TEST_CHAT).firstOrNull { it.name == "Camera" }
            ?: error(
               "no Camera folder, have " +
                    database.folderDao().allFolders(TEST_CHAT).map { it.name }
            )
        val first = database.fileDao().byLocalPath(camera.items[0].key, TEST_CHAT)!!
        val second = database.fileDao().byLocalPath(camera.items[1].key, TEST_CHAT)!!
        assertEquals(folder.id, first.folderId)
        assertEquals(folder.id, second.folderId)
        assertTrue(topicRequests.contains(folder.id))
        assertEquals(BackupState.QUEUED, first.backupState)
        markAlbumBackedUp(first.id, camera.items[0])
        markAlbumBackedUp(second.id, camera.items[1])

        assertEquals(
            AppResult.Success(null),
            backups(
                exclude = null,
                albums = source,
                selectedFolders = setOf(dcim.absolutePath)
            ).startBackup(BackupTrigger.MANUAL)
        )

        val grown = FixedAlbums(
            camera.copy(items = camera.items + galleryItem("3", "IMG_3.jpg", 5, 3_000))
        )
        val session = backups(
            exclude = null,
            albums = grown,
            selectedFolders = setOf(dcim.absolutePath)
        ).startBackup(BackupTrigger.MANUAL)
        val id = (session as AppResult.Success).value!!
        assertEquals(1, database.backupDao().sessionById(id)!!.totalFiles)
        assertNull(database.fileDao().byLocalPath(grown.albums().first().items[0].key, TEST_CHAT)
            ?.takeIf { it.messageId == null })
    }

    @Test
    fun `a second file with the same content is excluded instead of uploaded`() = runBlocking {
        val original = File(media, "IMG_1.jpg").apply { writeText("same bytes") }
        val copy = File(media, "IMG_1 copy.jpg").apply { writeText("same bytes") }

        val firstSession = backups(exclude = null).startBackup(BackupTrigger.MANUAL)
        val firstId = (firstSession as AppResult.Success).value!!
        assertEquals(2, database.backupDao().sessionById(firstId)!!.totalFiles)

        val originalRow = database.fileDao().byLocalPath(original.absolutePath, TEST_CHAT)!!
        markBackedUp(originalRow.id, original)
        database.fileDao().setContentHash(originalRow.id, Hashing.sha256(original)!!)
        database.fileDao().byLocalPath(copy.absolutePath, TEST_CHAT)?.let { copyRow ->
            database.fileDao().deleteByIds(listOf(copyRow.id))
        }

        val second = backups(exclude = null).startBackup(BackupTrigger.MANUAL)
        assertEquals(AppResult.Success(null), second)
        assertNull(database.fileDao().byLocalPath(copy.absolutePath, TEST_CHAT))
    }

    @Test
    fun `a photo covered by an album is not planned twice`() = runBlocking {
        val dcim = File(root, "DCIM/Camera").apply { mkdirs() }
        val photo = File(dcim, "IMG_1.jpg").apply { writeText("abc") }
        val album = MediaAlbum(
            name = "Camera",
            items = listOf(
                galleryItem(
                    id = "1",
                    name = "IMG_1.jpg",
                    size = photo.length(),
                    modifiedAt = 1_000,
                    localPath = photo.absolutePath
                )
            )
        )

        val session = backups(
            exclude = null,
            albums = FixedAlbums(album),
            selectedFolders = setOf(dcim.absolutePath)
        ).startBackup(BackupTrigger.MANUAL)

        val id = (session as AppResult.Success).value!!
        assertEquals(1, database.backupDao().sessionById(id)!!.totalFiles)
        assertNull(database.fileDao().byLocalPath(photo.absolutePath, TEST_CHAT))
        assertNotNull(database.fileDao().byLocalPath(album.items[0].key, TEST_CHAT))
    }

    @Test
    fun `a gallery album is backed up without any folder selected`() = runBlocking {
        val camera = MediaAlbum("Camera", listOf(galleryItem("9", "IMG_9.jpg", 3, 1_000)))

        val result = backups(
            exclude = null,
            albums = FixedAlbums(camera),
            selectedFolders = emptySet()
        ).startBackup(BackupTrigger.MANUAL)

        assertTrue(result is AppResult.Success && result.value != null)
        val folder = database.folderDao().allFolders(TEST_CHAT).firstOrNull { it.name == "Camera" }
        assertEquals(folder?.id, database.fileDao().byLocalPath(camera.items[0].key, TEST_CHAT)!!.folderId)
    }

    @Test
    fun `a gallery item with a new local key reuses the indexed remote content before queueing`() = runBlocking {
        val photo = File(root, "renamed.jpg").apply { writeText("picture") }
        val hash = com.drdisagree.teledrive.core.files.Hashing.sha256(photo)
        harness.telegram.documents = listOf(document(23, harness.caption(
            manifest("stored", "old.jpg", photo.length()).copy(contentHash = hash, mimeType = "image/jpeg")
        ), photo.length()))
        harness.newSync().indexBackupDrive(TEST_CHAT)
        val item = galleryItem("new", photo.name, photo.length(), 2400).copy(key = photo.absolutePath)
        val result = backups(null, albums = FixedAlbums(MediaAlbum("Camera", listOf(item))),
            selectedFolders = emptySet()).startBackup(BackupTrigger.MANUAL)
        assertNull(result.getOrNull())
        assertEquals("stored", database.backupDao().recordByPath(item.key, TEST_CHAT)?.fileId)
    }

    private suspend fun markAlbumBackedUp(fileId: String, item: MediaItem) {
        database.backupDao().activeSession()?.let {
            database.backupDao().setSessionStatus(it.id, BackupSessionStatus.COMPLETED, 1)
        }
        database.fileDao().setRemoteMapping(
            id = fileId,
            chatId = TEST_CHAT,
            messageId = item.key.hashCode().toLong(),
            remoteFileId = "r${item.key}",
            remoteUniqueId = "u${item.key}",
            state = BackupState.BACKED_UP,
            encrypted = false,
            iconFileId = null
        )
        database.backupDao().upsertRecord(
            BackupRecordEntity(
                id = "record-${item.key}",
                sourcePath = item.key,
                fileId = fileId,
                sizeBytes = item.sizeBytes,
                modifiedAt = item.modifiedAt,
                contentHash = null,
                backedUpAt = 1,
                chatId = TEST_CHAT
            )
        )
    }

    private fun galleryItem(
        id: String,
        name: String,
        size: Long,
        modifiedAt: Long,
        localPath: String? = null
    ) = MediaItem(
        key = "content://media/external/images/media/$id",
        displayName = name,
        sizeBytes = size,
        modifiedAt = modifiedAt,
        mimeType = "image/jpeg",
        localPath = localPath
    )

    private class FixedAlbums(private vararg val albums: MediaAlbum) : MediaAlbumSource {
        override suspend fun albums(): List<MediaAlbum> = albums.toList()
    }

    private suspend fun markBackedUp(fileId: String, source: File) {
        database.backupDao().activeSession()?.let {
            database.backupDao().setSessionStatus(it.id, BackupSessionStatus.COMPLETED, 1)
        }
        database.fileDao().setRemoteMapping(
            id = fileId,
            chatId = TEST_CHAT,
            messageId = 10,
            remoteFileId = "r10",
            remoteUniqueId = "u10",
            state = BackupState.BACKED_UP,
            encrypted = false,
            iconFileId = null
        )
        database.backupDao().upsertRecord(
            BackupRecordEntity(
                id = "record",
                sourcePath = source.absolutePath,
                fileId = fileId,
                sizeBytes = source.length(),
                modifiedAt = source.lastModified(),
                contentHash = Hashing.sha256(source),
                backedUpAt = 1,
                chatId = TEST_CHAT
            )
        )
    }

    private fun transfers() = TransferRepositoryImpl(
        transferDao = database.transferDao(),
        fileDao = database.fileDao(),
        telegramClient = object : TelegramClient by unused() {
            override suspend fun getLimits() = TelegramLimits.REGULAR
        },
        transferScheduler = object : TransferScheduler {
            override fun kick(allowMetered: Boolean) {
                kicks++
            }

            override fun rekick(allowMetered: Boolean) = kick(allowMetered)
        },
        settingsRepository = harness.settings,
        validateUpload = ValidateUploadUseCase(),
        storageInspector = StorageInspector(paths),
        backupSessionTracker = CountingBackupSessionTracker(
            database.transferDao(),
            database.backupDao()
        )
    )

    private val paths = object : AppStoragePaths by unused() {
        override val filesDir: File = root
        override val externalStorageRoot: File = root
    }

    private fun backups(
        exclude: String?,
        capturedAt: Long? = null,
        albums: MediaAlbumSource = NoMediaAlbums,
        selectedFolders: Set<String>? = null,
        backupDao: BackupDao = database.backupDao()
    ) = BackupRepositoryImpl(
        backupDao = backupDao,
        fileDao = database.fileDao(),
        folderDao = database.folderDao(),
        transferDao = database.transferDao(),
        transferRepository = transfers(),
        backupSessionTracker = CountingBackupSessionTracker(
            database.transferDao(),
            database.backupDao()
        ),
        exclusionRepository = object : ExclusionRepository by unused() {
            override suspend fun getEnabled() = listOfNotNull(
                exclude?.let { Exclusion("x", ExclusionType.FOLDER_PATH, it, true, 1) }
            )
        },
        settingsRepository = harness.settings,
        decideBackupAction = DecideBackupActionUseCase(EvaluateExclusionsUseCase()),
        mediaMetadataExtractor = object : MediaMetadataExtractor {
            override fun extract(file: File, mimeType: String) =
                MediaInfo(null, null, null, capturedAt)
        },
        folderPathResolver = harness.folderPaths,
        fileRepository = object : FileRepository by unused() {
            override suspend fun reviveTrashedCopy(
                localPath: String,
                folderId: suspend () -> String?
            ) = null

            override suspend fun ensureFolderTopic(folderId: String): Int? {
                topicRequests.add(folderId)
                database.folderDao().setTopicId(folderId, 1)
                return 1
            }
        },
        channelRepository = object : ChannelRepository by unused() {
            override suspend fun backupFolders(chatId: Long) =
                selectedFolders ?: setOf(media.absolutePath)

            override suspend fun backupAllStorage(chatId: Long) = selectedFolders == null

            override suspend fun supportsTopics(chatId: Long) = chatId == TEST_CHAT

            override suspend fun originOf(chatId: Long) =
                com.drdisagree.teledrive.domain.model.DriveOrigin.UNCLASSIFIED
        },
        storagePaths = paths,
        albumSource = albums,
        networkMonitor = object : NetworkMonitor {
            override val status = flowOf(NetworkStatus.UNMETERED)

            override fun currentStatus() = NetworkStatus.UNMETERED
        },
        dispatchers = object : DispatcherProvider {
            override val main = Dispatchers.Unconfined
            override val io = Dispatchers.IO
            override val default = Dispatchers.Default
        }
    )
}
