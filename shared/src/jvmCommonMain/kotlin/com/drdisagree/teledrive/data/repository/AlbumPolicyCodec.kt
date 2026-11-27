package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.domain.model.AlbumPolicy
import kotlinx.serialization.json.Json

/** Stores the per-album policies of a drive in one column, so no extra table is needed. */
object AlbumPolicyCodec {

    private val json = Json { ignoreUnknownKeys = true }

    fun decode(text: String): Map<String, AlbumPolicy> {
        if (text.isBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, AlbumPolicy>>(text)
        }.getOrDefault(emptyMap())
    }

    /** Defaults are dropped, so an untouched drive keeps an empty column. */
    fun encode(policies: Map<String, AlbumPolicy>): String {
        val meaningful = policies.filterValues { it != AlbumPolicy() }
        if (meaningful.isEmpty()) return ""
        return runCatching {
            json.encodeToString(meaningful)
        }.getOrDefault("")
    }
}
