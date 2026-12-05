package com.drdisagree.teledrive.domain.model

data class ExistingForum(
    val chatId: Long,
    val title: String,
    val registered: Boolean = false
)
