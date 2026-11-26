package com.drdisagree.teledrive.core.telegram

data class StorageChannel(
    val chatId: Long,
    val title: String,
    val documentCount: Int,
    val photoPath: String? = null,
    /** True when the drive is a forum supergroup, so top-level folders can own topics. */
    val isForum: Boolean = false
)
