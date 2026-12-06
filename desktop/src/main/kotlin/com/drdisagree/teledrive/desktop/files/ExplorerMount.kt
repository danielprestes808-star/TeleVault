package com.drdisagree.teledrive.desktop.files

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.FileNameUtils
import com.drdisagree.teledrive.core.crypto.CryptoKeys
import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.crypto.WrappedKeyRepository
import com.drdisagree.teledrive.core.media.MediaByteSource
import com.drdisagree.teledrive.core.media.MediaPart
import com.drdisagree.teledrive.core.media.PartedMediaByteSource
import com.drdisagree.teledrive.core.media.TelegramMediaByteSource
import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.FileQueryBuilder
import com.drdisagree.teledrive.data.mapper.toDomain
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.dao.FolderDao
import com.drdisagree.teledrive.data.local.dao.FilePartDao
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.FileQuerySpec
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.domain.repository.TrashRepository
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class MountFailure { RCLONE_MISSING, WINFSP_MISSING, LETTER_IN_USE, START_FAILED }
internal class MountException(val failure: MountFailure) : IllegalStateException(failure.name)

internal class ExplorerMount(
    private val driveId: Long,
    private val files: FileRepository,
    private val settings: SettingsRepository,
    private val telegram: TelegramClient,
    private val parts: FilePartDao,
    private val documentsDao: FileDao,
    private val foldersDao: FolderDao,
    private val crypto: StreamCrypto,
    private val keys: WrappedKeyRepository,
    private val transfers: TransferRepository,
    private val trash: TrashRepository,
    private val storage: AppStoragePaths,
    private val writable: Boolean
) : AutoCloseable {
    private data class Entry(val name: String, val folderId: String?, val file: DriveFile? = null)

    private val prefix = "/${UUID.randomUUID()}/"
    private val executor = Executors.newFixedThreadPool(4)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 16)
    private var process: Process? = null
    private val mutations = Mutex()
    // Only remote, unencrypted objects have reusable Explorer previews.
    private val previews = object : LinkedHashMap<String, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > 256
    }
    fun clearPreviews() = synchronized(previews) { previews.clear() }
    fun previewBytes() = synchronized(previews) { previews.values.sumOf { it.size.toLong() } }


    internal class Running(private val alive: () -> Boolean, val native: Boolean) {
        val isAlive get() = alive()
    }

    private var nativeLetter: Char? = null

    fun start(letter: Char): Running {
        require(letter in 'D'..'Z')
        if (Files.exists(Path.of("$letter:\\"))) throw MountException(MountFailure.LETTER_IN_USE)
        val executable = findRclone()
        val winFspInstalled = sequenceOf("ProgramFiles(x86)", "ProgramFiles")
            .mapNotNull(System::getenv)
            .any { Files.isRegularFile(Path.of(it, "WinFsp", "bin", "winfsp-x64.dll")) }
        val url = startServer()
        if (!winFspInstalled) {
            val result = netUse("$letter:", url.toString(), "/persistent:no")
            if (result != 0) throw MountException(MountFailure.WINFSP_MISSING)
            nativeLetter = letter
            return Running({ nativeLetter == letter && java.io.File("$letter:\\").isDirectory }, native = true)
        }
        if (executable == null) throw MountException(MountFailure.RCLONE_MISSING)
        val command = mutableListOf(
            executable.toString(), "mount", ":webdav:", "$letter:", "--webdav-vendor", "other",
            "--vfs-cache-mode", "off", "--dir-cache-time", "10s", "--volname", "TeleVault"
        )
        if (!writable) command.add("--read-only")
        val mounted = ProcessBuilder(command).apply {
            environment()["RCLONE_WEBDAV_URL"] = url.toString()
            redirectErrorStream(true)
            redirectOutput(ProcessBuilder.Redirect.DISCARD)
        }.start().also { process = it }
        return Running({ mounted.isAlive }, native = false)
    }

    private fun netUse(vararg args: String): Int {
        val net = Path.of(System.getenv("SystemRoot"), "System32", "net.exe")
        val command = ProcessBuilder(listOf(net.toString(), "use") + args)
            .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        command.outputStream.close()
        if (command.waitFor(12, java.util.concurrent.TimeUnit.SECONDS)) return command.exitValue()
        command.destroyForcibly()
        return -1
    }

    private fun findRclone(): Path? {
        val bundled = System.getProperty("compose.application.resources.dir")
            ?.let { Path.of(it, "rclone", "rclone.exe").toAbsolutePath() }
        if (bundled != null && Files.isRegularFile(bundled)) return bundled
        return System.getenv("PATH").orEmpty().split(java.io.File.pathSeparator).asSequence()
            .filter(String::isNotBlank)
            .mapNotNull { runCatching { Path.of(it.trim('"')).resolve("rclone.exe") }.getOrNull() }
            .firstOrNull { it.isAbsolute && Files.isRegularFile(it) }
    }

    internal fun startServer(): URI {
        server.executor = executor
        server.createContext(prefix) { exchange ->
            exchange.use {
                try {
                    runBlocking { serve(exchange) }
                } catch (_: Exception) {
                    if (exchange.responseCode == -1) exchange.sendResponseHeaders(503, -1)
                }
            }
        }
        server.start()
        return URI.create("http://127.0.0.1:${server.address.port}$prefix")
    }

    private suspend fun children(folderId: String?): List<Entry> {
        val folders = foldersDao.observeChildrenWithCountsScoped(folderId, driveId, false, false).first().map { it.folder }
        val documents = documentsDao.observeList(FileQueryBuilder.build(
            FileQuerySpec(chatId = driveId, folderId = folderId, filterByFolder = true, backedUpOnly = !writable)
        )).first().map { it.toDomain() }
        val usedNames = mutableSetOf<String>()
        return (folders.map { Entry(it.name, it.id) } + documents.filter { it.chatId == driveId && (it.hasRemoteCopy || writable && it.hasLocalCopy) }.map {
            Entry(it.name, null, it)
        }).map { entry ->
            val safeName = entry.name.replace(Regex("[<>:\"/\\\\|?*\\p{Cntrl}]"), "_")
                .trimEnd(' ', '.').ifBlank { "_" }
            val stem = safeName.substringBefore('.').uppercase()
            val base = if (stem.matches(Regex("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]"))) "_$safeName" else safeName
            var name = base
            var suffix = 2
            while (!usedNames.add(name.lowercase())) name = "$base (${suffix++})"
            entry.copy(name = name)
        }
    }

    private suspend fun serve(exchange: HttpExchange) {
        if (telegram.authState.value != TelegramAuthState.Ready
        ) {
            exchange.sendResponseHeaders(403, -1)
            return
        }
        if (!exchange.requestURI.path.startsWith(prefix)) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        val relative = exchange.requestURI.path.removePrefix(prefix).trim('/')
        val method = exchange.requestMethod
        if (method in setOf("PUT", "MKCOL", "MOVE", "DELETE")) {
            val code = if (writable) mutations.withLock { mutate(exchange, relative) } else 405
            exchange.sendResponseHeaders(code, -1)
            return
        }
        val entry = resolve(relative)
        if (entry == null) {
            exchange.sendResponseHeaders(404, -1)
            return
        }
        when (exchange.requestMethod) {
            "OPTIONS" -> {
                exchange.responseHeaders.set("DAV", "1")
                val methods = "OPTIONS, PROPFIND, GET, HEAD"
                exchange.responseHeaders.set("Allow", if (writable) "$methods, PUT, MKCOL, MOVE, DELETE" else methods)
                exchange.sendResponseHeaders(200, -1)
            }
            "PROPFIND" -> {
                val responses = buildString {
                    append(davEntry(relative, entry))
                    if (entry.file == null && exchange.requestHeaders.getFirst("Depth") != "0") {
                        for (child in children(entry.folderId)) {
                            append(davEntry(listOf(relative, child.name).filter(String::isNotEmpty).joinToString("/"), child))
                        }
                    }
                }
                val body = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                    "<D:multistatus xmlns:D=\"DAV:\">$responses</D:multistatus>").encodeToByteArray()
                exchange.responseHeaders.set("Content-Type", "application/xml; charset=utf-8")
                exchange.sendResponseHeaders(207, body.size.toLong())
                exchange.responseBody.write(body)
            }
            "GET", "HEAD" -> {
                val file = entry.file
                if (file == null) exchange.sendResponseHeaders(405, -1)
                else readFile(exchange, file)
            }
            else -> exchange.sendResponseHeaders(405, -1)
        }
    }

    private suspend fun resolve(path: String): Entry? {
        var entry = Entry("", null)
        for (component in path.split('/').filter(String::isNotEmpty)) {
            if (entry.file != null) return null
            entry = children(entry.folderId).firstOrNull { it.name.equals(component, ignoreCase = true) }
                ?: return null
        }
        return entry
    }

    private suspend fun checkDrive(): Boolean =
        telegram.authState.value == TelegramAuthState.Ready && settings.preferences.first().storageChatId == driveId

    private suspend fun mutate(exchange: HttpExchange, path: String): Int {
        if (path.isBlank() || !checkDrive()) return 403
        val entry = resolve(path)
        if (exchange.requestMethod == "DELETE") {
            if (entry == null) return 404
            val result = entry.file?.let { trash.moveFilesToTrash(listOf(it.id)) }
                ?: trash.moveFolderToTrash(requireNotNull(entry.folderId))
            return if (result.isSuccess) 204 else 409
        }
        val target = if (exchange.requestMethod == "MOVE") {
            val destination = exchange.requestHeaders.getFirst("Destination")?.let(::URI)?.path ?: return 400
            if (!destination.startsWith(prefix)) return 403
            destination.removePrefix(prefix).trim('/')
        } else path
        val name = target.substringAfterLast('/')
        if (name.isBlank() || name != FileNameUtils.sanitize(name)) return 400
        if (resolve(target) != null) return 412
        val parent = resolve(target.substringBeforeLast('/', "")) ?: return 409
        if (parent.file != null) return 409
        return when (exchange.requestMethod) {
            "MKCOL" -> if (files.createFolder(parent.folderId, name).isSuccess) 201 else 409
            "PUT" -> upload(exchange, parent.folderId, name)
            "MOVE" -> {
                if (entry == null) return 404
                val sourceParent = resolve(path.substringBeforeLast('/', "")) ?: return 409
                // Moving a folder across parents can change or remove its backing topic.
                if (entry.file == null) {
                    if (sourceParent.folderId != parent.folderId) return 409
                    return if (files.renameFolder(requireNotNull(entry.folderId), name).isSuccess) 201 else 409
                }
                if (sourceParent.folderId != parent.folderId) {
                    if (name != entry.name || !files.moveFiles(listOf(entry.file.id), parent.folderId).isSuccess) return 409
                } else if (!files.renameFile(entry.file.id, name).isSuccess) return 409
                201
            }
            else -> 405
        }
    }

    private suspend fun upload(exchange: HttpExchange, folderId: String?, name: String): Int {
        val staging = storage.filesDir.toPath().resolve("imports")
        Files.createDirectories(staging)
        val incoming = storage.filesDir.toPath().resolve("explorer-incoming")
        Files.createDirectories(incoming)
        val partial = Files.createTempFile(incoming, "explorer-", ".upload")
        val local = staging.resolve(partial.fileName)
        var registered = false
        try {
            val copied = exchange.requestBody.use { input -> Files.copy(input, partial, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            val expected = exchange.requestHeaders.getFirst("Content-Length")?.toLongOrNull()
            if (expected != null && copied != expected) return 400
            if (!checkDrive()) return 403
            Files.move(partial, local)
            val file = (files.importLocalFile(local.toString(), folderId, name) as? AppResult.Success)?.value
                ?: return 409
            registered = true
            return if (transfers.enqueueUpload(file.id).isSuccess) 201 else 503
        } finally {
            Files.deleteIfExists(partial)
            if (!registered) Files.deleteIfExists(local)
        }
    }

    private fun davEntry(path: String, entry: Entry): String {
        val file = entry.file
        val href = URI(null, null, prefix + path + if (file == null && path.isNotEmpty()) "/" else "", null)
        return buildString {
            append("<D:response><D:href>${href.toASCIIString().replace("&", "&amp;")}</D:href>")
            append("<D:propstat><D:prop><D:resourcetype>")
            if (file == null) append("<D:collection/>")
            append("</D:resourcetype>")
            if (file != null) {
                val date = Instant.ofEpochMilli(file.modifiedAt).atOffset(ZoneOffset.UTC)
                append("<D:getlastmodified>${DateTimeFormatter.RFC_1123_DATE_TIME.format(date)}</D:getlastmodified>")
                append("<D:getcontentlength>${file.sizeBytes}</D:getcontentlength>")
            }
            append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>")
        }
    }

    private suspend fun readFile(exchange: HttpExchange, file: DriveFile) {
        val size = file.sizeBytes
        val range = exchange.requestHeaders.getFirst("Range")
        val match = range?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it) }
        val start = if (range == null) 0L else match?.groupValues?.get(1)?.toLongOrNull()
            ?: match?.groupValues?.get(2)?.toLongOrNull()?.takeIf { it > 0 }?.let { (size - it).coerceAtLeast(0) }
        val end = if (match?.groupValues?.get(1).isNullOrEmpty()) size - 1
            else (match.groupValues[2].toLongOrNull() ?: (size - 1)).coerceAtMost(size - 1)
        if (start == null || (range != null && (start >= size || end < start))) {
            exchange.responseHeaders.set("Content-Range", "bytes */$size")
            exchange.sendResponseHeaders(416, -1)
            return
        }
        val count = end - start + 1
        val code = if (range == null) 200 else 206
        exchange.responseHeaders.set("Accept-Ranges", "bytes")
        exchange.responseHeaders.set("Content-Length", count.toString())
        if (range != null) exchange.responseHeaders.set("Content-Range", "bytes $start-$end/$size")
        if (exchange.requestMethod == "HEAD" || count == 0L) {
            exchange.sendResponseHeaders(code, -1)
            return
        }
        val previewKey = file.remoteUniqueId?.takeIf { it.isNotBlank() && !file.isEncrypted && file.hasRemoteCopy }
        if (previewKey != null && start < 64 * 1024 && end < 64 * 1024) {
            val cached = synchronized(previews) { previews[previewKey] }
            if (cached != null && end < cached.size) {
                exchange.sendResponseHeaders(code, count)
                exchange.responseBody.write(cached, start.toInt(), count.toInt())
                return
            }
        }
        source(file).use { source ->
            check(source.size() == size)
            exchange.sendResponseHeaders(code, count)
            var offset = start
            while (offset <= end) {
                val bytes = source.read(offset, minOf(256 * 1024L, end - offset + 1).toInt())
                check(bytes.isNotEmpty())
                if (offset == 0L && previewKey != null) {
                    val length = minOf(bytes.size, 64 * 1024)
                    synchronized(previews) {
                        if ((previews[previewKey]?.size ?: 0) < length) previews[previewKey] = bytes.copyOf(length)
                    }
                }
                exchange.responseBody.write(bytes)
                offset += bytes.size
            }
        }
    }

    private suspend fun source(file: DriveFile): MediaByteSource {
        if (!file.hasRemoteCopy) {
            val channel = FileChannel.open(Path.of(requireNotNull(file.localPath)))
            return object : MediaByteSource {
                override suspend fun size(): Long = channel.size()
                override suspend fun read(position: Long, count: Int): ByteArray {
                    val buffer = ByteBuffer.allocate(count)
                    channel.read(buffer, position)
                    return buffer.array().copyOf(buffer.position())
                }
                override fun close() = channel.close()
            }
        }
        val segments = parts.partsOf(file.id).map {
            MediaPart(requireNotNull(it.remoteFileId), it.plainOffset, it.plainSize)
        }
        if (segments.isEmpty() && !file.isEncrypted) {
            return TelegramMediaByteSource(telegram, requireNotNull(file.remoteFileId))
        }
        val content = segments.ifEmpty { listOf(MediaPart(requireNotNull(file.remoteFileId), 0, file.sizeBytes)) }
        val key = if (file.isEncrypted) requireNotNull(keys.get(CryptoKeys.CONTENT)) else null
        return PartedMediaByteSource(telegram, crypto, content, file.isEncrypted, key)
    }

    override fun close() {
        nativeLetter?.let {
            // Only remove our mapping. The letter may have been reassigned externally.
            val net = Path.of(System.getenv("SystemRoot"), "System32", "net.exe")
            val query = ProcessBuilder(net.toString(), "use", "$it:").redirectErrorStream(true).start()
            if (query.waitFor(2, java.util.concurrent.TimeUnit.SECONDS) &&
                query.inputStream.bufferedReader().use { output -> output.readText() }.contains(prefix.trim('/'))) {
                netUse("$it:", "/delete", "/yes")
            } else query.destroy()
            nativeLetter = null
        }
        clearPreviews()
        process?.destroy()
        server.stop(0)
        executor.shutdownNow()
    }
}
