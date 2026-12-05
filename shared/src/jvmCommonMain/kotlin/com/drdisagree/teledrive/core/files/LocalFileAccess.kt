package com.drdisagree.teledrive.core.files

import java.io.File

/**
 * Turns a stored location into something readable as a file.
 *
 * A gallery item keeps its content URI in `localPath`, because that is its stable identity, but an
 * upload needs bytes on disk: the Android side copies the stream into the cache and deletes it once
 * the transfer finishes.
 */
interface LocalFileAccess {

    fun isIndirect(path: String): Boolean

    suspend fun materialize(path: String): File?

    fun contentHash(path: String): String? = File(path).takeIf { it.isFile && it.canRead() }?.let(Hashing::sha256)

    /** Removes whatever [materialize] created; a plain path is left alone. */
    fun release(path: String, file: File?)

    companion object {
        const val CONTENT_SCHEME = "content://"
    }
}

/** Desktop paths already point at a real file, so nothing is copied. */
object PlainLocalFileAccess : LocalFileAccess {

    override fun isIndirect(path: String): Boolean =
        path.startsWith(LocalFileAccess.CONTENT_SCHEME)

    override suspend fun materialize(path: String): File? = File(path)

    override fun release(path: String, file: File?) = Unit
}
