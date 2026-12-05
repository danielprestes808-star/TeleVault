package com.drdisagree.teledrive.desktop.files

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.data.mapper.toEntity
import java.lang.reflect.Proxy
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorerMountTest {
    @Test
    fun `mounted drive remains readable after browsing another drive and blocks writes`() {
        val local = Files.createTempFile("televault-dav-test", ".txt")
        try {
            Files.writeString(local, "0123456789")
            val file = DriveFile(
                id = "file", folderId = null, name = "anexo & teste.txt", sizeBytes = 10,
                mimeType = "text/plain", category = FileCategory.DOCUMENT,
                localPath = local.toString(), contentHash = null, chatId = 42, messageId = null,
                remoteFileId = null, remoteUniqueId = null, backupState = BackupState.NONE,
                isHidden = false, isArchived = false, isFavorite = false, isEncrypted = false,
                width = null, height = null, durationMs = null, trashedAt = null,
                createdAt = 0, modifiedAt = 0, addedAt = 0
            )
            val preferences = MutableStateFlow(UserPreferences(storageChatId = 42))
            fun fixture() = ExplorerMount(
                driveId = 42,
                files = fake { name ->
                    when (name) {
                        "observeFolders" -> flowOf(emptyList<Any>())
                        "observeFiles" -> flowOf(listOf(file))
                        else -> error(name)
                    }
                },
                settings = fake { name -> if (name == "getPreferences") preferences else error(name) },
                telegram = fake { name ->
                    if (name == "getAuthState") MutableStateFlow(TelegramAuthState.Ready) else error(name)
                },
                documentsDao = fake { flowOf(listOf(file.toEntity())) },
                foldersDao = fake { flowOf(emptyList<Any>()) },
                parts = fake { error(it) },
                crypto = StreamCrypto(),
                keys = fake { error(it) },
                transfers = fake { error(it) },
                trash = fake { error(it) },
                storage = fake { error(it) },
                writable = true
            )
            fixture().use { mount ->
                val root = mount.startServer()
                val listing = request(root, "PROPFIND")
                assertEquals(207, listing.statusCode())
                assertTrue(listing.body().contains("anexo%20&amp;%20teste.txt"))
                val document = root.resolve("anexo%20&%20teste.txt")
                val range = request(document, "GET", "bytes=2-5")
                assertEquals(206, range.statusCode())
                assertEquals("2345", range.body())
                assertEquals("bytes 2-5/10", range.headers().firstValue("Content-Range").orElseThrow())
                assertEquals(416, request(document, "GET", "bytes=30-").statusCode())
                preferences.value = UserPreferences(storageChatId = 43)
                assertEquals("0123456789", request(document, "GET").body())
                assertEquals(403, request(document, "DELETE").statusCode())
            }
            if (System.getenv("TELEVAULT_TEST_WIN_MOUNT") == "1") {
                preferences.value = UserPreferences(storageChatId = 42)
                val letter = ('Z' downTo 'D').first { !File("$it:\\").exists() }
                fixture().use { mount ->
                    val process = mount.start(letter)
                    val root = Path.of("$letter:\\")
                    for (attempt in 1..100) {
                        if (!process.isAlive || Files.isDirectory(root)) break
                        Thread.sleep(100)
                    }
                    assertTrue("WinFsp drive was not mounted", Files.isDirectory(root))
                    assertEquals("0123456789", Files.readString(root.resolve(file.name)))
                    preferences.value = UserPreferences(storageChatId = 43)
                    Thread.sleep(11_000) // Outlast the directory cache before reading again.
                    assertTrue(process.isAlive)
                    assertEquals("0123456789", Files.readString(root.resolve(file.name)))
                }
            }
        } finally {
            Files.deleteIfExists(local)
        }
    }

    private fun request(uri: URI, method: String, range: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(uri).method(method, HttpRequest.BodyPublishers.noBody())
        if (range != null) request.header("Range", range)
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private inline fun <reified T> fake(crossinline invoke: (String) -> Any): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            invoke(method.name)
        } as T
}
