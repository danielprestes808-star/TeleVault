package com.drdisagree.teledrive.desktop.media

import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.media.MediaByteSource
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock

/**
 * Players probe with parallel connections, so one source is shared and reads serialized; separate
 * sources would fight over TDLib's single ranged download.
 *
 * Also provides LAN bridge pairing endpoint at /pair for mobile devices to authenticate.
 */
class MediaStreamServer {

    private var server: HttpServer? = null
    private var active: ActiveStream? = null
    private var jmdns: JmDNS? = null
    private var serviceInfo: ServiceInfo? = null
    private var port: Int = 0
    private var pairToken: String? = null
    private var pairPin: String? = null
    private var pairedDevices: MutableSet<String> = mutableSetOf()

    @Synchronized
    fun start(): Int {
        if (server != null) return port

        // Bind to 0.0.0.0 to accept connections from LAN
        val httpServer = HttpServer.create(InetSocketAddress(0), 0).also {
            it.createContext(CONTEXT) { exchange -> handleStream(exchange) }
            it.createContext(PAIR_CONTEXT) { exchange -> handlePair(exchange) }
            it.executor = Executors.newCachedThreadPool { task ->
                Thread(task, "media-stream").apply { isDaemon = true }
            }
            it.start()
            server = it
            port = it.address.port
        }

        // Register mDNS service
        registerMdnsService()

        SafeLog.d(TAG, "MediaStreamServer started on port $port")
        return port
    }

    @Synchronized
    fun serve(fileName: String, fileMimeType: String, factory: () -> MediaByteSource): String {
        val running = server ?: start()
        active?.shutdown()
        active = ActiveStream(factory(), fileMimeType.ifBlank { FALLBACK_MIME })
        val encodedName = URLEncoder.encode(fileName, StandardCharsets.UTF_8)
            .replace("+", "%20")
        val url = "http://0.0.0.0:$port$CONTEXT/$encodedName"
        SafeLog.d(TAG, "serving $fileName as $url")
        return url
    }

    @Synchronized
    fun stop() {
        active?.shutdown()
        active = null
        server?.stop(0)
        server = null
        unregisterMdnsService()
        pairToken = null
        pairPin = null
        pairedDevices.clear()
        port = 0
    }

    fun getPort(): Int = port

    fun getPairToken(): String? = pairToken

    fun generatePairPin(): String {
        pairPin = (100000..999999).random().toString()
        pairToken = java.util.UUID.randomUUID().toString()
        pairedDevices.clear()
        SafeLog.d(TAG, "Generated pair PIN: $pairPin")
        return pairPin!!
    }

    fun validatePairPin(pin: String): Boolean {
        return pin == pairPin
    }

    fun addPairedDevice(deviceId: String) {
        pairedDevices.add(deviceId)
    }

    fun isDevicePaired(deviceId: String): Boolean {
        return pairedDevices.contains(deviceId)
    }

    fun clearPairToken() {
        pairToken = null
        pairPin = null
    }

    private fun handleStream(exchange: HttpExchange) {
        val stream = synchronized(this) { active }
        if (stream == null || stream.closed) {
            sendResponse(exchange, 404, "Not Found".toByteArray())
            return
        }

        // Check if this is a LAN bridge request (has Authorization header)
        val authHeader = exchange.requestHeaders.getFirst("Authorization")
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            val token = authHeader.substring("Bearer ".length)
            if (token != pairToken) {
                sendResponse(exchange, 401, "Unauthorized".toByteArray())
                return
            }
        }

