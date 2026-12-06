package com.drdisagree.teledrive.core.dedupe

import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.dao.BackupDao
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.entity.BackupRecordEntity
import com.drdisagree.teledrive.data.local.entity.FileEntity
import java.util.UUID

/** One hash with more than one live copy; [keep] is the oldest message of the group. */
data class DuplicateGroup(
    val contentHash: String,
    val sizeBytes: Long,
    val keep: FileEntity,
    val duplicates: List<FileEntity>
) {
    val wastedBytes: Long get() = sizeBytes * duplicates.size
}

data class DuplicateRemoval(
    val removed: Int,
    val failed: Int
) {
    val isEmpty: Boolean get() = removed == 0 && failed == 0
}

data class DuplicateReport(
    val groups: List<DuplicateGroup>,
    val skippedSplitFiles: Int
) {
    val copyCount: Int get() = groups.sumOf { it.duplicates.size }
    val wastedBytes: Long get() = groups.sumOf { it.wastedBytes }
    val isEmpty: Boolean get() = groups.isEmpty()
}

/**
 * Finds files that were uploaded more than once and deletes the extra copies from Telegram.
 *
 * The hash stored at upload time is what identifies content, so two files with the same bytes but
 * different names or folders still collapse into one group. Split uploads are left alone: their
 * message ids live in `file_parts` and removing them needs the whole part list, which this pass does
 * not walk.
 */
class DuplicateCleaner(
    private val telegramClient: TelegramClient,
    private val fileDao: FileDao,
    private val backupDao: BackupDao
) {

    suspend fun find(chatId: Long): DuplicateReport {
        val files = fileDao.liveHashed(chatId)
        return DuplicateReport(
            groups = groupDuplicates(files.filter { it.partCount <= 1 }),
            skippedSplitFiles = files.count { it.partCount > 1 }
        )
    }

    /**
     * Deletes the duplicates from Telegram and from the index, reporting each copy as it goes.
     *
     * The local file stays on the phone, so a record pointing at the kept copy is written first:
     * without it the next scan would see an unknown file and upload it again.
     */
    suspend fun remove(
        chatId: Long,
        groups: List<DuplicateGroup>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): DuplicateRemoval {
        val total = groups.sumOf { it.duplicates.size }
        var removed = 0
        var failed = 0
        var done = 0
        for (group in groups) {
            for (duplicate in group.duplicates) {
                done++
                val messageId = duplicate.messageId
                if (messageId == null || group.keep.chatId != chatId || duplicate.chatId != chatId ||
                    messageId == group.keep.messageId || duplicate.sizeBytes != group.keep.sizeBytes ||
                    fileDao.byId(group.keep.id)?.let { it.chatId == chatId && it.messageId == group.keep.messageId &&
                        it.contentHash == group.contentHash && it.trashedAt == null } != true) {
                    failed++
                    onProgress(done, total)
                    continue
                }
                val deleted = runCatching {
                    telegramClient.deleteMessages(chatId, listOf(messageId))
                }.onFailure {
                    SafeLog.w(TAG, "Could not delete ${duplicate.name}", it)
                }.isSuccess
                if (!deleted) {
                    failed++
                    onProgress(done, total)
                    continue
                }
                keepRecordOf(duplicate, group, chatId)
                fileDao.deleteByIds(listOf(duplicate.id))
                removed++
                onProgress(done, total)
            }
        }
        SafeLog.d(TAG, "Removed $removed duplicate copies in $chatId, $failed failed")
        return DuplicateRemoval(removed = removed, failed = failed)
    }

    private suspend fun keepRecordOf(
        duplicate: FileEntity,
        group: DuplicateGroup,
        chatId: Long
    ) {
        val path = duplicate.localPath ?: return
        runCatching {
            backupDao.upsertRecord(
                BackupRecordEntity(
                    id = UUID.randomUUID().toString(),
                    sourcePath = path,
                    fileId = group.keep.id,
                    sizeBytes = duplicate.sizeBytes,
                    modifiedAt = duplicate.modifiedAt,
                    contentHash = group.contentHash,
                    backedUpAt = System.currentTimeMillis(),
                    chatId = chatId
                )
            )
        }.onFailure { SafeLog.w(TAG, "Could not keep the record of $path", it) }
    }

    private companion object {
        const val TAG = "DuplicateCleaner"
    }
}

/**
 * Groups live files by hash, keeping the oldest message and listing the rest. A group with a single
 * copy is not a duplicate and is dropped.
 */
fun groupDuplicates(files: List<FileEntity>): List<DuplicateGroup> =
    files
        .filter { !it.contentHash.isNullOrBlank() && it.messageId != null }
        .groupBy { Triple(it.chatId, it.contentHash!!, it.sizeBytes) }
        .mapNotNull { (hash, group) ->
            if (group.size < 2) return@mapNotNull null
            val ordered = group.sortedWith(
                compareBy({ it.messageId ?: Long.MAX_VALUE }, { it.addedAt })
            )
            DuplicateGroup(
                contentHash = hash.second,
                sizeBytes = ordered.first().sizeBytes,
                keep = ordered.first(),
                duplicates = ordered.drop(1)
            )
        }
        .sortedByDescending { it.wastedBytes }
