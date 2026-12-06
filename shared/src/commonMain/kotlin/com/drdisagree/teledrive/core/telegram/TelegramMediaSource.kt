package com.drdisagree.teledrive.core.telegram

data class TelegramMediaSource(val chatId: Long, val title: String, val isSavedMessages: Boolean, val isOwnedChannel: Boolean = false, val isOwnedPrivateChannel: Boolean = false)
