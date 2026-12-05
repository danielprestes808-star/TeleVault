package com.drdisagree.teledrive.domain.model

import com.drdisagree.teledrive.core.common.AppBrand

/** A stable suffix in the Telegram title travels with a managed drive to every client. */
enum class DriveOrigin(private val suffix: String) {
    MOBILE(" · Mobile"),
    COMPUTER(" · PC"),
    UNCLASSIFIED("");

    fun tagged(title: String): String = visibleTitle(title) + suffix

    fun title(label: String, maxLabelLength: Int): String {
        val clean = visibleTitle(AppBrand.stripPrefix(label)).take(maxLabelLength - suffix.length)
        val base = listOf(AppBrand.NAME, clean).filter(String::isNotBlank).joinToString(" ")
        return base + suffix
    }

    companion object {
        fun hasExplicitOrigin(title: String): Boolean =
            entries.any { it.suffix.isNotEmpty() && title.endsWith(it.suffix, ignoreCase = true) }

        fun fromTitle(title: String): DriveOrigin {
            val label = AppBrand.stripPrefix(title)
            return when {
                title.endsWith(COMPUTER.suffix, ignoreCase = true) ||
                    label.equals("Backup do PC", ignoreCase = true) ||
                    label.equals("PC backup", ignoreCase = true) -> COMPUTER
                title.endsWith(MOBILE.suffix, ignoreCase = true) -> MOBILE
                else -> UNCLASSIFIED
            }
        }

        fun visibleTitle(title: String): String {
            val suffix = entries.firstOrNull {
                it.suffix.isNotEmpty() && title.endsWith(it.suffix, ignoreCase = true)
            }?.suffix ?: return title.trim()
            return title.dropLast(suffix.length).trimEnd()
        }
    }
}
