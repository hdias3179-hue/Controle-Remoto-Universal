package com.example.data.protocol

import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Philips JointSpace API (v6 over HTTP port 1925 / HTTPS port 1926).
 */
class PhilipsJointSpaceAdapter(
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
        supportsTouchpad = false,
        supportsKeyboard = false,
        supportsAppLaunch = true,
        supportsDynamicAppList = true,
        supportsInputSource = true,
    )

    private var activeScheme = "http"
    private var activePort = 1925

    private val baseUrl: String get() = "$activeScheme://${device.ipAddress}:$activePort/6"
    private fun client() = if (activeScheme == "https") LanNetworkClients.localTlsHttpClient else LanNetworkClients.httpClient

    override suspend fun connect(savedCredential: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Philips JointSpace...")
        val candidates = listOf("http" to 1925, "https" to 1926)
        for ((scheme, port) in candidates) {
            activeScheme = scheme
            activePort = port
            try {
                val req = Request.Builder().url("$baseUrl/system").get().build()
                client().newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val event = ProtocolConnectionEvent(ConnectionState.CONNECTED, "Philips JointSpace ($scheme:$port)")
                        _state.value = event
                        onLog("Philips connected at $baseUrl")
                        return@withContext event
                    } else if (resp.code == 401) {
                        val fail = ProtocolConnectionEvent(
                            ConnectionState.INCOMPATIBLE,
                            "Philips Android TV requires Digest/PIN pairing (API v6 HTTPS auth)"
                        )
                        _state.value = fail
                        return@withContext fail
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val failed = ProtocolConnectionEvent(ConnectionState.FAILED, "Philips JointSpace unreachable on 1925/1926")
        _state.value = failed
        failed
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent = connect(input)

    override suspend fun disconnect() {
        _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED)
    }

    override suspend fun checkReachable(): Boolean = withContext(Dispatchers.IO) {
        listOf(1925, 1926).any { p ->
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(device.ipAddress, p), 1200)
                    true
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    override suspend fun sendCommand(command: RemoteCommand): CommandResult = withContext(Dispatchers.IO) {
        val key = mapKey(command)
            ?: return@withContext CommandResult.Unsupported("Command $command unsupported on Philips JointSpace")
        val body = JSONObject().put("key", key).toString()
        val req = Request.Builder()
            .url("$baseUrl/input/key")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        try {
            client().newCall(req).execute().use { resp ->
                if (resp.isSuccessful) CommandResult.Success
                else CommandResult.Failure("Philips JointSpace HTTP ${resp.code}")
            }
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "Philips send failed")
        }
    }

    override suspend fun sendText(text: String): CommandResult {
        return CommandResult.Unsupported("Philips JointSpace /input/key does not support raw text injection")
    }

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult {
        return CommandResult.Unsupported("Philips JointSpace uses D-pad navigation")
    }

    override suspend fun sendTouchpadClick(): CommandResult = sendCommand(RemoteCommand.OK)

    override suspend fun launchApp(shortcut: TvAppShortcut): CommandResult = withContext(Dispatchers.IO) {
        val apps = fetchInstalledApps()
        val targetId = if (shortcut.isDynamic) shortcut.packageOrAppId else {
            apps.firstOrNull { it.name.contains(shortcut.name, ignoreCase = true) }?.packageOrAppId
        } ?: return@withContext CommandResult.Unsupported("${shortcut.name} not reported by Philips TV")

        val body = JSONObject().apply {
            put("intent", JSONObject().apply {
                put("component", JSONObject().put("packageName", targetId))
                put("action", "Intent.ACTION_MAIN")
            })
        }
        val req = Request.Builder()
            .url("$baseUrl/activities/launch")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        try {
            client().newCall(req).execute().use { resp ->
                if (resp.isSuccessful) CommandResult.Success
                else CommandResult.Failure("Philips launch HTTP ${resp.code}")
            }
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "Philips launch failed")
        }
    }

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$baseUrl/applications").get().build()
            client().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONArray("applications") ?: JSONArray()
                val list = mutableListOf<TvAppShortcut>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val label = obj.optString("label")
                    val pkg = obj.optJSONObject("intent")?.optJSONObject("component")?.optString("packageName") ?: obj.optString("id")
                    if (label.isNotBlank() && pkg.isNotBlank()) {
                        list.add(TvAppShortcut(id = pkg, name = label, packageOrAppId = pkg, isDynamic = true))
                    }
                }
                list
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    companion object {
        fun mapKey(command: RemoteCommand): String? = when (command) {
            RemoteCommand.POWER -> "Standby"
            RemoteCommand.VOLUME_UP -> "VolumeUp"
            RemoteCommand.VOLUME_DOWN -> "VolumeDown"
            RemoteCommand.MUTE -> "Mute"
            RemoteCommand.CHANNEL_UP -> "ChannelStepUp"
            RemoteCommand.CHANNEL_DOWN -> "ChannelStepDown"
            RemoteCommand.HOME -> "Home"
            RemoteCommand.BACK -> "Back"
            RemoteCommand.MENU -> "Options"
            RemoteCommand.SETTINGS -> "Adjust"
            RemoteCommand.OK, RemoteCommand.ENTER -> "Confirm"
            RemoteCommand.UP -> "CursorUp"
            RemoteCommand.DOWN -> "CursorDown"
            RemoteCommand.LEFT -> "CursorLeft"
            RemoteCommand.RIGHT -> "CursorRight"
            RemoteCommand.PLAY -> "Play"
            RemoteCommand.PAUSE -> "Pause"
            RemoteCommand.PLAY_PAUSE -> "PlayPause"
            RemoteCommand.FAST_FORWARD -> "FastForward"
            RemoteCommand.REWIND -> "Rewind"
            RemoteCommand.INPUT_SOURCE -> "Source"
            RemoteCommand.INPUT_TV -> "WatchTV"
            RemoteCommand.HDMI_1, RemoteCommand.HDMI_2, RemoteCommand.HDMI_3, RemoteCommand.HDMI_4 -> null
            RemoteCommand.BACKSPACE -> "Back"
        }
    }
}
