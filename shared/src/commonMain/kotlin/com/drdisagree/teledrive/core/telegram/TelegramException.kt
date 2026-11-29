package com.drdisagree.teledrive.core.telegram

/** [retryAfterSeconds] is set for FLOOD_WAIT (429) errors. */
class TelegramException(
    val code: Int,
    override val message: String,
    val retryAfterSeconds: Int? = null
) : Exception(message) {

    val isRateLimit: Boolean get() = code == 429

    val isChannelLimit: Boolean
        get() = message.contains("CHANNELS_TOO_MUCH", ignoreCase = true) ||
                message.contains("too many chats", ignoreCase = true) ||
                message.contains("Too much chats", ignoreCase = true)

    val isUserRestricted: Boolean
        get() = code == 406 && (message.contains("USER_RESTRICTED", ignoreCase = true) ||
                message.contains("can't create channels or chats", ignoreCase = true))

    val isNetworkFailure: Boolean
        get() = code == 500 && message.contains(
            "network",
            ignoreCase = true
        )

    /**
     * A forum topic that was deleted, closed or moved makes every upload into that folder fail, so
     * the caller retries in the chat's general topic instead of failing the file forever.
     */
    val isTopicFailure: Boolean
        get() = code == 400 && (
                message.contains("TOPIC", ignoreCase = true) ||
                        message.contains("MESSAGE_THREAD", ignoreCase = true)
                )

    companion object {
        private val floodWaitRegex = Regex("retry after (\\d+)", RegexOption.IGNORE_CASE)

        fun from(code: Int, message: String): TelegramException {
            val retryAfter = if (code == 429) {
                floodWaitRegex.find(message)?.groupValues?.get(1)?.toIntOrNull()
            } else null
            return TelegramException(code, message, retryAfter)
        }
    }
}
