package com.drdisagree.teledrive.core.update

data class AppRelease(
    val version: String,
    val notes: String,
    val pageUrl: String,
    /**
     * The APK asset itself, so the download button hands over the installer instead of the release
     * page, which only lists sources for some visitors.
     */
    val downloadUrl: String = pageUrl,
    val sha256: String? = null
)
