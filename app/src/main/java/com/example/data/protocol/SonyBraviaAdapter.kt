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
 * Sony BRAVIA IP Control / REST JSON-RPC & IRCC-IP SOAP Protocol (port 80).
 * Uses Pre-Shared Key (X-Auth-PSK) configured under Settings -> Network -> Home Network -> IP Control on the TV.
 */
class SonyBraviaAdapter(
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
        requiresPreSharedKey = true,
    )

    private var activePsk: String = ""
    private val port: Int get() = if (device.port > 0) device.port else 80
    private val baseUrl: String get() = "http://${device.ipAddress}:$port"

    override suspend fun connect(savedCredential: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Sony BRAVIA IP Control...")
        activePsk = savedCredential

        try {
            // 1. Query unauthenticated system information to verify this is a BRAVIA endpoint
            val infoReq = buildJsonRpcRequest("$baseUrl/sony/system", "getInterfaceInformation", JSONArray())
            LanNetworkClients.httpClient.newCall(infoReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val fail = ProtocolConnectionEvent(ConnectionState.FAILED, "Sony HTTP ${resp.code}")
                    _state.value = fail
                    return@withContext fail
                }
            }

            // 2. Test authenticated endpoint (/sony/system getPowerStatus)
            val authReq = buildJsonRpcRequest("$baseUrl/sony/system", "getPowerStatus", JSONArray(), activePsk)
            LanNetworkClients.httpClient.newCall(authReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401 || resp.code == 403 || body.contains("\"error\"")) {
                    val awaiting = ProtocolConnectionEvent(
                        state = ConnectionState.AWAITING_PAIRING,
                        detail = "Enter Sony BRAVIA Pre-Shared Key (PSK)",
                        pairingPromptHint = "TV Settings > Network > IP Control > Pre-Shared Key"
                    )
                    _state.value = awaiting
                    return@withContext awaiting
                }
                val connected = ProtocolConnectionEvent(
                    state = ConnectionState.CONNECTED,
                    detail = "Sony BRAVIA connected",
                    newCredential = activePsk.ifBlank { null }
                )
                _state.value = connected
                onLog("Sony BRAVIA authenticated at $baseUrl")
                return@withContext connected
            }
        } catch (t: Throwable) {
            val failed = ProtocolConnectionEvent(ConnectionState.FAILED, t.message ?: "Sony TV unreachable")
            _state.value = failed
            failed
        }
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent {
        return connect(input.trim())
    }

    override suspend fun disconnect() {
        _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED)
    }

    override suspend fun checkReachable(): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(device.ipAddress, port), 1500)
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
        val irccCode = mapIrccCode(command)
            ?: return@withContext CommandResult.Unsupported("Command $command unsupported on Sony IRCC")

        val soapBody = buildIrccSoapEnvelope(irccCode)
        val reqBuilder = Request.Builder()
            .url("$baseUrl/sony/IRCC")
            .addHeader("Content-Type", "text/xml; charset=UTF-8")
            .addHeader("SOAPACTION", "\"urn:schemas-sony-com:service:IRCC:1#X_SendIRCC\"")
            .post(soapBody.toRequestBody("text/xml; charset=utf-8".toMediaType()))
        if (activePsk.isNotBlank()) {
            reqBuilder.addHeader("X-Auth-PSK", activePsk)
        }

        return@withContext try {
            LanNetworkClients.httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) CommandResult.Success
                else CommandResult.Failure("Sony IRCC HTTP ${resp.code}")
            }
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "Sony IRCC failed")
        }
    }

    override suspend fun sendText(text: String): CommandResult {
        return CommandResult.Unsupported("Sony BRAVIA IRCC-IP does not expose a direct IME text API")
    }

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult {
        return CommandResult.Unsupported("Sony BRAVIA uses D-pad IRCC navigation")
    }

    override suspend fun sendTouchpadClick(): CommandResult = sendCommand(RemoteCommand.OK)

    override suspend fun launchApp(shortcut: TvAppShortcut): CommandResult = withContext(Dispatchers.IO) {
        val uri = if (shortcut.isDynamic) {
            shortcut.packageOrAppId
        } else {
            val apps = fetchInstalledApps()
            apps.firstOrNull { it.name.contains(shortcut.name, ignoreCase = true) }?.packageOrAppId
                ?: return@withContext CommandResult.Unsupported("${shortcut.name} URI not found on Sony TV")
        }

        val params = JSONArray().put(JSONObject().put("uri", uri))
        val req = buildJsonRpcRequest("$baseUrl/sony/appControl", "setActiveApp", params, activePsk)
        try {
            LanNetworkClients.httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) CommandResult.Success
                else CommandResult.Failure("Sony setActiveApp HTTP ${resp.code}")
            }
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "Sony launch failed")
        }
    }

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = withContext(Dispatchers.IO) {
        val req = buildJsonRpcRequest("$baseUrl/sony/appControl", "getApplicationList", JSONArray(), activePsk)
        try {
            LanNetworkClients.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONArray("result")?.optJSONArray(0) ?: return@withContext emptyList()
                val list = mutableListOf<TvAppShortcut>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title")
                    val uri = obj.optString("uri")
                    if (title.isNotBlank() && uri.isNotBlank()) {
                        list.add(TvAppShortcut(id = uri, name = title, packageOrAppId = uri, isDynamic = true))
                    }
                }
                list
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun buildJsonRpcRequest(url: String, method: String, params: JSONArray, psk: String = ""): Request {
        val bodyJson = JSONObject().apply {
            put("method", method)
            put("id", 1)
            put("params", params)
            put("version", "1.0")
        }
        val builder = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
        if (psk.isNotBlank()) {
            builder.addHeader("X-Auth-PSK", psk)
        }
        return builder.build()
    }

    companion object {
        fun buildIrccSoapEnvelope(irccCode: String): String =
            """<?xml version="1.0"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:X_SendIRCC xmlns:u="urn:schemas-sony-com:service:IRCC:1">
      <IRCCCode>$irccCode</IRCCCode>
    </u:X_SendIRCC>
  </s:Body>
</s:Envelope>"""

        // Official Sony BRAVIA IRCC key codes
        fun mapIrccCode(command: RemoteCommand): String? = when (command) {
            RemoteCommand.POWER -> "AAAAAQAAAAEAAAAVAw=="
            RemoteCommand.VOLUME_UP -> "AAAAAQAAAAEAAAASAw=="
            RemoteCommand.VOLUME_DOWN -> "AAAAAQAAAAEAAAATAw=="
            RemoteCommand.MUTE -> "AAAAAQAAAAEAAAAUAw=="
            RemoteCommand.CHANNEL_UP -> "AAAAAQAAAAEAAAAQAw=="
            RemoteCommand.CHANNEL_DOWN -> "AAAAAQAAAAEAAAARAw=="
            RemoteCommand.HOME -> "AAAAAQAAAAEAAABgAw=="
            RemoteCommand.BACK -> "AAAAAgAAAJcAAAAjAw=="
            RemoteCommand.MENU, RemoteCommand.SETTINGS -> "AAAAAgAAAJcAAAA2Aw=="
            RemoteCommand.OK, RemoteCommand.ENTER -> "AAAAAQAAAAEAAABlAw=="
            RemoteCommand.UP -> "AAAAAQAAAAEAAAB0Aw=="
            RemoteCommand.DOWN -> "AAAAAQAAAAEAAAB1Aw=="
            RemoteCommand.LEFT -> "AAAAAQAAAAEAAAA0Aw=="
            RemoteCommand.RIGHT -> "AAAAAQAAAAEAAAAzAw=="
            RemoteCommand.PLAY -> "AAAAAgAAAJcAAAAaAw=="
            RemoteCommand.PAUSE -> "AAAAAgAAAJcAAAAZAw=="
            RemoteCommand.PLAY_PAUSE -> "AAAAAgAAAJcAAAAaAw=="
            RemoteCommand.FAST_FORWARD -> "AAAAAgAAAJcAAAAcAw=="
            RemoteCommand.REWIND -> "AAAAAgAAAJcAAAAbAw=="
            RemoteCommand.INPUT_SOURCE -> "AAAAAQAAAAEAAAAlAw=="
            RemoteCommand.HDMI_1 -> "AAAAAgAAABoAAABaAw=="
            RemoteCommand.HDMI_2 -> "AAAAAgAAABoAAABbAw=="
            RemoteCommand.HDMI_3 -> "AAAAAgAAABoAAABcAw=="
            RemoteCommand.HDMI_4 -> "AAAAAgAAABoAAABdAw=="
            RemoteCommand.INPUT_TV -> "AAAAAQAAAAEAAAAkAw=="
            RemoteCommand.BACKSPACE -> "AAAAAgAAAJcAAAAjAw=="
        }
    }
}
