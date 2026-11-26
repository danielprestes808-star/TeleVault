package com.drdisagree.teledrive.core.common

/**
 * One place for the product name.
 *
 * The package name, database file and app-data directory keep their old identifiers on purpose:
 * they are internal, and renaming them would orphan every existing install. Only what a person
 * reads or sees in Telegram changes.
 */
object AppBrand {

    const val NAME: String = "TeleVault"

    /**
     * Names this app used before. Channels and folders carrying one of these are still recognised,
     * so an upgrade keeps finding the drive it created.
     */
    val LEGACY_NAMES: List<String> = listOf("TeleDrive")

    val allNames: List<String> = LEGACY_NAMES + NAME

    /** True when [title] is `NAME` or `NAME <label>`, under the current or a legacy name. */
    fun isDriveTitle(title: String): Boolean = allNames.any { name ->
        title == name || title.startsWith("$name ")
    }

    /** Strips any known brand prefix from a channel label. */
    fun stripPrefix(label: String): String {
        val trimmed = label.trim()
        val match = allNames.firstOrNull { name ->
            trimmed == name || trimmed.startsWith("$name ")
        } ?: return trimmed
        return trimmed.removePrefix(match).trim()
    }
}
