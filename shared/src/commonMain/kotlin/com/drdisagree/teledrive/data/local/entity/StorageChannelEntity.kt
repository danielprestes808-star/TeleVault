package com.drdisagree.teledrive.data.local.entity

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.PrimaryKey

/** Files and folders carry the owning chatId, so several drives share one database. */
@Entity(tableName = "storage_channels")
data class StorageChannelEntity(
    @PrimaryKey val chatId: Long,
    val title: String,
    val backupFolders: String = "",
    @ColumnInfo(defaultValue = "1") val backupAllStorage: Boolean = true,
    @ColumnInfo(defaultValue = "0") val isImported: Boolean = false,
    /** JSON of album name -> policy; empty keeps every album on. */
    val albumSettings: String = "",
    val photoPath: String? = null,
    /** Set once the starting exclusions were added, so removals stay removed. */
    val defaultsSeeded: Boolean = false,
    val remoteFileCount: Int = 0,
    val addedAt: Long,
    val lastOpenedAt: Long
)
