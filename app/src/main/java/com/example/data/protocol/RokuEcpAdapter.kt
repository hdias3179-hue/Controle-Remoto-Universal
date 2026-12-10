package com.example.data.protocol

import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

/**
 * Roku External Control Protocol (ECP) over HTTP port 8060.
 * Used by Roku TV, TCL Roku TV, and Hisense Roku TV models.
 */
class RokuEcpAdapter(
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
        supportsTouchpad = false, // Roku ECP exposes D-pad keypresses, not relative pointer cursor
        supportsKeyboard = true,
        supportsAppLaunch = true,
        supportsDynamicAppList = true,
        supportsInputSource = true,
    )

    private val port: Int get() = if (device.port > 0) device.port else 8060
    private val baseUrl: String get() = "http://${device.ipAddress}:$port"

    override suspend fun connect(savedCredential: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Roku ECP...")
        try {
            val req = Request.Builder().url("$baseUrl/query/device-info").get().build()
            LanNetworkClients.httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val event = ProtocolConnectionEvent(ConnectionState.CONNECTED, "Roku ECP active")
                    _state.value = event
                    onLog("Roku connected at $baseUrl")
                    return@withContext event
                } else {
                    val failed = ProtocolConnectionEvent(ConnectionState.FAILED, "HTTP ${resp.code}")
                    _state.value = failed
                    return@withContext failed
                }
            }
        } catch (t: Throwable) {
            val failed = ProtocolConnectionEvent(ConnectionState.FAILED, t.message ?: "Roku unreachable")
            _state.value = failed
            failed
        }
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent = connect(input)

    override suspend fun disconnect() {
        _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED)
    }

    override suspend fun checkReachable(): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$baseUrl/query/device-info").get().build()
            LanNetworkClients.httpClient.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun sendCommand(command: RemoteCommand): CommandResult = withContext(Dispatchers.IO) {
        if (command == RemoteCommand.POWER && _state.value.state != ConnectionState.CONNECTED && device.macAddress.isNotBlank()) {
            if (WakeOnLanSender.sendMagicPacket(device.macAddress, device.ipAddress)) {
                return@withContext CommandResult.Success
            }
        }
        val key = mapKey(command)
            ?: return@withContext CommandResult.Unsupported("Command $command unsupported by Roku ECP")
        postKeypress(key)
    }

    override suspend fun sendText(text: String): CommandResult = withContext(Dispatchers.IO) {
        for (ch in text) {
            val encoded = URLEncoder.encode(ch.toString(), StandardCharsets.UTF_8.name()).replace("+", "%20")
            val result = postKeypress("Lit_$encoded")
            if (result !is CommandResult.Success) return@withContext result
        }
        CommandResult.Success
    }

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult {
        return CommandResult.Unsupported("Roku ECP does not expose a mouse pointer; use D-Pad or swipe gestures")
    }

    override suspend fun sendTouchpadClick(): CommandResult = sendCommand(RemoteCommand.OK)

    override suspend fun launchApp(shortcut: TvAppShortcut): CommandResult = withContext(Dispatchers.IO) {
        val channelId = if (shortcut.isDynamic) {
            shortcut.packageOrAppId
        } else {
            val installed = fetchInstalledApps()
            installed.firstOrNull { it.name.contains(shortcut.name, ignoreCase = true) }?.packageOrAppId
                ?: knownRokuChannelId(shortcut.id)
                ?: return@withContext CommandResult.Unsupported("${shortcut.name} is not installed on this Roku TV")
        }
        try {
            val req = Request.Builder()
                .url("$baseUrl/launch/$channelId")
                .post(ByteArray(0).toRequestBody(null))
                .build()
            LanNetworkClients.httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) CommandResult.Success
                else CommandResult.Failure("Roku launch returned HTTP ${resp.code}")
            }
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "Roku launch failed")
        }
    }

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$baseUrl/query/apps").get().build()
            LanNetworkClients.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val xml = resp.body?.string().orEmpty()
                parseRokuAppsXml(xml)
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun postKeypress(key: String): CommandResult {
        return try {
            val req = Request.Builder()
                .url("$baseUrl/keypress/$key")
                .post(ByteArray(0).toRequestBody(null))
                .build()
            LanNetworkClients.httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) CommandResult.Success
                else CommandResult.Failure("Roku ECP HTTP ${resp.code}")
            }
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "Roku request failed")
        }
    }

    companion object {
        fun mapKey(command: RemoteCommand): String? = when (command) {
            RemoteCommand.POWER -> "Power"
            RemoteCommand.VOLUME_UP -> "VolumeUp"
            RemoteCommand.VOLUME_DOWN -> "VolumeDown"
            RemoteCommand.MUTE -> "VolumeMute"
            RemoteCommand.CHANNEL_UP -> "ChannelUp"
            RemoteCommand.CHANNEL_DOWN -> "ChannelDown"
            RemoteCommand.HOME -> "Home"
            RemoteCommand.BACK -> "Back"
            RemoteCommand.MENU -> "Info"
            RemoteCommand.SETTINGS -> "Info"
            RemoteCommand.OK -> "Select"
            RemoteCommand.UP -> "Up"
            RemoteCommand.DOWN -> "Down"
            RemoteCommand.LEFT -> "Left"
            RemoteCommand.RIGHT -> "Right"
            RemoteCommand.PLAY -> "Play"
            RemoteCommand.PAUSE -> "Play"
            RemoteCommand.PLAY_PAUSE -> "Play"
            RemoteCommand.FAST_FORWARD -> "Fwd"
            RemoteCommand.REWIND -> "Rev"
            RemoteCommand.INPUT_SOURCE -> "InputTuner"
            RemoteCommand.HDMI_1 -> "InputHDMI1"
            RemoteCommand.HDMI_2 -> "InputHDMI2"
            RemoteCommand.HDMI_3 -> "InputHDMI3"
            RemoteCommand.HDMI_4 -> "InputHDMI4"
            RemoteCommand.INPUT_TV -> "InputTuner"
            RemoteCommand.BACKSPACE -> "Backspace"
            RemoteCommand.ENTER -> "Enter"
        }

        fun knownRokuChannelId(id: String): String? = when (id) {
            "netflix" -> "12"
            "youtube" -> "837"
            "prime" -> "13"
            "disney" -> "291097"
            "spotify" -> "22297"
            else -> null
        }

        fun parseRokuAppsXml(xml: String): List<TvAppShortcut> {
            if (xml.isBlank()) return emptyList()
            val apps = mutableListOf<TvAppShortcut>()
            return try {
                val factory = XmlPullParserFactory.newInstance()
                val parser = factory.newPullParser()
                parser.setInput(StringReader(xml))
                var event = parser.eventType
                var currentId: String? = null
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            if (parser.name == "app") {
                                currentId = parser.getAttributeValue(null, "id")
                            }
                        }
                        XmlPullParser.TEXT -> {
                            val title = parser.text?.trim().orEmpty()
                            val id = currentId
                            if (!id.isNullOrBlank() && title.isNotBlank()) {
                                apps.add(TvAppShortcut(id = id, name = title, packageOrAppId = id, isDynamic = true))
                                currentId = null
                            }
                        }
                    }
                    event = parser.next()
                }
                apps
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }
}
