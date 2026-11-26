package com.drdisagree.teledrive.core.telegram

/**
 * A forum topic. In a forum drive a top-level folder owns one topic, so the folder shows up in
 * Telegram as a real topic instead of only as a path inside a file caption.
 */
data class ForumTopic(
    val chatId: Long,
    val topicId: Int,
    val name: String,
    val isGeneral: Boolean = false,
    val isClosed: Boolean = false
)
