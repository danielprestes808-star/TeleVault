package com.drdisagree.teledrive.domain.model

import kotlinx.serialization.Serializable

/**
 * Per-album backup policy. A missing entry means the album is backed up on any network, so a drive
 * created before this existed keeps behaving the same.
 */
@Serializable
data class AlbumPolicy(
    val enabled: Boolean = true,
    val wifiOnly: Boolean = false
)