        runCatching { respond(exchange, stream) }
            .onFailure {
                SafeLog.d(TAG, "stream connection ended: ${it::class.simpleName} ${it.message}")
            }
        exchange.close()
    }

    private fun handlePair(exchange: HttpExchange) {
        if (!exchange.requestMethod.equals("POST", ignoreCase = true)) {
            sendResponse(exchange, 405, "Method Not Allowed".toByteArray())
            return
        }

        val requestBody = exchange.requestBody.readAllBytes().decodeToString()
        val pin = extractPinFromJson(requestBody)

        if (pin == null || !validatePairPin(pin)) {
            val errorJson = """{"error": "Invalid PIN"}"""
            sendResponse(exchange, 401, errorJson.toByteArray())
            return
        }

        // Generate device ID from client IP (simple approach)
        val clientIp = exchange.remoteAddress?.address?.hostAddress ?: "unknown"
        val deviceId = "device_${clientIp.hashCode()}"
        addPairedDevice(deviceId)

        val responseJson = """{"token": "$pairToken", "deviceId": "$deviceId"}"""
        sendResponse(exchange, 200, responseJson.toByteArray())
        SafeLog.d(TAG, "Device paired: $deviceId")
    }

    private fun extractPinFromJson(json: String): String? {
        try {
            // Simple JSON parsing for {"pin": "123456"}
            val pinStart = json.indexOf("\"pin\"")
            if (pinStart < 0) return null
            val colonIdx = json.indexOf(":", pinStart)
            if (colonIdx < 0) return null
            val quoteStart = json.indexOf("\"", colonIdx)
            if (quoteStart < 0) return null
            val quoteEnd = json.indexOf("\"", quoteStart + 1)
            if (quoteEnd < 0) return null
            return json.substring(quoteStart + 1, quoteEnd)
        } catch (e: Exception) {
            return null
        }
    }

    private fun sendResponse(exchange: HttpExchange, statusCode: Int, body: ByteArray) {
        exchange.responseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(statusCode, body.size.toLong())
        exchange.responseBody.use { output ->
            output.write(body)
        }
        exchange.close()
    }

    private fun registerMdnsService() {
        try {
            jmdns = JmDNS.create(InetAddress.getByName("0.0.0.0"))
            serviceInfo = ServiceInfo.create(
                "_televaultr._tcp.local.",
                "TeleVault",
                port,
                "TeleVault LAN Bridge"
            )
            jmdns?.registerService(serviceInfo!!)
            SafeLog.d(TAG, "mDNS service registered: _televaultr._tcp.local. on port $port")
        } catch (e: Exception) {
            SafeLog.e(TAG, "Failed to register mDNS service", e)
        }
    }

    private fun unregisterMdnsService() {
        try {
            serviceInfo?.let { jmdns?.unregisterService(it) }
            jmdns?.close()
        } catch (e: Exception) {
            SafeLog.e(TAG, "Failed to unregister mDNS service", e)
        } finally {
            jmdns = null
            serviceInfo = null
        }
    }

    private fun handle(exchange: HttpExchange) = handleStream(exchange)

    private fun respond(exchange: HttpExchange, stream: ActiveStream) {
        val size = lockedRead(stream) { stream.source.size() }
        val range = parseRange(exchange.requestHeaders.getFirst("Range"), size)
        val start = range?.first ?: 0L
        val end = range?.second ?: (size - 1)
        val length = end - start + 1

        exchange.responseHeaders.add("Content-Type", stream.mimeType)
        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        if (range != null) {
            exchange.responseHeaders.add("Content-Range", "bytes $start-$end/$size")
        }
        if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
            exchange.sendResponseHeaders(if (range != null) 206 else 200, -1)
            return
        }
        exchange.sendResponseHeaders(if (range != null) 206 else 200, length)

        exchange.responseBody.use { output ->
            var position = start
            while (position <= end && !stream.closed) {
                val toRead = minOf(CHUNK.toLong(), end - position + 1).toInt()
                val data = lockedRead(stream) { stream.source.read(position, toRead) }
                if (data.isEmpty()) break
                output.write(data)
                position += data.size
            }
            output.flush()
        }
    }

    private fun <T> lockedRead(stream: ActiveStream, block: suspend () -> T): T =
        runBlocking {
            stream.scope.async {
                stream.readLock.withLock { block() }
            }.await()
        }

    private fun parseRange(header: String?, size: Long): Pair<Long, Long>? {
        val value = header?.trim()?.takeIf { it.startsWith(PREFIX) } ?: return null
        val spec = value.removePrefix(PREFIX).split(",").first().trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startText = spec.take(dash)
        val endText = spec.substring(dash + 1)
        return when {
            startText.isEmpty() -> {
                val suffix = endText.toLongOrNull() ?: return null
                (size - suffix).coerceAtLeast(0) to size - 1
            }

            else -> {
                val start = startText.toLongOrNull() ?: return null
                val end = endText.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
                if (start > end) return null
                start to end
            }
        }
    }

    private companion object {
        const val CONTEXT = "/stream"
        const val PAIR_CONTEXT = "/pair"
        const val PREFIX = "bytes="
        const val CHUNK = 256 * 1024
        const val FALLBACK_MIME = "application/octet-stream"
        const val TAG = "MediaStreamServer"
    }
}