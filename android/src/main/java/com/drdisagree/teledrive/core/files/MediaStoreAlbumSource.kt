package com.drdisagree.teledrive.core.files

import android.content.ContentUris
import android.content.Context
import android.os.Environment
import android.os.Build
import android.provider.MediaStore
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.media.MediaAlbum
import com.drdisagree.teledrive.core.media.MediaAlbumSource
import com.drdisagree.teledrive.core.media.MediaItem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the device gallery as albums, the same grouping the Photos app shows.
 *
 * Each album becomes one folder in the drive, so a folder holds the complete album already on the
 * phone and later scans only add what is new: the item's content URI is its identity.
 */
class MediaStoreAlbumSource(
    private val context: Context
) : MediaAlbumSource {

    override suspend fun albums(): List<MediaAlbum> = withContext(Dispatchers.IO) {
        val byAlbum = linkedMapOf<String, MutableList<MediaItem>>()
        for (collection in COLLECTIONS) {
            runCatching { readCollection(collection, byAlbum) }
                .onFailure { SafeLog.w(TAG, "Could not read $collection", it) }
        }
        byAlbum
            .filterValues { it.isNotEmpty() }
            .map { (album, items) -> MediaAlbum(album, items.sortedBy { it.modifiedAt }) }
            .sortedBy { it.name.lowercase() }
    }

    private fun readCollection(
        collection: android.net.Uri,
        into: MutableMap<String, MutableList<MediaItem>>
    ) {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.WIDTH)
            add(MediaStore.MediaColumns.HEIGHT)
            add(MediaStore.MediaColumns.DATE_TAKEN)
            add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.DURATION)
                add(MediaStore.MediaColumns.IS_PENDING)
            }
        }.toTypedArray()

        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.SIZE} > 0"
        } else {
            "${MediaStore.MediaColumns.SIZE} > 0"
        }

        context.contentResolver.query(
            collection,
            projection,
            selection,
            null,
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val widthColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
            val heightColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
            val takenColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
            val bucketColumn =
                cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val durationColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
            val dataColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
            val relativeColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            } else {
                -1
            }

            while (cursor.moveToNext()) {
                val name = cursor.getStringOrNull(nameColumn) ?: continue
                val mime = cursor.getStringOrNull(mimeColumn) ?: continue
                val album = folderNameFor(cursor.getStringOrNull(bucketColumn))
                val id = cursor.getLong(idColumn)
                val item = MediaItem(
                    key = ContentUris.withAppendedId(collection, id).toString(),
                    displayName = name,
                    sizeBytes = cursor.getLong(sizeColumn),
                    // MediaStore stores seconds here, while the rest of the app compares millis.
                    modifiedAt = cursor.getLong(modifiedColumn) * 1000L,
                    mimeType = mime,
                    width = cursor.getIntOrNull(widthColumn),
                    height = cursor.getIntOrNull(heightColumn),
                    durationMs = cursor.getIntOrNull(durationColumn)?.toLong()
                        ?.takeIf { it > 0 && mime.startsWith("video/") },
                    capturedAt = cursor.getLongOrNull(takenColumn)?.takeIf { it > 0 },
                    localPath = cursor.getStringOrNull(dataColumn)
                        ?: relativePathOf(cursor.getStringOrNull(relativeColumn), name)
                )
                into.getOrPut(album) { mutableListOf() }.add(item)
            }
        }
    }

    /** DATA is deprecated on Q and up, so the relative path rebuilds it when it is empty. */
    private fun relativePathOf(relativePath: String?, name: String): String? {
        if (relativePath.isNullOrBlank()) return null
        val root = Environment.getExternalStorageDirectory()?.absolutePath ?: return null
        return File(root, relativePath + name).absolutePath
    }

    /** The album name is the folder name, so a separator would split it into a subfolder. */
    private fun folderNameFor(bucket: String?): String {
        val cleaned = bucket
            ?.replace('/', '-')
            ?.replace('\\', '-')
            ?.trim()
            ?.trim('.')
            .orEmpty()
        return cleaned.ifEmpty { FALLBACK_ALBUM }
    }

    private fun android.database.Cursor.getStringOrNull(index: Int): String? =
        if (index >= 0 && !isNull(index)) getString(index) else null

    private fun android.database.Cursor.getIntOrNull(index: Int): Int? =
        if (index >= 0 && !isNull(index)) getInt(index) else null

    private fun android.database.Cursor.getLongOrNull(index: Int): Long? =
        if (index >= 0 && !isNull(index)) getLong(index) else null

    private companion object {
        const val TAG = "MediaStoreAlbumSource"
        const val FALLBACK_ALBUM = "Gallery"

        val COLLECTIONS = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
    }
}
