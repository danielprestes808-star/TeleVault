package com.drdisagree.teledrive.core.dedupe

import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.FileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateCleanerTest {

    @Test
    fun `two copies of the same hash collapse into one group keeping the oldest message`() {
        val groups = groupDuplicates(
            listOf(
                file(id = "b", hash = "abc", messageId = 20),
                file(id = "a", hash = "abc", messageId = 10)
            )
        )

        assertEquals(1, groups.size)
        assertEquals("a", groups.single().keep.id)
        assertEquals(listOf("b"), groups.single().duplicates.map { it.id })
        assertEquals(100, groups.single().wastedBytes)
    }

    @Test
    fun `files with different hashes are not duplicates`() {
        val groups = groupDuplicates(
            listOf(
                file(id = "a", hash = "abc", messageId = 10),
                file(id = "b", hash = "def", messageId = 11)
            )
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `files without a hash or without a message are ignored`() {
        val groups = groupDuplicates(
            listOf(
                file(id = "a", hash = null, messageId = 10),
                file(id = "b", hash = null, messageId = 11),
                file(id = "c", hash = "abc", messageId = null),
                file(id = "d", hash = "abc", messageId = null)
            )
        )
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `groups are ordered by the space they waste`() {
        val groups = groupDuplicates(
            listOf(
                file(id = "a1", hash = "small", messageId = 1, size = 10),
                file(id = "a2", hash = "small", messageId = 2, size = 10),
                file(id = "b1", hash = "big", messageId = 3, size = 900),
                file(id = "b2", hash = "big", messageId = 4, size = 900),
                file(id = "b3", hash = "big", messageId = 5, size = 900)
            )
        )

        assertEquals(listOf("big", "small"), groups.map { it.contentHash })
        assertEquals(1800, groups.first().wastedBytes)
    }

    @Test
    fun `the report sums copies and wasted space`() {
        val groups = groupDuplicates(
            listOf(
                file(id = "a1", hash = "abc", messageId = 1),
                file(id = "a2", hash = "abc", messageId = 2),
                file(id = "a3", hash = "abc", messageId = 3)
            )
        )
        val report = DuplicateReport(groups, skippedSplitFiles = 2)

        assertEquals(2, report.copyCount)
        assertEquals(200, report.wastedBytes)
        assertEquals(2, report.skippedSplitFiles)
    }

    private fun file(
        id: String,
        hash: String?,
        messageId: Long?,
        size: Long = 100,
        addedAt: Long = 1
    ) = FileEntity(
        id = id,
        folderId = null,
        name = "$id.jpg",
        sizeBytes = size,
        mimeType = "image/jpeg",
        category = FileCategory.IMAGE,
        localPath = null,
        contentHash = hash,
        chatId = 1,
        messageId = messageId,
        remoteFileId = null,
        remoteUniqueId = null,
        backupState = BackupState.BACKED_UP,
        createdAt = addedAt,
        modifiedAt = addedAt,
        addedAt = addedAt
    )
}
