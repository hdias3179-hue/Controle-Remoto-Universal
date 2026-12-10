package com.example.data.protocol

import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Hisense Smart TV (VIDAA OS) MQTT Remote Control (port 36669).
 * Note: Many newer Hisense TVs run Roku OS (8060) or Google/Android TV (6466); discovery
 * detects those automatically. Native VIDAA TVs use MQTT 3.1.1 on port 36669 with TLS & client certs
 * on 2021+ firmware, or plain TCP MQTT on legacy models.
 */
class HisenseVidaaAdapter(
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
        supportsAppLaunch = false,
        supportsInputSource = true,
        requiresPairingPin = true,
    )

    private var mqttSocket: Socket? = null
    private val port: Int get() = if (device.port > 0) device.port else 36669

    override suspend fun connect(savedCredential: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Hisense VIDAA MQTT...")
        try {
            val socket = Socket()
            socket.connect(InetSocketAddress(device.ipAddress, port), 3000)
            socket.soTimeout = 3000
            val out = socket.getOutputStream()
            val input = socket.getInputStream()

            // MQTT 3.1.1 CONNECT packet (clientId = UniversalRemote)
            out.write(buildMqttConnectPacket("UniversalRemote"))
            out.flush()

            val header = ByteArray(4)
            val read = input.read(header)
            if (read >= 4 && header[0] == 0x20.toByte() && header[3] == 0x00.toByte()) {
                mqttSocket = socket
                val event = ProtocolConnectionEvent(ConnectionState.CONNECTED, "Hisense VIDAA MQTT connected")
                _state.value = event
                onLog("Hisense VIDAA plain MQTT connected on port $port")
                return@withContext event
            } else {
                socket.close()
                val incompatible = ProtocolConnectionEvent(
                    state = ConnectionState.INCOMPATIBLE,
                    detail = "Hisense VIDAA firmware requires TLS mutual-auth client certificate (RemoteNOW cert) or TV runs Android/Roku OS."
                )
                _state.value = incompatible
                return@withContext incompatible
            }
        } catch (t: Throwable) {
            val failed = ProtocolConnectionEvent(
                state = ConnectionState.FAILED,
                detail = t.message ?: "Hisense VIDAA unreachable on port $port"
            )
            _state.value = failed
            failed
        }
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent = connect(input)

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        try { mqttSocket?.close() } catch (_: Throwable) {}
        mqttSocket = null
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
        val socket = mqttSocket
        if (socket == null || socket.isClosed || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Hisense TV not connected")
        }
        val key = mapKey(command)
            ?: return@withContext CommandResult.Unsupported("Key $command not supported on VIDAA")
        val topic = "/remoteapp/tv/remote_service/UniversalRemote/actions/sendkey"
        return@withContext try {
            val out = socket.getOutputStream()
            out.write(buildMqttPublishPacket(topic, key))
            out.flush()
            CommandResult.Success
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "VIDAA MQTT publish failed")
        }
    }

    override suspend fun sendText(text: String): CommandResult =
        CommandResult.Unsupported("VIDAA MQTT requires specialized IME topic not available on this firmware")

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult =
        CommandResult.Unsupported("VIDAA uses D-Pad navigation")

    override suspend fun sendTouchpadClick(): CommandResult = sendCommand(RemoteCommand.OK)

    override suspend fun launchApp(shortcut: TvAppShortcut): CommandResult =
        CommandResult.Unsupported("App launch on Hisense VIDAA requires RemoteNOW authenticated certificate")

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = emptyList()

    companion object {
        fun mapKey(command: RemoteCommand): String? = when (command) {
            RemoteCommand.POWER -> "KEY_POWER"
            RemoteCommand.VOLUME_UP -> "KEY_VOLUMEUP"
            RemoteCommand.VOLUME_DOWN -> "KEY_VOLUMEDOWN"
            RemoteCommand.MUTE -> "KEY_MUTE"
            RemoteCommand.CHANNEL_UP -> "KEY_CHANNELUP"
            RemoteCommand.CHANNEL_DOWN -> "KEY_CHANNELDOWN"
            RemoteCommand.HOME -> "KEY_HOME"
            RemoteCommand.BACK -> "KEY_RETURNS"
            RemoteCommand.MENU -> "KEY_MENU"
            RemoteCommand.SETTINGS -> "KEY_SETTINGS"
            RemoteCommand.OK, RemoteCommand.ENTER -> "KEY_OK"
            RemoteCommand.UP -> "KEY_UP"
            RemoteCommand.DOWN -> "KEY_DOWN"
            RemoteCommand.LEFT -> "KEY_LEFT"
            RemoteCommand.RIGHT -> "KEY_RIGHT"
            RemoteCommand.PLAY -> "KEY_PLAY"
            RemoteCommand.PAUSE -> "KEY_PAUSE"
            RemoteCommand.PLAY_PAUSE -> "KEY_PLAY"
            RemoteCommand.FAST_FORWARD -> "KEY_FORWARDS"
            RemoteCommand.REWIND -> "KEY_BACKWARDS"
            RemoteCommand.INPUT_SOURCE -> "KEY_SOURCE"
            RemoteCommand.INPUT_TV -> "KEY_TV"
            RemoteCommand.HDMI_1, RemoteCommand.HDMI_2, RemoteCommand.HDMI_3, RemoteCommand.HDMI_4 -> null
            RemoteCommand.BACKSPACE -> "KEY_RETURNS"
        }

        private fun buildMqttConnectPacket(clientId: String): ByteArray {
            val variableHeader = byteArrayOf(
                0x00, 0x04, 'M'.code.toByte(), 'Q'.code.toByte(), 'T'.code.toByte(), 'T'.code.toByte(),
                0x04, // MQTT 3.1.1
                0x02, // Clean session
                0x00, 0x3C // KeepAlive 60s
            )
            val idBytes = clientId.toByteArray(Charsets.UTF_8)
            val payload = ByteArrayOutputStream().apply {
                write((idBytes.size shr 8) and 0xFF)
                write(idBytes.size and 0xFF)
                write(idBytes)
            }.toByteArray()
            val remaining = variableHeader.size + payload.size
            return ByteArrayOutputStream().apply {
                write(0x10) // CONNECT
                write(remaining)
                write(variableHeader)
                write(payload)
            }.toByteArray()
        }

        private fun buildMqttPublishPacket(topic: String, message: String): ByteArray {
            val topicBytes = topic.toByteArray(Charsets.UTF_8)
            val msgBytes = message.toByteArray(Charsets.UTF_8)
            val remaining = 2 + topicBytes.size + msgBytes.size
            return ByteArrayOutputStream().apply {
                write(0x30) // PUBLISH QoS 0
                write(remaining)
                write((topicBytes.size shr 8) and 0xFF)
                write(topicBytes.size and 0xFF)
                write(topicBytes)
                write(msgBytes)
            }.toByteArray()
        }
    }
}
