package com.drdisagree.teledrive.desktop.update

import com.drdisagree.teledrive.core.update.AppRelease
import com.drdisagree.teledrive.presentation.platform.ReleaseInstaller
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class WindowsReleaseInstaller(private val closeApp: () -> Unit) : ReleaseInstaller {
    override suspend fun install(release: AppRelease) {
        withContext(Dispatchers.IO) {
            val digest = requireNotNull(release.sha256)
            require(digest.matches(Regex("[a-fA-F0-9]{64}")))
            require(release.version.matches(Regex("[0-9]+(\\.[0-9]+){2}")))
            val name = "TeleVault-${release.version}.msi"
            val expectedUrl = "https://github.com/danielprestes808-star/TeleVault/releases/download/v${release.version}/$name"
            require(release.downloadUrl == expectedUrl)
            val installer = Files.createTempFile("TeleVault-${release.version}-", ".msi")
            var launched = false
            try {
                val sha256 = MessageDigest.getInstance("SHA-256")
                val connection = URI(expectedUrl).toURL().openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 30_000
                    connection.readTimeout = 30_000
                    check(connection.responseCode == HttpURLConnection.HTTP_OK)
                    connection.inputStream.use { input ->
                        Files.newOutputStream(installer).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                check(total <= 1_073_741_824L)
                                sha256.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                check(sha256.digest().joinToString("") { "%02x".format(it) }.equals(digest, ignoreCase = true))
                val msiexec = Path.of(requireNotNull(System.getenv("SystemRoot")), "System32", "msiexec.exe")
                val process = ProcessBuilder(msiexec.toString(), "/i", installer.toString()).start()
                launched = true
                process.onExit().thenRun { runCatching { Files.deleteIfExists(installer) } }
            } finally {
                if (!launched) Files.deleteIfExists(installer)
            }
        }
        closeApp()
    }
}
