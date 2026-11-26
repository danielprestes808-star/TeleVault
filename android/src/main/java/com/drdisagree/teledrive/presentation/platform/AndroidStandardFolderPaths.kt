package com.drdisagree.teledrive.presentation.platform

import com.drdisagree.teledrive.core.files.StandardBackupFolder

class AndroidStandardFolderPaths : StandardFolderPaths {

    override val camera: String
        get() = StandardBackupFolder.CAMERA.path

    override val pictures: String
        get() = StandardBackupFolder.PICTURES.path

    override val movies: String
        get() = StandardBackupFolder.MOVIES.path

    override val mediaFolders: List<String>
        get() = StandardBackupFolder.mediaFolders().map { it.path }

    override val downloads: String
        get() = StandardBackupFolder.DOWNLOADS.path

    override val screenshots: String
        get() = StandardBackupFolder.SCREENSHOTS.path

    override val whatsappImages: String
        get() = StandardBackupFolder.WHATSAPP_IMAGES.path

    override val whatsappVideo: String
        get() = StandardBackupFolder.WHATSAPP_VIDEO.path

    override val telegram: String
        get() = StandardBackupFolder.TELEGRAM.path
}
