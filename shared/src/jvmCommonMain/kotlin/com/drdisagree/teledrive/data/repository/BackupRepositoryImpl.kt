package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.common.AppError
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.dispatchers.DispatcherProvider
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.Hashing
import com.drdisagree.teledrive.core.files.FileNameUtils
import com.drdisagree.teledrive.core.files.MimeTypes
import com.drdisagree.teledrive.core.media.MediaAlbum
import com.drdisagree.teledrive.core.media.MediaAlbumSource
import com.drdisagree.teledrive.core.media.MediaItem
import com.drdisagree.teledrive.core.media.MediaMetadataExtractor
import com.drdisagree.teledrive.core.transfer.BackupSessionTracker
import com.drdisagree.teledrive.data.local.dao.BackupDao
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.dao.FolderDao
import com.drdisagree.teledrive.data.local.dao.TransferDao
import com.drdisagree.teledrive.data.local.entity.BackupRecordEntity
import com.drdisagree.teledrive.data.local.entity.BackupSessionEntity
import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.TransferEntity
import com.drdisagree.teledrive.data.mapper.toDomain
import com.drdisagree.teledrive.domain.model.BackupDecision
import com.drdisagree.teledrive.domain.model.BackupSession
import com.drdisagree.teledrive.domain.model.BackupSessionStatus
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.BackupTrigger
import com.drdisagree.teledrive.domain.model.ExclusionType
import com.drdisagree.teledrive.domain.model.DriveOrigin
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.repository.BackupRepository
import com.drdisagree.teledrive.domain.repository.ChannelRepository
import com.drdisagree.teledrive.domain.repository.ExclusionRepository
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.usecase.DecideBackupActionUseCase
import com.drdisagree.teledrive.domain.usecase.ExclusionCandidate
import com.drdisagree.teledrive.domain.usecase.ExistingBackupRecord
import com.drdisagree.teledrive.core.network.NetworkMonitor
import com.drdisagree.teledrive.core.network.NetworkStatus
import com.drdisagree.teledrive.domain.model.AlbumPolicy
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class BackupRepositoryImpl(
    private val backupDao: BackupDao,
    private val fileDao: FileDao,
    private val folderDao: FolderDao,
    private val transferDao: TransferDao,
    private val transferRepository: TransferRepositoryImpl,
    private val backupSessionTracker: BackupSessionTracker,
    private val exclusionRepository: ExclusionRepository,
    private val settingsRepository: SettingsRepository,
    private val decideBackupAction: DecideBackupActionUseCase,
    private val mediaMetadataExtractor: MediaMetadataExtractor,
    private val folderPathResolver: FolderPathResolver,
    private val fileRepository: FileRepository,
    private val channelRepository: ChannelRepository,
    private val storagePaths: AppStoragePaths,
    private val albumSource: MediaAlbumSource,
    private val networkMonitor: NetworkMonitor,
    private val dispatchers: DispatcherProvider,
    private val localFileAccess: com.drdisagree.teledrive.core.files.LocalFileAccess = com.drdisagree.teledrive.core.files.PlainLocalFileAccess,
    private val sync: com.drdisagree.teledrive.domain.repository.SyncRepository? = null,
    private val target: DeviceBackupTarget? = null
) : BackupRepository {

    private val scanLock = Mutex()

    override fun observeActiveSession(): Flow<BackupSession?> =
        backupDao.observeActiveSession().map { it?.toDomain() }

    override fun observeLastBackupAt(): Flow<Long?> = backupDao.observeLastBackupAt()

    override fun observeRecentSessions(limit: Int): Flow<List<BackupSession>> =
        backupDao.observeRecentSessions(limit).map { sessions -> sessions.map { it.toDomain() } }

    override suspend fun startBackup(trigger: BackupTrigger): AppResult<String?> =
        withContext(dispatchers.io) { scanLock.withLock { runBackup(trigger) } }

    override suspend fun startComputerBackup(chatId: Long): AppResult<String?> =
        withContext(dispatchers.io) { scanLock.withLock { runBackup(BackupTrigger.MANUAL, chatId) } }

    private suspend fun runBackup(trigger: BackupTrigger, computerChatId: Long? = null): AppResult<String?> {
        if (backupDao.activeSession() != null) {
            return AppResult.Failure(AppError.BackupAlreadyRunning)
        }

        val prefs = settingsRepository.preferences.first()
        val configured = if (target != null) target.resolve() ?: return AppResult.Failure(
            AppError.UnsupportedOperation("Selecione o supergrupo de backup deste aparelho.")
        ) else prefs.storageChatId
        if (computerChatId != null && configured != computerChatId) {
            return AppResult.Failure(AppError.UnsupportedOperation("Selecione o supergrupo de backup do PC."))
        }
        val activeChatId = configured
        val pcDestination = computerChatId ?: configured?.takeIf { target?.origin == DriveOrigin.COMPUTER }
        val origin = activeChatId?.let { channelRepository.originOf(it) }
        if (pcDestination == null && origin == DriveOrigin.COMPUTER) {
            return AppResult.Failure(AppError.UnsupportedOperation("Select a mobile drive before backing up this phone."))
        }
        if (pcDestination != null && origin == DriveOrigin.MOBILE) {
            return AppResult.Failure(AppError.UnsupportedOperation("Select a PC drive before backing up this computer."))
        }
        if (pcDestination != null &&
            (activeChatId != pcDestination || !channelRepository.supportsTopics(pcDestination))
        ) {
            return AppResult.Failure(AppError.UnsupportedOperation("Choose an active supergroup with Topics."))
        }
        if (activeChatId != null && sync != null && networkMonitor.currentStatus() != NetworkStatus.UNAVAILABLE) {
            val indexed = sync.indexBackupDrive(activeChatId, onlyNew = true)
            if (indexed is AppResult.Failure) return indexed
        }
        val folders = if (activeChatId != null) {
            channelRepository.backupFolders(activeChatId)
        } else {
            emptySet()
        }
        val allStorage = activeChatId == null || channelRepository.backupAllStorage(activeChatId)
        val selectedFolders = if (allStorage && pcDestination == null) defaultBackupRoots() else folders
        val computerRoots = if (pcDestination == null) emptyList() else selectedFolders.map(::File)
            .filter(File::isDirectory).map { it.toPath().toAbsolutePath().normalize() }.distinct()
        val topicFolders = mutableMapOf<java.nio.file.Path, String>()
        for (root in computerRoots) {
            val base = FileNameUtils.sanitize(root.fileName?.toString() ?: "PC backup")
            val sameName = computerRoots.count { it.fileName?.toString().equals(base, ignoreCase = true) }
            val label = if (sameName > 1) {
                val suffix = UUID.nameUUIDFromBytes(root.toString().encodeToByteArray()).toString().take(8)
                "${base.take(240)} ($suffix)"
            } else base
            val folderId = requireNotNull(folderPathResolver.resolveOrCreate(label, chatId = pcDestination))
            if (fileRepository.ensureFolderTopic(folderId) == null) {
                return AppResult.Failure(AppError.UnsupportedOperation("Could not prepare Telegram topic: $label"))
            }
            topicFolders[root] = folderId
        }
        // The gallery is read straight from the device, so albums need no folder selection.
        val albums = runCatching { albumSource.albums() }
            .onFailure { SafeLog.w(TAG, "Could not read gallery albums", it) }
            .getOrDefault(emptyList())
        if (selectedFolders.isEmpty() && albums.isEmpty()) {
            return AppResult.Failure(
                AppError.UnsupportedOperation(
                    "No backup folders selected. Pick folders in Settings, " +
                            "or upload files from Files."
                )
            )
        }

        backupDao.deleteOrphanedRecords()
        val exclusions = exclusionRepository.getEnabled()
        val maxSizeBytes = prefs.backupMaxFileSizeMb.toLong() * 1024 * 1024
        val skipHidden = exclusions.any { it.type == ExclusionType.HIDDEN }
        val candidates = mutableListOf<File>()
        // Every gallery item the album pipeline handles, by the path it lives on. The folder walk
        // skips these, so a photo is planned once, under its content URI, instead of twice.
        val albumPaths = albums
            .flatMap { it.items }
            .mapNotNull { it.localPath }
            .mapTo(HashSet()) { canonicalOf(it) }
        val seenPaths = HashSet<String>()
        var coveredByAlbum = 0
        var unreadable = 0
        var skippedByPolicy = 0
        var deferredByPolicy = 0
        for (folderPath in selectedFolders) {
            val root = File(folderPath)
            if (!root.exists()) continue
            if (root.listFiles() == null) {
                unreadable++
                SafeLog.w(TAG, "Backup folder cannot be read: $folderPath")
                continue
            }
            val realRoot = if (pcDestination != null) runCatching { root.toPath().toRealPath() }.getOrNull() else null
            val visited = mutableSetOf<java.nio.file.Path>()
            if (pcDestination != null && realRoot == null) continue
            root.walkTopDown()
                .onEnter { dir ->
                    val allowed = dir == root ||
                        ((!skipHidden || !isHiddenName(dir)) && !isSystemDirectory(dir, root))
                    allowed && (realRoot == null || runCatching {
                        val real = dir.toPath().toRealPath()
                        real.startsWith(realRoot) && visited.add(real)
                    }.getOrDefault(false))
                }
                .filter {
                    it.isFile && it.length() > 0 && (realRoot == null ||
                        runCatching { it.toPath().toRealPath().startsWith(realRoot) }.getOrDefault(false))
                }
                .forEach { file ->
                    val path = canonicalOf(file.absolutePath)
                    when {
                        path in albumPaths -> coveredByAlbum++
                        seenPaths.add(path) -> candidates.add(file)
                    }
                }
        }
        if (coveredByAlbum > 0) {
            SafeLog.d(TAG, "Backup scan: $coveredByAlbum files already covered by an album")
        }

        if (skippedByPolicy > 0 || deferredByPolicy > 0) {
            SafeLog.d(
                TAG,
                "Album policy: $skippedByPolicy off, $deferredByPolicy waiting for Wi-Fi"
            )
        }
        if (candidates.isEmpty() && (unreadable > 0 || storageUnreadable())) {
            return AppResult.Failure(AppError.BackupFoldersUnreadable)
        }

        var totalBytes = 0L
        var skipped = 0
        val reasons = mutableMapOf<BackupDecision, Int>()
        val planned = mutableListOf<PlannedUpload>()
        val records = try {
            backupDao.recordsFor(activeChatId).associateBy { it.sourcePath }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SafeLog.e(TAG, "Could not read backup history", e)
            return AppResult.Failure(AppError.Unknown(e.message))
        }
        for (candidate in candidates) {
            val existing = records[candidate.absolutePath]
            if (existing == null &&
                (adoptLinkedUpload(candidate, activeChatId) ||
                        (activeChatId == prefs.storageChatId && reviveTrashedUpload(candidate, activeChatId)) ||
                        adoptUploadedCopy(candidate, activeChatId))
            ) {
                skipped++
                continue
            }
            // Already scanned and unchanged: the hash proves the content, so there is nothing to
            // decide and no reason to hash the file again.
            if (existing != null && existing.contentHash != null &&
                existing.sizeBytes == candidate.length() &&
                existing.modifiedAt == candidate.lastModified()
            ) {
                skipped++
                reasons[BackupDecision.SKIP_UNCHANGED] = (reasons[BackupDecision.SKIP_UNCHANGED] ?: 0) + 1
                continue
            }
            // A record without a hash was queued before the content was confirmed, so the duplicate
            // check still applies to it.
            if (existing?.contentHash == null && adoptDuplicateContent(candidate, activeChatId)) {
                skipped++
                continue
            }
            val record = records[candidate.absolutePath]
            val mime = MimeTypes.fromFileName(candidate.name)
            val decision = decideBackupAction(
                candidate = ExclusionCandidate(
                    absolutePath = candidate.absolutePath,
                    sizeBytes = candidate.length(),
                    mimeType = mime,
                    isHidden = candidate.name.startsWith('.')
                ),
                modifiedAt = candidate.lastModified(),
                existingRecord = record?.let {
                    ExistingBackupRecord(
                        it.sizeBytes, it.modifiedAt, it.contentHash
                    )
                },
                exclusions = exclusions,
                maxFileSizeBytes = maxSizeBytes,
                contentHashProvider = { Hashing.sha256(candidate) }
            )
            if (decision == BackupDecision.BACKUP) {
                val folderId = if (pcDestination != null) {
                    val parent = candidate.toPath().toAbsolutePath().normalize().parent
                    val root = topicFolders.keys.filter { parent.startsWith(it) }.maxByOrNull { it.nameCount }
                        ?: continue
                    val relative = root.relativize(parent).joinToString("/") { FileNameUtils.sanitize(it.toString()) }
                    folderPathResolver.resolveOrCreate(relative, startParentId = topicFolders.getValue(root), chatId = pcDestination)
                } else null
                planned.add(PlannedUpload(file = candidate, media = null, folderId = folderId, recordKey = null))
                totalBytes += candidate.length()
            } else {
                skipped++
                reasons[decision] = (reasons[decision] ?: 0) + 1
            }
        }

        if (albums.isNotEmpty()) {
            var topicProbeExhausted = false
            val seenAlbumKeys = HashSet<String>()
            val policies = if (activeChatId != null) {
                runCatching { channelRepository.albumPolicies(activeChatId) }
                    .getOrDefault(emptyMap())
            } else {
                emptyMap()
            }
            val onMetered = networkMonitor.currentStatus() == NetworkStatus.METERED
            for (album in albums) {
                val policy = policies[album.name] ?: AlbumPolicy()
                if (!policy.enabled) {
                    skippedByPolicy++
                    continue
                }
                if (policy.wifiOnly && onMetered) {
                    deferredByPolicy++
                    continue
                }
                val folderId = folderPathResolver.resolveOrCreate(
                    album.name, chatId = activeChatId
                )
                // The album folder is a topic in a forum drive, created as the album shows up. One
                // failed probe means this drive has no topics, so the rest of the albums skip it.
                if (folderId != null && !topicProbeExhausted &&
                    folderDao.byId(folderId)?.topicId == null
                ) {
                    val linked = runCatching {
                        fileRepository.ensureFolderTopic(folderId)
                    }.onFailure {
                        SafeLog.w(TAG, "Could not link a topic to album ${album.name}", it)
                    }.getOrNull()
                    if (linked == null) topicProbeExhausted = true
                }
                for (item in album.items) {
                    if (!seenAlbumKeys.add(item.key)) continue
                    val record = backupDao.recordByPath(item.key, activeChatId)
                    val decision = decideBackupAction(
                        candidate = ExclusionCandidate(
                            absolutePath = item.key,
                            sizeBytes = item.sizeBytes,
                            mimeType = item.mimeType,
                            isHidden = item.displayName.startsWith('.')
                        ),
                        modifiedAt = item.modifiedAt,
                        existingRecord = record?.let {
                            ExistingBackupRecord(it.sizeBytes, it.modifiedAt, it.contentHash)
                        },
                        exclusions = exclusions,
                        maxFileSizeBytes = maxSizeBytes,
                        contentHashProvider = { null }
                    )
                    if (decision == BackupDecision.BACKUP && adoptAlbumCopy(item, activeChatId)) {
                        skipped++
                        continue
                    }
                    if (decision == BackupDecision.BACKUP) {
                        planned.add(
                            PlannedUpload(
                                file = null,
                                media = item,
                                folderId = folderId,
                                recordKey = item.key
                            )
                        )
                        totalBytes += item.sizeBytes
                    } else {
                        skipped++
                        reasons[decision] = (reasons[decision] ?: 0) + 1
                    }
                }
            }
        }

        if (planned.isEmpty()) {
            SafeLog.d(
                TAG,
                "Backup scan: nothing to do, $skipped of ${candidates.size} skipped, " +
                        "reasons=$reasons"
            )
            return AppResult.Success(null)
        }

        val session = BackupSessionEntity(
            id = UUID.randomUUID().toString(),
            trigger = trigger,
            status = BackupSessionStatus.RUNNING,
            totalFiles = planned.size,
            skippedFiles = skipped,
            totalBytes = totalBytes,
            startedAt = System.currentTimeMillis()
        )
        backupDao.upsertSession(session)

        for (batch in planned.chunked(ENQUEUE_BATCH)) {
            val fileIds = batch.map { upload ->
                val media = upload.media
                if (media != null) {
                    registerAlbumFile(media, upload.folderId, activeChatId)
                } else {
                    val file = upload.file!!
                    registerFile(
                        file,
                        upload.folderId ?: backupFolderIdFor(file, activeChatId),
                        activeChatId
                    )
                }
            }
            transferRepository.enqueueBackupBatch(fileIds, session.id)
        }
        backupSessionTracker.refresh(session.id)
        if (backupDao.sessionById(session.id)?.status == BackupSessionStatus.CANCELLED) {
            return AppResult.Success(null)
        }
        return AppResult.Success(session.id)
    }

    /**
     * A gallery album is one folder, and every item keeps the gallery's own identity as its local
     * path, so [backupDao] can tell a new shot from one already uploaded.
     */
    private suspend fun adoptAlbumCopy(item: MediaItem, chatId: Long?): Boolean {
        val matches = fileDao.liveMatchesBySize(item.sizeBytes, chatId)
        if (matches.none { it.contentHash != null }) return false
        val hash = localFileAccess.contentHash(item.key) ?: return false
        val match = matches.firstOrNull { it.contentHash == hash } ?: return false
        backupDao.upsertRecord(BackupRecordEntity(
            id = UUID.randomUUID().toString(), sourcePath = item.key, fileId = match.id,
            sizeBytes = item.sizeBytes, modifiedAt = item.modifiedAt, contentHash = hash,
            backedUpAt = System.currentTimeMillis(), chatId = chatId
        ))
        return true
    }

    private suspend fun registerAlbumFile(
        item: MediaItem,
        folderId: String?,
        chatId: Long?
    ): String {
        val linked = fileDao.byLocalPath(item.key, chatId)
        if (linked?.messageId != null) fileDao.setLocalPath(linked.id, null)
        linked?.takeIf { it.messageId == null }?.let { existing ->
            if (existing.sizeBytes != item.sizeBytes || existing.modifiedAt != item.modifiedAt) {
                fileDao.upsert(
                    existing.copy(
                        sizeBytes = item.sizeBytes,
                        modifiedAt = item.modifiedAt.takeIf { it > 0 } ?: existing.modifiedAt,
                        contentHash = null,
                        width = item.width ?: existing.width,
                        height = item.height ?: existing.height,
                        durationMs = item.durationMs ?: existing.durationMs
                    )
                )
            }
            return existing.id
        }

        val now = System.currentTimeMillis()
        val entity = FileEntity(
            id = UUID.randomUUID().toString(),
            chatId = chatId,
            folderId = folderId,
            name = fileDao.freeNameIn(folderId, item.displayName),
            sizeBytes = item.sizeBytes,
            mimeType = item.mimeType,
            category = FileCategory.fromMimeType(item.mimeType),
            localPath = item.key,
            contentHash = null,
            messageId = null,
            remoteFileId = null,
            remoteUniqueId = null,
            backupState = BackupState.QUEUED,
            width = item.width,
            height = item.height,
            durationMs = item.durationMs,
            createdAt = item.capturedAt ?: item.modifiedAt.takeIf { it > 0 } ?: now,
            modifiedAt = item.modifiedAt.takeIf { it > 0 } ?: now,
            addedAt = now
        )
        fileDao.upsert(entity)
        return entity.id
    }

    /**
     * A file uploaded by hand already has a remote mapping, so adding its folder to backup claims
     * it instead.
     */
    private suspend fun adoptLinkedUpload(candidate: File, chatId: Long?): Boolean {
        val existing = fileDao.byLocalPath(candidate.absolutePath, chatId) ?: return false
        if (existing.messageId == null || existing.backupState != BackupState.BACKED_UP) {
            return false
        }
        recordBackedUp(candidate, existing.id, existing.contentHash, chatId)
        SafeLog.d(TAG, "Claimed a manual upload already stored at this path")
        return true
    }

    /** A file trashed in the app but still on disk is restored instead of uploaded again. */
    private suspend fun reviveTrashedUpload(candidate: File, chatId: Long?): Boolean {
        val revived = fileRepository.reviveTrashedCopy(candidate.absolutePath) {
            backupFolderIdFor(candidate, chatId)
        } ?: return false
        if (!revived.hasRemoteCopy) return false
        recordBackedUp(candidate, revived.id, revived.contentHash, chatId)
        SafeLog.d(TAG, "Restored a trashed file instead of uploading a copy")
        return true
    }

    /**
     * After a reinstall uploaded files have no local path; matching the identical file avoids a
     * second upload.
     */
    private suspend fun adoptUploadedCopy(candidate: File, chatId: Long?): Boolean {
        val matches = fileDao.unlinkedRemoteMatches(candidate.name, candidate.length(), chatId)
        if (matches.isEmpty()) return false

        val localHash = Hashing.sha256(candidate)
        val match = matches.firstOrNull { it.contentHash != null && it.contentHash == localHash }
            ?: matches.singleOrNull()?.takeIf { it.contentHash == null }
            ?: return false

        fileDao.setLocalPath(match.id, candidate.absolutePath)
        recordBackedUp(candidate, match.id, localHash, chatId)
        SafeLog.d(TAG, "Linked an existing upload to its local copy")
        return true
    }

    /**
     * Same bytes as something already in this drive, under another name: the copy is excluded
     * instead of uploaded again. The record carries the hash, so every later scan skips it too.
     */
    private suspend fun adoptDuplicateContent(candidate: File, chatId: Long?): Boolean {
        val matches = fileDao.liveMatchesBySize(candidate.length(), chatId)
        if (matches.isEmpty()) return false

        val localHash = Hashing.sha256(candidate)
        val match = matches.firstOrNull { it.contentHash == localHash } ?: return false
        backupDao.upsertRecord(
            BackupRecordEntity(
                id = UUID.randomUUID().toString(),
                sourcePath = candidate.absolutePath,
                fileId = match.id,
                sizeBytes = candidate.length(),
                modifiedAt = candidate.lastModified(),
                contentHash = localHash,
                backedUpAt = System.currentTimeMillis(),
                chatId = chatId
            )
        )
        SafeLog.d(TAG, "Excluded ${candidate.name}: same content as ${match.name}")
        return true
    }

    private suspend fun recordBackedUp(
        candidate: File,
        fileId: String,
        contentHash: String?,
        chatId: Long?
    ) {
        backupDao.upsertRecord(
            BackupRecordEntity(
                id = UUID.randomUUID().toString(),
                sourcePath = candidate.absolutePath,
                fileId = fileId,
                sizeBytes = candidate.length(),
                modifiedAt = candidate.lastModified(),
                contentHash = contentHash,
                backedUpAt = System.currentTimeMillis(),
                chatId = chatId
            )
        )
    }

    /** Backed-up files share the drive tree with manual uploads instead of a separate silo. */
    private suspend fun backupFolderIdFor(source: File, chatId: Long?): String? {
        val parent = source.parentFile?.absolutePath ?: return null
        val relative = relativeToStorageRoot(parent)
        return if (relative.isEmpty()) {
            null
        } else {
            folderPathResolver.resolveOrCreate(relative, chatId = chatId)
        }
    }

    private fun relativeToStorageRoot(absolutePath: String): String {
        val normalized = absolutePath.trimEnd('/')
        val primary = storagePaths.externalStorageRoot?.absolutePath?.trimEnd('/')
        if (primary != null) {
            if (normalized == primary) return ""
            if (normalized.startsWith("$primary/")) return normalized.removePrefix("$primary/")
        }
        if (normalized.startsWith(VOLUME_MOUNT_ROOT)) {
            val rest = normalized.removePrefix(VOLUME_MOUNT_ROOT)
            val separator = rest.indexOf('/')
            return if (separator >= 0) rest.substring(separator + 1) else ""
        }
        return normalized.trimStart('/')
    }

    /**
     * Refreshes size, timestamp and hash first, or the backup record is stale and every later scan
     * uploads again.
     */
    private suspend fun registerFile(
        source: File,
        folderId: String?,
        chatId: Long?
    ): String {
        val linked = fileDao.byLocalPath(source.absolutePath, chatId)
        if (linked?.messageId != null) fileDao.setLocalPath(linked.id, null)
        linked?.takeIf { it.messageId == null }?.let { existing ->
            val changed = existing.sizeBytes != source.length() ||
                    existing.modifiedAt != source.lastModified()
            if (changed) {
                val media = mediaMetadataExtractor.extract(
                    source, MimeTypes.fromFileName(source.name)
                )
                fileDao.upsert(
                    existing.copy(
                        sizeBytes = source.length(),
                        modifiedAt = source.lastModified()
                            .takeIf { it > 0 } ?: existing.modifiedAt,
                        contentHash = null,
                        width = media.width,
                        height = media.height,
                        durationMs = media.durationMs
                    )
                )
            }
            return existing.id
        }

        val mime = MimeTypes.fromFileName(source.name)
        val media = mediaMetadataExtractor.extract(source, mime)
        val now = System.currentTimeMillis()
        val entity = FileEntity(
            id = UUID.randomUUID().toString(),
            chatId = chatId,
            folderId = folderId,
            name = fileDao.freeNameIn(folderId, source.name),
            sizeBytes = source.length(),
            mimeType = mime,
            category = FileCategory.fromMimeType(mime),
            localPath = source.absolutePath,
            contentHash = null,
            messageId = null,
            remoteFileId = null,
            remoteUniqueId = null,
            backupState = BackupState.QUEUED,
            width = media.width,
            height = media.height,
            durationMs = media.durationMs,
            createdAt = media.capturedAt ?: source.lastModified().takeIf { it > 0 } ?: now,
            modifiedAt = source.lastModified().takeIf { it > 0 } ?: now,
            addedAt = now
        )
        fileDao.upsert(entity)
        return entity.id
    }

    override suspend fun pauseBackup(sessionId: String) {
        setTransfers(sessionId, from = TransferState.QUEUED, to = TransferState.PAUSED)
        setTransfers(sessionId, from = TransferState.RUNNING, to = TransferState.PAUSED)
        backupDao.setSessionStatus(sessionId, BackupSessionStatus.PAUSED, null)
    }

    override suspend fun resumeBackup(sessionId: String) {
        setTransfers(sessionId, from = TransferState.PAUSED, to = TransferState.QUEUED)
        backupDao.setSessionStatus(sessionId, BackupSessionStatus.RUNNING, null)
        transferRepository.recoverOrphanedTransfers()
    }

    override suspend fun cancelBackup(sessionId: String) {
        for (transfer in transferDao.bySession(sessionId)) {
            if (!transfer.state.isTerminal) {
                cancelTransfer(transfer)
            }
        }
        fileDao.deleteCancelledBackupEntries()
        backupDao.setSessionStatus(
            sessionId,
            BackupSessionStatus.CANCELLED,
            System.currentTimeMillis()
        )
    }

    override suspend fun syncActiveSessionWithSelection() {
        val session = backupDao.activeSession() ?: return
        val chatId = transferDao.bySession(session.id).firstOrNull { it.chatId != null }?.chatId ?: return
        val allStorage = chatId == null || channelRepository.backupAllStorage(chatId)
        val folders = if (allStorage) emptySet() else chatId?.let {
            channelRepository.backupFolders(it)
        }.orEmpty()
        var dropped = 0
        for (transfer in transferDao.bySession(session.id)) {
            if (transfer.state.isTerminal) continue
            val sourcePath = transfer.fileId?.let { fileDao.byId(it)?.localPath } ?: continue
            if (!allStorage && !sourcePath.startsWith("content:") &&
                folders.none { isInsideFolder(sourcePath, it) }) {
                cancelTransfer(transfer)
                dropped++
            }
        }
        if (dropped > 0) {
            fileDao.deleteCancelledBackupEntries()
            backupSessionTracker.refresh(session.id)
        }
    }

    private suspend fun cancelTransfer(transfer: TransferEntity) {
        transferDao.setState(transfer.id, TransferState.CANCELLED, System.currentTimeMillis())
        transfer.fileId?.let { fileDao.setBackupStateIfLocalOnly(it, BackupState.NONE) }
    }

    private fun isInsideFolder(path: String, folder: String): Boolean {
        val root = folder.trimEnd('/')
        return path == root || path.startsWith("$root/")
    }

    override suspend fun refreshActiveSession() {
        backupDao.activeSession()?.let { backupSessionTracker.refresh(it.id) }
    }

    override suspend fun galleryAlbums(): List<MediaAlbum> =
        runCatching { albumSource.albums() }
            .onFailure { SafeLog.w(TAG, "Could not read gallery albums", it) }
            .getOrDefault(emptyList())
            .sortedBy { it.name.lowercase() }

    override suspend fun prepareGalleryTopics(chatId: Long): AppResult<Int> =
        withContext(dispatchers.io) {
            if (!channelRepository.supportsTopics(chatId)) {
                return@withContext AppResult.Failure(
                    AppError.UnsupportedOperation(
                        "Choose a Telegram supergroup with Topics enabled."
                    )
                )
            }
            val albums = runCatching { albumSource.albums() }
                .onFailure { SafeLog.w(TAG, "Could not read gallery albums", it) }
                .getOrElse {
                    return@withContext AppResult.Failure(AppError.PermissionDenied())
                }
            var linked = 0
            for (album in albums) {
                val root = folderDao.allFolders(chatId).firstOrNull {
                    it.parentId == null && it.name.equals(album.name, ignoreCase = true)
                }
                val folderId = root?.id ?: when (
                    val created = fileRepository.createFolder(parentId = null, name = album.name)
                ) {
                    is AppResult.Success -> created.value.id
                    is AppResult.Failure -> {
                        SafeLog.w(TAG, "Could not create album folder ${album.name}")
                        continue
                    }
                }
                if (folderDao.byId(folderId)?.topicId != null ||
                    fileRepository.ensureFolderTopic(folderId) != null
                ) linked++
            }
            if (linked < albums.size) {
                AppResult.Failure(AppError.ForumTopicSetupIncomplete(linked, albums.size))
            } else {
                AppResult.Success(linked)
            }
        }

    private suspend fun setTransfers(sessionId: String, from: TransferState, to: TransferState) {
        for (transfer in transferDao.bySession(sessionId)) {
            if (transfer.state == from) {
                transferDao.setState(transfer.id, to, System.currentTimeMillis())
            }
        }
    }

    /**
     * A marker like .nomedia says how a gallery indexes a folder, not whether its contents matter,
     * so only the item itself is hidden.
     */
    private fun isHiddenName(file: File): Boolean = file.name.startsWith('.')

    /** Two selections can name the same file; the canonical path is what decides identity. */
    private fun canonicalOf(path: String): String =
        runCatching { File(path).canonicalPath }.getOrDefault(path)

    /// Root used when the user explicitly chooses all accessible storage.
    private fun defaultBackupRoots(): Set<String> =
        storagePaths.externalStorageRoot?.absolutePath?.let { setOf(it) } ?: emptySet()

    /** App-private data and the recycle bin are not user files. */
    private fun isSystemDirectory(dir: File, root: File): Boolean {
        if (dir.parentFile != root) return false
        return dir.name in SYSTEM_DIRECTORIES
    }

    private data class PlannedUpload(
        val file: File?,
        val media: MediaItem?,
        val folderId: String?,
        val recordKey: String?
    )

    private fun storageUnreadable(): Boolean {
        val root = storagePaths.externalStorageRoot ?: return false
        return root.exists() && root.listFiles() == null
    }

    companion object {
        private const val TAG = "BackupRepository"
        private const val ENQUEUE_BATCH = 500
        private const val VOLUME_MOUNT_ROOT = "/storage/"

        private val SYSTEM_DIRECTORIES = setOf("Android", ".Trash", ".trash", "LOST.DIR")
    }
}
