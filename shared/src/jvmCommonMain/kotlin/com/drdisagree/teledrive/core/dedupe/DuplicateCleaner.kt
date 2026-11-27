package com.drdisagree.teledrive.core.dedupe

import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.entity.FileEntity

/** One hash with more than one live copy; [keep] is the oldest message of the group. */
data class DuplicateGroup(
    val contentHash: String,
    val sizeBytes: Long,
    val keep: FileEntity,
    val duplicates: List<FileEntity>
) {
    val wastedBytes: Long get() = sizeBytes * duplicates.size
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
    private val fileDao: FileDao
) {

    suspend fun find(chatId: Long): DuplicateReport {
        val files = fileDao.liveHashed(chatId)
        return DuplicateReport(
            groups = groupDuplicates(files.filter { it.partCount <= 1 }),
            skippedSplitFiles = files.count { it.partCount > 1 }
        )
    }

    /** Deletes the duplicates remotely and then locally, returning how many copies went away. */
    suspend fun remove(chatId: Long, groups: List<DuplicateGroup>): Int {
        var removed = 0
        for (group in groups) {
            for (duplicate in group.duplicates) {
                val messageId = duplicate.messageId ?: continue
                val deleted = runCatching {
                    telegramClient.deleteMessages(chatId, listOf(messageId))
                }.onFailure {
                    SafeLog.w(TAG, "Could not delete ${duplicate.name}", it)
                }.isSuccess
                if (!deleted) continue
                fileDao.deleteByIds(listOf(duplicate.id))
                removed++
            }
        }
        SafeLog.d(TAG, "Removed $removed duplicate copies in $chatId")
        return removed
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
        .groupBy { it.contentHash!! }
        .mapNotNull { (hash, group) ->
            if (group.size < 2) return@mapNotNull null
            val ordered = group.sortedWith(
                compareBy({ it.messageId ?: Long.MAX_VALUE }, { it.addedAt })
            )
            DuplicateGroup(
                contentHash = hash,
                sizeBytes = ordered.first().sizeBytes,
                keep = ordered.first(),
                duplicates = ordered.drop(1)
            )
        }
        .sortedByDescending { it.wastedBytes }
