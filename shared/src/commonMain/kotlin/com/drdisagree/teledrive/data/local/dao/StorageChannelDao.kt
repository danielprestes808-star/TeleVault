package com.drdisagree.teledrive.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.drdisagree.teledrive.data.local.entity.StorageChannelEntity
import com.drdisagree.teledrive.data.local.entity.FileEntity
import kotlinx.coroutines.flow.Flow

data class BackupRootEvidence(val rootId: String, val origin: String)

@Dao
interface StorageChannelDao {

    @Query("""WITH RECURSIVE tree(id, rootId) AS (
        SELECT id, id FROM folders WHERE chatId = :chatId AND parentId IS NULL AND trashedAt IS NULL
        UNION SELECT f.id, t.rootId FROM folders f JOIN tree t ON f.parentId = t.id
        WHERE f.chatId = :chatId AND f.trashedAt IS NULL)
        SELECT DISTINCT t.rootId, CASE WHEN b.sourcePath LIKE '/storage/%' OR b.sourcePath LIKE '/sdcard/%'
        OR b.sourcePath LIKE 'content://%' THEN 'MOBILE' ELSE 'COMPUTER' END AS origin
        FROM tree t JOIN files f ON f.folderId = t.id JOIN backup_records b ON b.fileId = f.id
        WHERE b.chatId = :chatId AND f.chatId = :chatId AND f.trashedAt IS NULL AND
        (b.sourcePath LIKE '/storage/%' OR b.sourcePath LIKE '/sdcard/%' OR b.sourcePath LIKE 'content://%'
        OR substr(b.sourcePath, 1, 2) = char(92, 92) OR b.sourcePath GLOB '[A-Za-z]:*' OR b.sourcePath LIKE '/Users/%' OR b.sourcePath LIKE '/home/%')""")
    suspend fun backupRootEvidence(chatId: Long): List<BackupRootEvidence>

    @Query("""SELECT * FROM files WHERE chatId = :chatId AND messageId IS NOT NULL
        AND backupState = 'BACKED_UP' AND category IN ('IMAGE', 'VIDEO')
        AND trashedAt IS NULL AND isHidden = 0 AND isArchived = 0
        ORDER BY messageId DESC, id LIMIT 3""")
    fun recentBackupMedia(chatId: Long): Flow<List<FileEntity>>

    @Query("""SELECT MAX(messageId) FROM files WHERE chatId = :chatId
        AND backupState = 'BACKED_UP' AND trashedAt IS NULL""")
    fun latestBackedUpMessage(chatId: Long): Flow<Long?>

    @Query("""SELECT DISTINCT chatId FROM backup_records WHERE chatId IS NOT NULL AND
        (sourcePath LIKE '/storage/%' OR sourcePath LIKE '/sdcard/%' OR sourcePath LIKE 'content://%')""")
    suspend fun phoneBackupDrives(): List<Long>

    @Query("SELECT MAX(backedUpAt) FROM backup_records WHERE chatId = :chatId")
    fun lastRecordedBackup(chatId: Long): Flow<Long?>


    @Query("SELECT * FROM storage_channels ORDER BY lastOpenedAt DESC")
    fun observeAll(): Flow<List<StorageChannelEntity>>

    @Query("SELECT * FROM storage_channels ORDER BY lastOpenedAt DESC")
    suspend fun all(): List<StorageChannelEntity>

    @Query("SELECT * FROM storage_channels WHERE chatId = :chatId")
    suspend fun byId(chatId: Long): StorageChannelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(channel: StorageChannelEntity)

    @Query("UPDATE storage_channels SET title = :title WHERE chatId = :chatId")
    suspend fun setTitle(chatId: Long, title: String)

    @Query("UPDATE storage_channels SET albumSettings = :settings WHERE chatId = :chatId")
    suspend fun setAlbumSettings(chatId: Long, settings: String)

    @Query("UPDATE storage_channels SET backupFolders = :folders WHERE chatId = :chatId")
    suspend fun setBackupFolders(chatId: Long, folders: String)

    @Query("UPDATE storage_channels SET backupAllStorage = :enabled WHERE chatId = :chatId")
    suspend fun setBackupAllStorage(chatId: Long, enabled: Boolean)

    @Query("UPDATE storage_channels SET remoteFileCount = :count WHERE chatId = :chatId")
    suspend fun setRemoteFileCount(chatId: Long, count: Int)

    @Query("UPDATE storage_channels SET defaultsSeeded = 1 WHERE chatId = :chatId")
    suspend fun markDefaultsSeeded(chatId: Long)

    @Query("UPDATE storage_channels SET photoPath = :path WHERE chatId = :chatId")
    suspend fun setPhotoPath(chatId: Long, path: String?)

    @Query("UPDATE storage_channels SET lastOpenedAt = :openedAt WHERE chatId = :chatId")
    suspend fun touch(chatId: Long, openedAt: Long)

    @Query("DELETE FROM storage_channels WHERE chatId = :chatId")
    suspend fun delete(chatId: Long)

    @Query("DELETE FROM files WHERE chatId = :chatId")
    suspend fun deleteFiles(chatId: Long)

    @Query("DELETE FROM folders WHERE chatId = :chatId")
    suspend fun deleteFolders(chatId: Long)

    @Query("SELECT COUNT(*) FROM files WHERE chatId = :chatId AND trashedAt IS NULL")
    suspend fun fileCount(chatId: Long): Int

    @Query(
        """SELECT COALESCE(SUM(sizeBytes), 0) FROM files
           WHERE chatId = :chatId AND trashedAt IS NULL AND messageId IS NOT NULL"""
    )
    suspend fun storedBytes(chatId: Long): Long
}
