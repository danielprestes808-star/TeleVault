package com.drdisagree.teledrive.presentation.platform

interface StandardFolderPaths {

    val camera: String?

    val pictures: String?

    val movies: String?

    /** Every standard folder that holds pictures or videos, for the one-tap gallery backup. */
    val mediaFolders: List<String>

    val downloads: String?

    val screenshots: String?

    val whatsappImages: String?

    val whatsappVideo: String?

    val telegram: String?
}
