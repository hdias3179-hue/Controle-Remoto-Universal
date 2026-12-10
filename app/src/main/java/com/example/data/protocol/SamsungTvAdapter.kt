package com.example.data.protocol

import android.util.Base64
import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * Samsung Smart TV (Tizen 2016+) WebSocket Remote Control Protocol:
 * ws://<ip>:8001/api/v2/channels/samsung.remote.control?name=<base64>
 * wss://<ip>:8002/api/v2/channels/samsung.remote.control?name=<base64>&token=<token>
 */
class SamsungTvAdapter(
    override val device: TvDevice,
    private val onLog: (String) -> Unit,
) : TvProtocolAdapter {

    private val _state = MutableStateFlow(ProtocolConnectionEvent(ConnectionState.DISCONNECTED))
    override val connectionState: StateFlow<ProtocolConnectionEvent> = _state.asStateFlow()

    override val capabilities = ProtocolCapabilities(
        supportsPowerOff = true,
        supportsWakeOnLan = device.macAddress.isNotBlank(),
        supportsVolume = true,
        supportsChannel = true,
        supportsDpad = true,
        supportsPlayback = true,
        supportsTouchpad = true,
        supportsKeyboard = true,
        supportsAppLaunch = true,
        supportsDynamicAppList = false,
        supportsInputSource = true,
        requiresPairingPin = false,
    )

    private var webSocket: WebSocket? = null

    override suspend fun connect(savedCredential: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Samsung WS...")
        val appNameB64 = Base64.encodeToString("UniversalRemote".toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)

        // Try secure 8002 first if token exists or standard Tizen 2018+, then fallback to 8001
        val portsToTry = if (device.port == 8001) listOf(8001, 8002) else listOf(8002, 8001)
        for (port in portsToTry) {
            val scheme = if (port == 8002) "wss" else "ws"
            val tokenQuery = if (savedCredential.isNotBlank() && port == 8002) "&token=$savedCredential" else ""
            val url = "$scheme://${device.ipAddress}:$port/api/v2/channels/samsung.remote.control?name=$appNameB64$tokenQuery"
            onLog("Samsung connecting: $url")

            val result = openSocketAndWaitHandshake(url)
            if (result.state == ConnectionState.CONNECTED || result.state == ConnectionState.AWAITING_PAIRING) {
                _state.value = result
                return@withContext result
            }
        }

        val failed = ProtocolConnectionEvent(
            state = ConnectionState.FAILED,
            detail = "Samsung TV unreachable on ports 8001/8002 (${device.ipAddress})"
        )
        _state.value = failed
        failed
    }

    private suspend fun openSocketAndWaitHandshake(url: String): ProtocolConnectionEvent {
        webSocket?.close(1000, "reconnect")
        val handshake = CompletableDeferred<ProtocolConnectionEvent>()
        val client = if (url.startsWith("wss")) LanNetworkClients.localTlsHttpClient else LanNetworkClients.httpClient
        val request = Request.Builder().url(url).build()

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                onLog("Samsung RX: ${text.take(200)}")
                try {
                    val json = JSONObject(text)
                    val event = json.optString("event")
                    when (event) {
                        "ms.channel.connect" -> {
                            val token = json.optJSONObject("data")?.optString("token").orEmpty()
                            val connected = ProtocolConnectionEvent(
                                state = ConnectionState.CONNECTED,
                                detail = "Samsung Tizen connected",
                                newCredential = token.ifBlank { null }
                            )
                            _state.value = connected
                            handshake.complete(connected)
                        }
                        "ms.channel.unauthorized" -> {
                            val awaiting = ProtocolConnectionEvent(
                                state = ConnectionState.AWAITING_PAIRING,
                                detail = "Confirm authorization popup on Samsung TV screen",
                                pairingPromptHint = "Accept connection on your Samsung TV"
                            )
                            _state.value = awaiting
                            handshake.complete(awaiting)
                        }
                        "ms.channel.timeOut" -> {
                            val failed = ProtocolConnectionEvent(ConnectionState.FAILED, "Samsung pairing timed out")
                            _state.value = failed
                            handshake.complete(failed)
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = t.message ?: response?.message ?: "Socket error"
                onLog("Samsung error: $msg")
                val failed = ProtocolConnectionEvent(ConnectionState.FAILED, msg)
                if (!handshake.isCompleted) {
                    handshake.complete(failed)
                } else {
                    _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED, msg)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!handshake.isCompleted) {
                    handshake.complete(ProtocolConnectionEvent(ConnectionState.DISCONNECTED, reason))
                } else {
                    _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED, reason)
                }
            }
        })
        webSocket = ws

        return withTimeoutOrNull(7500L) { handshake.await() }
            ?: ProtocolConnectionEvent(ConnectionState.FAILED, "Samsung handshake timeout")
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent {
        // Samsung uses on-screen TV confirmation rather than PIN; re-attempt connect after user approves.
        return connect(input)
    }

    override suspend fun disconnect() {
        webSocket?.close(1000, "user_disconnect")
        webSocket = null
        _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED)
    }

    override suspend fun checkReachable(): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(device.ipAddress, device.port.takeIf { it > 0 } ?: 8001), 1500)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun sendCommand(command: RemoteCommand): CommandResult = withContext(Dispatchers.IO) {
        if (command == RemoteCommand.POWER && _state.value.state != ConnectionState.CONNECTED) {
            if (device.macAddress.isNotBlank() && WakeOnLanSender.sendMagicPacket(device.macAddress, device.ipAddress)) {
                onLog("Sent WoL MagicPacket to ${device.macAddress}")
                return@withContext CommandResult.Success
            }
        }

        val socket = webSocket
        if (socket == null || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Samsung TV is not connected")
        }

        val keyCode = mapKey(command)
            ?: return@withContext CommandResult.Unsupported("Command $command unsupported on Samsung WS")

        val payload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("Cmd", "Click")
                put("DataOfCmd", keyCode)
                put("Option", "false")
                put("TypeOfRemote", "SendRemoteKey")
            })
        }
        val sent = socket.send(payload.toString())
        if (sent) CommandResult.Success else CommandResult.Failure("Failed to transmit Samsung key $keyCode")
    }

    override suspend fun sendText(text: String): CommandResult = withContext(Dispatchers.IO) {
        val socket = webSocket
        if (socket == null || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Samsung TV is not connected")
        }
        val b64 = Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("Cmd", b64)
                put("DataOfCmd", "base64")
                put("TypeOfRemote", "SendInputString")
            })
        }
        if (socket.send(payload.toString())) CommandResult.Success else CommandResult.Failure("IME send failed")
    }

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult = withContext(Dispatchers.IO) {
        // Samsung Tizen exposes ms.remote.control Move/Swipe or directional fallback for cursor.
        val socket = webSocket ?: return@withContext CommandResult.Failure("Not connected")
        if (_state.value.state != ConnectionState.CONNECTED) return@withContext CommandResult.Failure("Not connected")
        val cmd = when {
            kotlin.math.abs(dx) > kotlin.math.abs(dy) -> if (dx > 0) "KEY_RIGHT" else "KEY_LEFT"
            else -> if (dy > 0) "KEY_DOWN" else "KEY_UP"
        }
        val payload = JSONObject().apply {
            put("method", "ms.remote.control")
            put("params", JSONObject().apply {
                put("Cmd", "Click")
                put("DataOfCmd", cmd)
                put("Option", "false")
                put("TypeOfRemote", "SendRemoteKey")
            })
        }
        if (socket.send(payload.toString())) CommandResult.Success else CommandResult.Failure("Touchpad command failed")
    }

    override suspend fun sendTouchpadClick(): CommandResult = sendCommand(RemoteCommand.OK)

    override suspend fun launchApp(shortcut: TvAppShortcut): CommandResult = withContext(Dispatchers.IO) {
        val socket = webSocket
        if (socket == null || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Samsung TV is not connected")
        }
        val appId = samsungAppIdFor(shortcut)
            ?: return@withContext CommandResult.Unsupported("App ${shortcut.name} has no known Samsung Tizen ID")

        val payload = JSONObject().apply {
            put("method", "ms.channel.emit")
            put("params", JSONObject().apply {
                put("event", "ed.apps.launch")
                put("to", "host")
                put("data", JSONObject().apply {
                    put("appId", appId)
                    put("action_type", "DEEP_LINK")
                })
            })
        }
        if (socket.send(payload.toString())) CommandResult.Success else CommandResult.Failure("App launch failed")
    }

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = DEFAULT_SAMSUNG_APPS

    companion object {
        val DEFAULT_SAMSUNG_APPS = listOf(
            TvAppShortcut("netflix", "Netflix", "11101200001"),
            TvAppShortcut("youtube", "YouTube", "111299001912"),
            TvAppShortcut("prime", "Prime Video", "3201907018807"),
            TvAppShortcut("disney", "Disney+", "3201901017640"),
            TvAppShortcut("spotify", "Spotify", "3201606009684"),
        )

        fun samsungAppIdFor(shortcut: TvAppShortcut): String? {
            if (shortcut.isDynamic) return shortcut.packageOrAppId
            return when (shortcut.id) {
                "netflix" -> "11101200001"
                "youtube" -> "111299001912"
                "prime" -> "3201907018807"
                "disney" -> "3201901017640"
                "spotify" -> "3201606009684"
                else -> shortcut.packageOrAppId.takeIf { it.isNotBlank() }
            }
        }

        fun mapKey(command: RemoteCommand): String? = when (command) {
            RemoteCommand.POWER -> "KEY_POWER"
            RemoteCommand.VOLUME_UP -> "KEY_VOLUP"
            RemoteCommand.VOLUME_DOWN -> "KEY_VOLDOWN"
            RemoteCommand.MUTE -> "KEY_MUTE"
            RemoteCommand.CHANNEL_UP -> "KEY_CHUP"
            RemoteCommand.CHANNEL_DOWN -> "KEY_CHDOWN"
            RemoteCommand.HOME -> "KEY_HOME"
            RemoteCommand.BACK -> "KEY_RETURN"
            RemoteCommand.MENU -> "KEY_MENU"
            RemoteCommand.SETTINGS -> "KEY_TOOLS"
            RemoteCommand.OK -> "KEY_ENTER"
            RemoteCommand.UP -> "KEY_UP"
            RemoteCommand.DOWN -> "KEY_DOWN"
            RemoteCommand.LEFT -> "KEY_LEFT"
            RemoteCommand.RIGHT -> "KEY_RIGHT"
            RemoteCommand.PLAY -> "KEY_PLAY"
            RemoteCommand.PAUSE -> "KEY_PAUSE"
            RemoteCommand.PLAY_PAUSE -> "KEY_PLAY"
            RemoteCommand.FAST_FORWARD -> "KEY_FF"
            RemoteCommand.REWIND -> "KEY_REWIND"
            RemoteCommand.INPUT_SOURCE -> "KEY_SOURCE"
            RemoteCommand.HDMI_1 -> "KEY_HDMI1"
            RemoteCommand.HDMI_2 -> "KEY_HDMI2"
            RemoteCommand.HDMI_3 -> "KEY_HDMI3"
            RemoteCommand.HDMI_4 -> "KEY_HDMI4"
            RemoteCommand.INPUT_TV -> "KEY_TV"
            RemoteCommand.BACKSPACE -> "KEY_RETURN"
            RemoteCommand.ENTER -> "KEY_ENTER"
        }
    }
}
