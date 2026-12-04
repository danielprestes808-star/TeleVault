package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.media.MediaByteSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener
import java.net.InetAddress

internal class LanBridgeRepositoryImpl : LanBridgeRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = HttpClient(CIO) {
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }

    private var jmdns: JmDNS? = null
    private var discoveryJob: Job? = null

    private val _connectionState = MutableStateFlow<LanBridgeState>(LanBridgeState.Idle())
    override val connectionState: StateFlow<LanBridgeState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredDesktop>>(emptyList())
    override val discoveredDevices: StateFlow<List<DiscoveredDesktop>> = _discoveredDevices.asStateFlow()

    override suspend fun startDiscovery() {
        stopDiscovery()
        discoveryJob = scope.launch {
            try {
                jmdns = JmDNS.create(InetAddress.getByName("0.0.0.0"))
                val listener = object : ServiceListener {
                    override fun serviceAdded(event: ServiceEvent) {
                        // Service added, will be resolved via serviceResolved
                    }

                    override fun serviceRemoved(event: ServiceEvent) {
                        updateDevicesList { it.filter { it.id != event.name } }
                    }

                    override fun serviceResolved(event: ServiceEvent) {
                        val info: ServiceInfo = event.info
                        val host = info.hostAddresses.firstOrNull() ?: return
                        val port = info.port
                        val device = DiscoveredDesktop(
                            id = info.name,
                            name = info.name,
                            host = host,
                            port = port
                        )
                        updateDevicesList { list ->
                            if (list.none { it.id == device.id }) list + device else list
                        }
                    }
                }
                jmdns?.addServiceListener("_televaultr._tcp.local.", listener)
                _connectionState.value = LanBridgeState.Discovering(_discoveredDevices.value)
            } catch (e: Exception) {
                _connectionState.value = LanBridgeState.Error("Failed to start discovery: ${e.message}", _connectionState.value)
            }
        }
    }

    private fun updateDevicesList(transform: (List<DiscoveredDesktop>) -> List<DiscoveredDesktop>) {
        val newList = transform(_discoveredDevices.value)
        _discoveredDevices.value = newList
        if (_connectionState.value is LanBridgeState.Discovering) {
            _connectionState.value = LanBridgeState.Discovering(newList)
        }
    }

    override suspend fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        try {
            jmdns?.close()
        } catch (e: Exception) {
            // Ignore
        }
        jmdns = null
        _discoveredDevices.value = emptyList()
        if (_connectionState.value is LanBridgeState.Discovering) {
            _connectionState.value = LanBridgeState.Idle()
        }
    }

    override suspend fun pairWithDesktop(device: DiscoveredDesktop, pin: String): AppResult<PairResult> {
        _connectionState.value = LanBridgeState.Pairing(device)
        return try {
            val response = client.post("${device.baseUrl}/pair") {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                setBody(PairRequest(pin))
            }

            if (response.status.value in 200..299) {
                val bodyText = response.bodyAsText()
                val result = Json.decodeFromString<PairResponse>(bodyText)
                val pairResult = PairResult(result.token, result.deviceId)
                _connectionState.value = LanBridgeState.Paired(device, pairResult.authToken)
                AppResult.Success(pairResult)
            } else {
                val bodyText = response.bodyAsText()
                val error = Json.decodeFromString<ErrorResponse>(bodyText)
                _connectionState.value = LanBridgeState.Error(error.error, LanBridgeState.Pairing(device))
                AppResult.Failure(com.drdisagree.teledrive.core.common.AppError.Unknown(error.error))
            }
        } catch (e: Exception) {
            _connectionState.value = LanBridgeState.Error("Pairing failed: ${e.message}", LanBridgeState.Pairing(device))
            AppResult.Failure(com.drdisagree.teledrive.core.common.AppError.Unknown(e.message ?: "Pairing failed"))
        }
    }

    override suspend fun unpair() {
        _connectionState.value = LanBridgeState.Idle()
    }

    override suspend fun getLanStream(deviceId: String, fileId: String, authToken: String): AppResult<MediaByteSource> {
        return try {
            val device = _discoveredDevices.value.firstOrNull { it.id == deviceId }
                ?: return AppResult.Failure(com.drdisagree.teledrive.core.common.AppError.NotFound)

            val source = LanMediaByteSource(
                client = client,
                baseUrl = device.baseUrl,
                fileId = fileId,
                authToken = authToken
            )
            AppResult.Success(source)
        } catch (e: Exception) {
            AppResult.Failure(com.drdisagree.teledrive.core.common.AppError.Unknown(e.message ?: "Failed to create LAN stream"))
        }
    }

    override suspend fun downloadViaLan(deviceId: String, fileId: String, authToken: String, localPath: String): AppResult<Unit> {
        val streamResult = getLanStream(deviceId, fileId, authToken)
        return if (streamResult is AppResult.Success) {
            try {
                val source = streamResult.value
                val size = source.size()
                val output = java.io.File(localPath).outputStream()
                var position = 0L
                val CHUNK = 256 * 1024
                while (position < size) {
                    val toRead = kotlin.math.min(CHUNK.toLong(), size - position).toInt()
                    val data = source.read(position, toRead)
                    if (data.isEmpty()) break
                    output.write(data)
                    position += data.size
                }
                output.close()
                source.close()
                AppResult.Success(Unit)
            } catch (e: Exception) {
                AppResult.Failure(com.drdisagree.teledrive.core.common.AppError.Unknown(e.message ?: "Download failed"))
            }
        } else {
            AppResult.Failure(streamResult.errorOrNull() ?: com.drdisagree.teledrive.core.common.AppError.Unknown("Unknown error"))
        }
    }

    override fun shutdown() {
        scope.cancel()
        client.close()
        discoveryJob?.cancel()
        discoveryJob = null
        try {
            jmdns?.close()
        } catch (e: Exception) {
            // Ignore
        }
        jmdns = null
        _discoveredDevices.value = emptyList()
        if (_connectionState.value is LanBridgeState.Discovering) {
            _connectionState.value = LanBridgeState.Idle()
        }
    }
}

@Serializable
internal data class PairRequest(
    val pin: String
)

@Serializable
internal data class PairResponse(
    val token: String,
    val deviceId: String
)

@Serializable
internal data class ErrorResponse(
    val error: String
)

internal class LanMediaByteSource(
    private val client: HttpClient,
    private val baseUrl: String,
    private val fileId: String,
    private val authToken: String
) : MediaByteSource {

    private var _size: Long = -1

    override suspend fun size(): Long {
        if (_size >= 0) return _size
        val response = client.get("$baseUrl/stream/$fileId") {
            header("Authorization", "Bearer $authToken")
            method = HttpMethod.Head
        }
        _size = response.headers["Content-Length"]?.toLongOrNull() ?: -1
        return _size
    }

    override suspend fun read(position: Long, count: Int): ByteArray {
        return client.get("$baseUrl/stream/$fileId") {
            header("Authorization", "Bearer $authToken")
            header("Range", "bytes=$position-${position + count - 1}")
        }.readBytes()
    }

    override fun close() {
        // Nothing to close for HTTP client
    }
}