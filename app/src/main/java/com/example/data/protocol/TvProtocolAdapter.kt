package com.example.data.protocol

import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import kotlinx.coroutines.flow.StateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

sealed class CommandResult {
    data object Success : CommandResult()
    data class Unsupported(val reason: String) : CommandResult()
    data class Failure(val reason: String) : CommandResult()
}

data class ProtocolConnectionEvent(
    val state: ConnectionState,
    val detail: String = "",
    val newCredential: String? = null,
    val pairingPromptHint: String? = null,
)

interface TvProtocolAdapter {
    val device: TvDevice
    val connectionState: StateFlow<ProtocolConnectionEvent>
    val capabilities: ProtocolCapabilities

    suspend fun connect(savedCredential: String): ProtocolConnectionEvent
    suspend fun submitPairingInput(input: String): ProtocolConnectionEvent
    suspend fun disconnect()
    suspend fun checkReachable(): Boolean
    suspend fun sendCommand(command: RemoteCommand): CommandResult
    suspend fun sendText(text: String): CommandResult
    suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult
    suspend fun sendTouchpadClick(): CommandResult
    suspend fun launchApp(shortcut: TvAppShortcut): CommandResult
    suspend fun fetchInstalledApps(): List<TvAppShortcut>
}

object WakeOnLanSender {
    fun sendMagicPacket(macAddress: String, broadcastIp: String = "255.255.255.255", port: Int = 9): Boolean {
        val cleanMac = macAddress.replace(":", "").replace("-", "").trim()
        if (cleanMac.length != 12) return false
        return try {
            val macBytes = ByteArray(6) { i ->
                cleanMac.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            val packetBytes = ByteArray(6 + 16 * 6)
            for (i in 0 until 6) packetBytes[i] = 0xFF.toByte()
            for (i in 6 until packetBytes.size step 6) {
                System.arraycopy(macBytes, 0, packetBytes, i, 6)
            }
            val address = InetAddress.getByName(broadcastIp)
            val packet = DatagramPacket(packetBytes, packetBytes.size, address, port)
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.send(packet)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }
}

object LanNetworkClients {
    private val localTvTrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    val sslSocketFactory: SSLSocketFactory by lazy {
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(localTvTrustManager), SecureRandom())
        ctx.socketFactory
    }

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    val localTlsHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .sslSocketFactory(sslSocketFactory, localTvTrustManager)
            .hostnameVerifier { hostname, _ ->
                // Smart TVs on LAN serve self-signed certificates bound to local IP addresses.
                isPrivateOrLocalAddress(hostname)
            }
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    fun isPrivateOrLocalAddress(host: String): Boolean {
        return host.startsWith("192.168.") ||
            host.startsWith("10.") ||
            host.startsWith("172.") ||
            host.endsWith(".local") ||
            host == "localhost" ||
            host == "127.0.0.1"
    }
}
