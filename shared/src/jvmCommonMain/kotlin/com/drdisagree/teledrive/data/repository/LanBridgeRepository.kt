package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.media.MediaByteSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/**
 * Repository for LAN bridge functionality - enables direct Wi-Fi streaming/download
 * between mobile and desktop via local network.
 */
interface LanBridgeRepository {

    /** Current state of LAN bridge connection */
    val connectionState: StateFlow<LanBridgeState>

    /** Currently discovered desktop devices */
    val discoveredDevices: StateFlow<List<DiscoveredDesktop>>

    /** Starts mDNS discovery for TeleVault desktop instances */
    suspend fun startDiscovery()

    /** Stops mDNS discovery */
    suspend fun stopDiscovery()

    /** Pairs with a discovered desktop using PIN */
    suspend fun pairWithDesktop(device: DiscoveredDesktop, pin: String): AppResult<PairResult>

    /** Unpairs from the current desktop */
    suspend fun unpair()

    /** Gets a MediaByteSource for streaming a file via LAN */
    suspend fun getLanStream(deviceId: String, fileId: String, authToken: String): AppResult<MediaByteSource>

    /** Downloads a file via LAN bridge */
    suspend fun downloadViaLan(deviceId: String, fileId: String, authToken: String, localPath: String): AppResult<Unit>

    /** Shuts down the repository and releases resources */
    fun shutdown()
}

/**
 * Current state of the LAN bridge
 */
sealed interface LanBridgeState {
    data class Idle(val pairedDevice: DiscoveredDesktop? = null) : LanBridgeState
    data class Discovering(val foundDevices: List<DiscoveredDesktop> = emptyList()) : LanBridgeState
    data class Pairing(val targetDevice: DiscoveredDesktop) : LanBridgeState
    data class Paired(val device: DiscoveredDesktop, val authToken: String) : LanBridgeState
    data class Error(val message: String, val previousState: LanBridgeState?) : LanBridgeState
}

/**
 * A discovered TeleVault desktop instance
 */
@Serializable
data class DiscoveredDesktop(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val version: String = "1.0"
) {
    val baseUrl: String
        get() = "http://$host:$port"
}

/**
 * Result of pairing operation
 */
@Serializable
data class PairResult(
    val authToken: String,
    val deviceId: String
)