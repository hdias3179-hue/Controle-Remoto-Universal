package com.example.data.protocol

import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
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
import org.json.JSONArray
import org.json.JSONObject

/**
 * LG webOS SSAP (Second Screen Protocol) on ports 3000 (ws) / 3001 (wss).
 * Supports client-key pairing, SSAP commands, IME text entry, app listing,
 * and pointer input socket for real cursor movement on Magic Remote compatible TVs.
 */
class LgWebOsAdapter(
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
        supportsDynamicAppList = true,
        supportsInputSource = true,
        requiresPairingPin = false,
    )

    private var mainSocket: WebSocket? = null
    private var pointerSocket: WebSocket? = null
    private val msgCounter = AtomicInteger(1)
    private var pendingAppsDeferred: CompletableDeferred<List<TvAppShortcut>>? = null
    private var pointerSocketReqId: String? = null
    private var appsReqId: String? = null

    override suspend fun connect(savedCredential: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "LG webOS SSAP...")
        val ports = if (device.port == 3001) listOf(3001, 3000) else listOf(3000, 3001)

        for (port in ports) {
            val scheme = if (port == 3001) "wss" else "ws"
            val url = "$scheme://${device.ipAddress}:$port"
            onLog("LG connecting: $url")
            val result = connectAndRegister(url, savedCredential)
            if (result.state == ConnectionState.CONNECTED || result.state == ConnectionState.AWAITING_PAIRING) {
                _state.value = result
                if (result.state == ConnectionState.CONNECTED) {
                    requestPointerSocket()
                }
                return@withContext result
            }
        }

        val failed = ProtocolConnectionEvent(
            state = ConnectionState.FAILED,
            detail = "LG webOS TV unreachable on ports 3000/3001 (${device.ipAddress})"
        )
        _state.value = failed
        failed
    }

    private suspend fun connectAndRegister(url: String, clientKey: String): ProtocolConnectionEvent {
        mainSocket?.close(1000, "reconnect")
        val handshake = CompletableDeferred<ProtocolConnectionEvent>()
        val client = if (url.startsWith("wss")) LanNetworkClients.localTlsHttpClient else LanNetworkClients.httpClient
        val request = Request.Builder().url(url).build()

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val registerJson = buildRegisterPayload(clientKey)
                webSocket.send(registerJson)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                onLog("LG RX: ${text.take(220)}")
                try {
                    val json = JSONObject(text)
                    val type = json.optString("type")
                    val id = json.optString("id")
                    val payload = json.optJSONObject("payload")

                    when (type) {
                        "registered" -> {
                            val newKey = payload?.optString("client-key").orEmpty()
                            val connected = ProtocolConnectionEvent(
                                state = ConnectionState.CONNECTED,
                                detail = "LG webOS registered",
                                newCredential = newKey.ifBlank { null }
                            )
                            _state.value = connected
                            if (!handshake.isCompleted) handshake.complete(connected)
                        }
                        "response" -> {
                            if (payload?.optString("pairingType") == "PROMPT") {
                                val awaiting = ProtocolConnectionEvent(
                                    state = ConnectionState.AWAITING_PAIRING,
                                    detail = "Accept pairing prompt on LG TV screen",
                                    pairingPromptHint = "Confirm 'Yes' on your LG TV"
                                )
                                _state.value = awaiting
                            } else if (id == pointerSocketReqId) {
                                val socketPath = payload?.optString("socketPath").orEmpty()
                                if (socketPath.isNotBlank()) openPointerSocket(socketPath)
                            } else if (id == appsReqId) {
                                val points = payload?.optJSONArray("launchPoints")
                                val parsed = parseLaunchPoints(points)
                                pendingAppsDeferred?.complete(parsed)
                            }
                        }
                        "error" -> {
                            val err = json.optString("error", "LG pairing error")
                            if (!handshake.isCompleted) {
                                handshake.complete(ProtocolConnectionEvent(ConnectionState.FAILED, err))
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = t.message ?: "LG connection failed"
                if (!handshake.isCompleted) {
                    handshake.complete(ProtocolConnectionEvent(ConnectionState.FAILED, msg))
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
        mainSocket = ws

        return withTimeoutOrNull(12000L) { handshake.await() }
            ?: ProtocolConnectionEvent(ConnectionState.AWAITING_PAIRING, "Waiting for LG TV pairing confirmation")
    }

    private fun requestPointerSocket() {
        val reqId = "ptr_${msgCounter.getAndIncrement()}"
        pointerSocketReqId = reqId
        val req = JSONObject().apply {
            put("id", reqId)
            put("type", "request")
            put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket")
        }
        mainSocket?.send(req.toString())
    }

    private fun openPointerSocket(socketPath: String) {
        pointerSocket?.close(1000, "refresh")
        val client = if (socketPath.startsWith("wss")) LanNetworkClients.localTlsHttpClient else LanNetworkClients.httpClient
        pointerSocket = client.newWebSocket(Request.Builder().url(socketPath).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onLog("LG PointerInputSocket connected")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onLog("LG PointerSocket error: ${t.message}")
            }
        })
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent = connect(input)

    override suspend fun disconnect() {
        pointerSocket?.close(1000, "disconnect")
        pointerSocket = null
        mainSocket?.close(1000, "disconnect")
        mainSocket = null
        _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED)
    }

    override suspend fun checkReachable(): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(device.ipAddress, device.port.takeIf { it > 0 } ?: 3000), 1500)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun sendCommand(command: RemoteCommand): CommandResult = withContext(Dispatchers.IO) {
        if (command == RemoteCommand.POWER && _state.value.state != ConnectionState.CONNECTED) {
            if (device.macAddress.isNotBlank() && WakeOnLanSender.sendMagicPacket(device.macAddress, device.ipAddress)) {
                return@withContext CommandResult.Success
            }
        }

        if (_state.value.state != ConnectionState.CONNECTED || mainSocket == null) {
            return@withContext CommandResult.Failure("LG TV is not connected")
        }

        // D-pad & special keys go through pointerSocket when available
        val pointerButton = when (command) {
            RemoteCommand.UP -> "UP"
            RemoteCommand.DOWN -> "DOWN"
            RemoteCommand.LEFT -> "LEFT"
            RemoteCommand.RIGHT -> "RIGHT"
            RemoteCommand.OK, RemoteCommand.ENTER -> "ENTER"
            RemoteCommand.BACK -> "BACK"
            RemoteCommand.HOME -> "HOME"
            RemoteCommand.MENU, RemoteCommand.SETTINGS -> "MENU"
            else -> null
        }
        if (pointerButton != null) {
            val ps = pointerSocket
            if (ps != null) {
                val ok = ps.send("type:button\nname:$pointerButton\n\n")
                if (ok) return@withContext CommandResult.Success
            }
        }

        if (command in setOf(RemoteCommand.HDMI_1, RemoteCommand.HDMI_2, RemoteCommand.HDMI_3, RemoteCommand.HDMI_4)) {
            val inputId = when (command) {
                RemoteCommand.HDMI_1 -> "HDMI_1"
                RemoteCommand.HDMI_2 -> "HDMI_2"
                RemoteCommand.HDMI_3 -> "HDMI_3"
                RemoteCommand.HDMI_4 -> "HDMI_4"
                else -> "HDMI_1"
            }
            val req = JSONObject().apply {
                put("id", "hdmi_${msgCounter.getAndIncrement()}")
                put("type", "request")
                put("uri", "ssap://tv/switchInput")
                put("payload", JSONObject().put("inputId", inputId))
            }
            return@withContext if (mainSocket?.send(req.toString()) == true) {
                CommandResult.Success
            } else {
                CommandResult.Failure("Switch input failed")
            }
        }

        if (command == RemoteCommand.INPUT_TV) {
            val req = JSONObject().apply {
                put("id", "livetv_${msgCounter.getAndIncrement()}")
                put("type", "request")
                put("uri", "ssap://system.launcher/launch")
                put("payload", JSONObject().put("id", "com.webos.app.livetv"))
            }
            return@withContext if (mainSocket?.send(req.toString()) == true) {
                CommandResult.Success
            } else {
                CommandResult.Failure("Live TV launch failed")
            }
        }

        val uri = when (command) {
            RemoteCommand.POWER -> "ssap://system/turnOff"
            RemoteCommand.VOLUME_UP -> "ssap://audio/volumeUp"
            RemoteCommand.VOLUME_DOWN -> "ssap://audio/volumeDown"
            RemoteCommand.MUTE -> "ssap://audio/setMute"
            RemoteCommand.CHANNEL_UP -> "ssap://tv/channelUp"
            RemoteCommand.CHANNEL_DOWN -> "ssap://tv/channelDown"
            RemoteCommand.PLAY -> "ssap://media.controls/play"
            RemoteCommand.PAUSE -> "ssap://media.controls/pause"
            RemoteCommand.PLAY_PAUSE -> "ssap://media.controls/play"
            RemoteCommand.FAST_FORWARD -> "ssap://media.controls/fastForward"
            RemoteCommand.REWIND -> "ssap://media.controls/rewind"
            RemoteCommand.HOME -> "ssap://system.launcher/open"
            RemoteCommand.INPUT_SOURCE -> "ssap://tv/getExternalInputList"
            RemoteCommand.OK -> "ssap://com.webos.service.ime/sendEnterKey"
            RemoteCommand.BACKSPACE -> "ssap://com.webos.service.ime/deleteCharacters"
            else -> return@withContext CommandResult.Unsupported("LG PointerSocket needed for $command")
        }

        val payload = if (command == RemoteCommand.MUTE) JSONObject().put("mute", true) else JSONObject()
        val req = JSONObject().apply {
            put("id", "cmd_${msgCounter.getAndIncrement()}")
            put("type", "request")
            put("uri", uri)
            if (payload.length() > 0) put("payload", payload)
        }
        if (mainSocket?.send(req.toString()) == true) CommandResult.Success else CommandResult.Failure("Send failed")
    }

    override suspend fun sendText(text: String): CommandResult = withContext(Dispatchers.IO) {
        val socket = mainSocket ?: return@withContext CommandResult.Failure("LG TV not connected")
        if (_state.value.state != ConnectionState.CONNECTED) return@withContext CommandResult.Failure("Not connected")
        val req = JSONObject().apply {
            put("id", "ime_${msgCounter.getAndIncrement()}")
            put("type", "request")
            put("uri", "ssap://com.webos.service.ime/insertText")
            put("payload", JSONObject().put("text", text).put("replace", 0))
        }
        if (socket.send(req.toString())) CommandResult.Success else CommandResult.Failure("IME insertText failed")
    }

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult = withContext(Dispatchers.IO) {
        val ps = pointerSocket ?: return@withContext CommandResult.Failure("LG PointerSocket not ready")
        val msg = "type:move\ndx:${dx.toInt()}\ndy:${dy.toInt()}\ndown:0\n\n"
        if (ps.send(msg)) CommandResult.Success else CommandResult.Failure("Pointer move failed")
    }

    override suspend fun sendTouchpadClick(): CommandResult = withContext(Dispatchers.IO) {
        val ps = pointerSocket ?: return@withContext sendCommand(RemoteCommand.OK)
        if (ps.send("type:click\n\n")) CommandResult.Success else CommandResult.Failure("Pointer click failed")
    }

    override suspend fun launchApp(shortcut: TvAppShortcut): CommandResult = withContext(Dispatchers.IO) {
        val socket = mainSocket ?: return@withContext CommandResult.Failure("LG TV not connected")
        if (_state.value.state != ConnectionState.CONNECTED) return@withContext CommandResult.Failure("Not connected")
        val appId = lgAppIdFor(shortcut)
            ?: return@withContext CommandResult.Unsupported("App ${shortcut.name} unknown for LG webOS")
        val req = JSONObject().apply {
            put("id", "app_${msgCounter.getAndIncrement()}")
            put("type", "request")
            put("uri", "ssap://system.launcher/launch")
            put("payload", JSONObject().put("id", appId))
        }
        if (socket.send(req.toString())) CommandResult.Success else CommandResult.Failure("Launch failed")
    }

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = withContext(Dispatchers.IO) {
        val socket = mainSocket ?: return@withContext emptyList()
        if (_state.value.state != ConnectionState.CONNECTED) return@withContext emptyList()

        val deferred = CompletableDeferred<List<TvAppShortcut>>()
        pendingAppsDeferred = deferred
        val reqId = "apps_${msgCounter.getAndIncrement()}"
        appsReqId = reqId
        val req = JSONObject().apply {
            put("id", reqId)
            put("type", "request")
            put("uri", "ssap://com.webos.applicationManager/listLaunchPoints")
        }
        socket.send(req.toString())
        withTimeoutOrNull(4000L) { deferred.await() } ?: emptyList()
    }

    private fun parseLaunchPoints(array: JSONArray?): List<TvAppShortcut> {
        if (array == null) return emptyList()
        val list = mutableListOf<TvAppShortcut>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val title = item.optString("title")
            if (id.isNotBlank() && title.isNotBlank()) {
                list.add(TvAppShortcut(id = id, name = title, packageOrAppId = id, isDynamic = true))
            }
        }
        return list
    }

    companion object {
        fun buildRegisterPayload(clientKey: String): String {
            val permissions = JSONArray(
                listOf(
                    "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
                    "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING",
                    "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_POWER", "READ_APP_STATUS",
                    "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE", "READ_RUNNING_APPS",
                    "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST", "READ_INSTALLED_APPS",
                    "CONTROL_MOUSE_AND_KEYBOARD"
                )
            )
            val manifest = JSONObject().apply {
                put("manifestVersion", 1)
                put("permissions", permissions)
            }
            val payload = JSONObject().apply {
                put("forcePairing", false)
                put("pairingType", "PROMPT")
                put("manifest", manifest)
                if (clientKey.isNotBlank()) {
                    put("client-key", clientKey)
                }
            }
            return JSONObject().apply {
                put("type", "register")
                put("id", "register_0")
                put("payload", payload)
            }.toString()
        }

        fun lgAppIdFor(shortcut: TvAppShortcut): String? {
            if (shortcut.isDynamic) return shortcut.packageOrAppId
            return when (shortcut.id) {
                "netflix" -> "netflix"
                "youtube" -> "youtube.leanback.v4"
                "prime" -> "amazon"
                "disney" -> "com.disney.disneyplus-prod"
                "spotify" -> "spotify-beehive"
                else -> shortcut.packageOrAppId.takeIf { it.isNotBlank() }
            }
        }
    }
}
