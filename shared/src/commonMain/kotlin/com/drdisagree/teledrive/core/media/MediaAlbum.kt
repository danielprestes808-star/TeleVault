package com.drdisagree.teledrive.core.media

/**
 * One picture or video as the device's gallery sees it.
 *
 * [key] is the gallery's own identity for the item (a MediaStore content URI on Android), which is
 * also the dedup key stored in `backup_records`, so a re-scan never uploads the same media twice
 * even when its file name or folder changes.
 */
data class MediaItem(
    val key: String,
    val displayName: String,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val mimeType: String,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val capturedAt: Long? = null,
    /**
     * Where the file lives on disk, when the platform knows. The folder walk uses it to skip what
     * the album pipeline already covers, so one photo is never planned twice under two identities.
     */
    val localPath: String? = null
)

/** A gallery album, which becomes one folder in the drive and one topic in a forum drive. */
data class MediaAlbum(
    val name: String,
    val items: List<MediaItem>
)

/**
 * Enumerates gallery albums. Only Android has them; the desktop build resolves [NoMediaAlbums] and
 * the file walk stays the only source.
 */
interface MediaAlbumSource {

    suspend fun albums(): List<MediaAlbum>
}

object NoMediaAlbums : MediaAlbumSource {

    override suspend fun albums(): List<MediaAlbum> = emptyList()
}
