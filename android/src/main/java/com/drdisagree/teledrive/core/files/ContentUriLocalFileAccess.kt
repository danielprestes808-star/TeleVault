package com.drdisagree.teledrive.core.files

import android.content.Context
import android.net.Uri
import com.drdisagree.teledrive.core.common.SafeLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A gallery item is stored as a content URI, so an upload copies its bytes into the cache first and
 * removes the copy once the transfer ends.
 */
class ContentUriLocalFileAccess(
    private val context: Context,
    private val storagePaths: AppStoragePaths
) : LocalFileAccess {

    override fun isIndirect(path: String): Boolean =
        path.startsWith(LocalFileAccess.CONTENT_SCHEME)

    override suspend fun materialize(path: String): File? = withContext(Dispatchers.IO) {
        if (!isIndirect(path)) return@withContext File(path)
        val directory = stagingDirectory()
        val name = Uri.parse(path).lastPathSegment ?: System.nanoTime().toString()
        val target = File(directory, "${System.nanoTime()}-$name")
        runCatching {
            val input = context.contentResolver.openInputStream(Uri.parse(path))
                ?: error("No stream for $path")
            input.use { source ->
                target.outputStream().buffered().use { sink -> source.copyTo(sink) }
            }
        }.onFailure { SafeLog.w(TAG, "Could not read a gallery item", it) }
            .getOrNull()
            ?: return@withContext null
        target.takeIf { it.length() > 0 }
    }

    override fun contentHash(path: String): String? = if (isIndirect(path)) {
        runCatching { context.contentResolver.openInputStream(Uri.parse(path))?.let(Hashing::sha256) }.getOrNull()
    } else super.contentHash(path)

    override fun release(path: String, file: File?) {
        val target = file ?: return
        if (target.absolutePath.startsWith(stagingDirectory().absolutePath)) target.delete()
    }

    private fun stagingDirectory(): File =
        File(storagePaths.cacheDir, STAGING).apply { mkdirs() }

    private companion object {
        const val TAG = "ContentUriLocalFileAccess"
        const val STAGING = "media-staging"
    }
}
