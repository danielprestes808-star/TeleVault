package com.drdisagree.teledrive.presentation.channels

import com.drdisagree.teledrive.domain.model.DriveChannel
import com.drdisagree.teledrive.domain.model.DriveOrigin

internal fun inferredDestinations(
    drives: List<DriveChannel>,
    confirmed: Map<DriveOrigin, Long>
): Map<DriveOrigin, Long> = buildMap {
    putAll(confirmed)
    for (origin in listOf(DriveOrigin.MOBILE, DriveOrigin.COMPUTER)) {
        if (origin in this) continue
        val candidates = drives.filter { it.origin == origin && it.chatId !in values }
        (candidates.firstOrNull { it.isActive } ?: candidates.singleOrNull())?.let {
            put(origin, it.chatId)
        }
    }
}
