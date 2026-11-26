package com.drdisagree.teledrive.core.files

import android.os.Environment
import com.drdisagree.teledrive.resources.Res
import com.drdisagree.teledrive.resources.backup_folder_camera
import com.drdisagree.teledrive.resources.backup_folder_documents
import com.drdisagree.teledrive.resources.backup_folder_downloads
import com.drdisagree.teledrive.resources.backup_folder_movies
import com.drdisagree.teledrive.resources.backup_folder_pictures
import com.drdisagree.teledrive.resources.backup_folder_screenshots
import com.drdisagree.teledrive.resources.backup_folder_telegram
import com.drdisagree.teledrive.resources.backup_folder_whatsapp_images
import com.drdisagree.teledrive.resources.backup_folder_whatsapp_video
import org.jetbrains.compose.resources.StringResource

/**
 * Resolved at runtime because the external storage root differs per device.
 *
 * The list is what Settings shows as one-tap toggles, so a gallery backup like Drive's is a matter
 * of turning on the folders that hold pictures and videos.
 */
enum class StandardBackupFolder(
    val labelRes: StringResource,
    private val segments: List<String>
) {
    CAMERA(Res.string.backup_folder_camera, listOf(Environment.DIRECTORY_DCIM)),
    PICTURES(Res.string.backup_folder_pictures, listOf(Environment.DIRECTORY_PICTURES)),
    MOVIES(Res.string.backup_folder_movies, listOf(Environment.DIRECTORY_MOVIES)),
    DOWNLOADS(Res.string.backup_folder_downloads, listOf(Environment.DIRECTORY_DOWNLOADS)),
    DOCUMENTS(Res.string.backup_folder_documents, listOf(Environment.DIRECTORY_DOCUMENTS)),
    SCREENSHOTS(
        Res.string.backup_folder_screenshots,
        listOf(Environment.DIRECTORY_PICTURES, "Screenshots")
    ),
    WHATSAPP_IMAGES(
        Res.string.backup_folder_whatsapp_images,
        listOf("WhatsApp", "Media", "WhatsApp Images")
    ),
    WHATSAPP_VIDEO(
        Res.string.backup_folder_whatsapp_video,
        listOf("WhatsApp", "Media", "WhatsApp Video")
    ),
    TELEGRAM(Res.string.backup_folder_telegram, listOf("Telegram"));

    val path: String
        get() = segments.drop(1).fold(
            Environment.getExternalStoragePublicDirectory(segments.first()).absolutePath
        ) { parent, segment -> "$parent/$segment" }

    companion object {
        fun pathsOf(vararg folders: StandardBackupFolder): Set<String> =
            folders.map { it.path }.toSet()

        fun isStandard(path: String): Boolean = entries.any { it.path == path }

        /** Every folder that holds pictures or videos, which is what a gallery backup covers. */
        fun mediaFolders(): List<StandardBackupFolder> = listOf(
            CAMERA,
            SCREENSHOTS,
            PICTURES,
            MOVIES,
            WHATSAPP_IMAGES,
            WHATSAPP_VIDEO,
            TELEGRAM
        )
    }
}
