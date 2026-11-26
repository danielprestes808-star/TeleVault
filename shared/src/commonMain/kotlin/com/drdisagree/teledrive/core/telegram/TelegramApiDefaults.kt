package com.drdisagree.teledrive.core.telegram

/**
 * Credentials the app ships with, so signing in never asks the user for an api_id or api_hash.
 *
 * Telegram ties an api_id to an application, not to an account, so one bundled pair works for
 * every user. These are the public Telegram Desktop values, the same ones TDLib-based clients
 * have shipped for years. Nothing secret is exposed by them: the account is still protected by
 * the Telegram login itself (QR confirmation, code and two-step password).
 *
 * A user who prefers their own application can still store a pair; anything stored wins over
 * these defaults.
 */
object TelegramApiDefaults {

    const val API_ID: Int = 2040

    const val API_HASH: String = "b18441a1ff607e10a989891a5462e627"

    val credentials: TelegramCredentials
        get() = TelegramCredentials(apiId = API_ID, apiHash = API_HASH)

    /** Custom credentials when the user stored some, the bundled pair otherwise. */
    fun resolve(stored: TelegramCredentials?): TelegramCredentials = stored ?: credentials
}
