package com.drdisagree.teledrive.core.update

import com.drdisagree.teledrive.core.common.AppBrand
import com.drdisagree.teledrive.core.common.SafeLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/** Platform installer shape used when picking an asset from a GitHub release. */
enum class UpdateTarget {
    ANDROID,
    WINDOWS,
    MACOS,
    LINUX,
    OTHER;

    companion object {
        fun detect(): UpdateTarget {
            val vm = System.getProperty("java.vm.name").orEmpty().lowercase()
            val vendor = System.getProperty("java.vendor").orEmpty().lowercase()
            if ("dalvik" in vm || "android" in vendor) return ANDROID
            val os = System.getProperty("os.name").orEmpty().lowercase()
            return when {
                "win" in os -> WINDOWS
                "mac" in os || "darwin" in os -> MACOS
                "nux" in os || "nix" in os -> LINUX
                else -> OTHER
            }
        }
    }
}

/**
 * An anonymous read of a public endpoint, so a check reveals no more than visiting the releases
 * page.
 */
class UpdateChecker(
    private val currentVersion: String,
    private val target: UpdateTarget = UpdateTarget.detect()
) {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun newerRelease(): AppRelease? = withContext(Dispatchers.IO) {
        val payload = runCatching { fetchLatest() }
            .onFailure { SafeLog.w(TAG, "Update check failed", it) }
            .getOrNull()
            ?: return@withContext null

        parseRelease(payload)
    }

    internal fun parseRelease(payload: String): AppRelease? {
        val release = runCatching {
            json.decodeFromString(GitHubRelease.serializer(), payload)
        }.getOrNull() ?: return null

        if (release.draft || release.preRelease) return null
        val latest = release.tag.removePrefix("v").trim()
        if (!isNewer(latest, currentVersion)) return null

        val asset = release.asset(target)
        return AppRelease(
            version = latest,
            notes = release.body.orEmpty().trim(),
            pageUrl = release.pageUrl,
            downloadUrl = asset?.downloadUrl ?: release.pageUrl,
            sha256 = asset?.digest?.takeIf { it.matches(Regex("sha256:[a-fA-F0-9]{64}")) }?.substringAfter(':')
        )
    }

    private fun GitHubRelease.asset(target: UpdateTarget): GitHubAsset? = when (target) {
        UpdateTarget.ANDROID -> apkAsset()
        UpdateTarget.WINDOWS -> firstAssetWithExtension(".msi")
        UpdateTarget.MACOS -> firstAssetWithExtension(".dmg")
        UpdateTarget.LINUX, UpdateTarget.OTHER -> null
    }

    /** The universal build installs everywhere, so it wins over the per-ABI splits. */
    private fun GitHubRelease.apkAsset(): GitHubAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null
        return apks.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?: apks.first()
    }

    private fun GitHubRelease.firstAssetWithExtension(extension: String): GitHubAsset? =
        assets.firstOrNull { it.name.endsWith(extension, ignoreCase = true) }

    private fun fetchLatest(): String {
        val connection = (URL(RELEASES_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                error("HTTP ${connection.responseCode}")
            }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** Compares dotted numbers so 1.10 counts as newer than 1.9. */
    private fun isNewer(candidate: String, current: String): Boolean {
        val left = candidate.numbers()
        val right = current.removePrefix("v").numbers()
        if (left.isEmpty()) return false
        for (index in 0 until maxOf(left.size, right.size)) {
            val a = left.getOrElse(index) { 0 }
            val b = right.getOrElse(index) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    private fun String.numbers(): List<Int> = split('.', '-', '_')
        .mapNotNull { part -> part.takeWhile(Char::isDigit).toIntOrNull() }

    private companion object {
        const val TAG = "UpdateChecker"
        val RELEASES_URL: String = AppLinks.LATEST_RELEASE_API
        val USER_AGENT: String = AppBrand.NAME
        const val TIMEOUT_MS = 15_000
    }
}
