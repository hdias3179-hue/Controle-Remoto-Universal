package com.example.data.protocol

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Android TV / Google TV Remote Protocol v2 (TLS over ports 6467 Pairing & 6466 Control).
 * Implements length-prefixed Protobuf wire framing, AndroidKeyStore TLS client certificate,
 * 6-character hex PIN secret verification, and RemoteKeyInject / RemoteAppLinkLaunch.
 */
class AndroidTvRemoteV2Adapter(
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
        requiresPairingPin = true,
    )

    private var controlSocket: SSLSocket? = null
    private var pairingSocket: SSLSocket? = null
    private var serverCertificate: X509Certificate? = null
    private var clientCertificate: X509Certificate? = null

    override suspend fun connect(savedCredential: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Android TV Remote v2 TLS...")

        // 1. Attempt control channel directly on port 6466 if already paired (client cert trusted by TV)
        if (savedCredential == "paired") {
            val ctrlResult = openControlChannel()
            if (ctrlResult.state == ConnectionState.CONNECTED) {
                _state.value = ctrlResult
                return@withContext ctrlResult
            }
        }

        // 2. Initiate pairing handshake on port 6467
        try {
            val sslContext = createClientCertSslContext()
            val socket = sslContext.socketFactory.createSocket() as SSLSocket
            socket.connect(InetSocketAddress(device.ipAddress, PAIRING_PORT), 4000)
            socket.startHandshake()
            pairingSocket = socket
            serverCertificate = socket.session.peerCertificates.firstOrNull() as? X509Certificate

            val out = DataOutputStream(socket.outputStream)
            val input = DataInputStream(socket.inputStream)

            // Send PairingRequest (service_name="androidtvremote2", client_name="Universal Remote")
            writeFrame(out, encodePairingRequest("androidtvremote2", "Universal Remote"))
            val requestAck = readFrame(input)
            onLog("AndroidTV pairing ack: ${requestAck.size} bytes")

            // Send PairingOption (ENCODING_TYPE_HEXADECIMAL = 3, symbol_length = 6, role = INPUT = 1)
            writeFrame(out, encodePairingOption())
            val optionAck = readFrame(input)
            onLog("AndroidTV option ack: ${optionAck.size} bytes")

            // Send PairingConfiguration (role = INPUT = 1)
            writeFrame(out, encodePairingConfiguration())
            val configAck = readFrame(input)
            onLog("AndroidTV config ack: ${configAck.size} bytes")

            val awaiting = ProtocolConnectionEvent(
                state = ConnectionState.AWAITING_PAIRING,
                detail = "Enter the 6-character code shown on your Android/Google TV",
                pairingPromptHint = "PIN shown on TV screen (e.g. A1B2C3)"
            )
            _state.value = awaiting
            awaiting
        } catch (t: Throwable) {
            onLog("AndroidTV v2 pairing error: ${t.message}")
            val failed = ProtocolConnectionEvent(
                state = ConnectionState.FAILED,
                detail = t.message ?: "Android TV Remote v2 unreachable on port 6467"
            )
            _state.value = failed
            failed
        }
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        val pin = input.trim().uppercase()
        val socket = pairingSocket
        if (socket == null || socket.isClosed || pin.length < 4) {
            return@withContext ProtocolConnectionEvent(ConnectionState.FAILED, "Invalid pairing session or PIN")
        }

        try {
            val clientPub = clientCertificate?.publicKey as? RSAPublicKey
            val serverPub = serverCertificate?.publicKey as? RSAPublicKey
            if (clientPub == null || serverPub == null) {
                return@withContext ProtocolConnectionEvent(ConnectionState.FAILED, "Missing RSA certificates for pairing hash")
            }

            // Per Android TV Remote v2 spec: secret = SHA-256(clientMod + clientExp + serverMod + serverExp + nonceBytes)
            // First 2 bytes of PIN are decoded as check/nonce bytes in Polo pairing; 6 hex chars = 3 bytes, nonce = last 2 bytes
            val pinBytes = hexToBytes(pin)
            val nonce = if (pinBytes.size >= 3) pinBytes.copyOfRange(1, pinBytes.size) else pinBytes
            val secretHash = computePoloSecret(clientPub, serverPub, nonce)

            val out = DataOutputStream(socket.outputStream)
            val dataIn = DataInputStream(socket.inputStream)
            writeFrame(out, encodePairingSecret(secretHash))
            val secretAck = readFrame(dataIn)
            onLog("AndroidTV secret ack: ${secretAck.size} bytes")
            socket.close()
            pairingSocket = null

            // Now open control socket on port 6466
            val ctrlResult = openControlChannel()
            if (ctrlResult.state == ConnectionState.CONNECTED) {
                val paired = ctrlResult.copy(newCredential = "paired")
                _state.value = paired
                paired
            } else {
                _state.value = ctrlResult
                ctrlResult
            }
        } catch (t: Throwable) {
            val failed = ProtocolConnectionEvent(ConnectionState.FAILED, "PIN rejected: ${t.message}")
            _state.value = failed
            failed
        }
    }

    private fun openControlChannel(): ProtocolConnectionEvent {
        return try {
            controlSocket?.close()
            val sslContext = createClientCertSslContext()
            val socket = sslContext.socketFactory.createSocket() as SSLSocket
            socket.connect(InetSocketAddress(device.ipAddress, CONTROL_PORT), 4000)
            socket.startHandshake()
            controlSocket = socket

            val out = DataOutputStream(socket.outputStream)
            val dataIn = DataInputStream(socket.inputStream)

            // Read RemoteConfigure from server & reply with RemoteConfigure
            val serverCfg = readFrame(dataIn)
            onLog("AndroidTV RemoteConfigure RX: ${serverCfg.size} bytes")
            writeFrame(out, encodeRemoteConfigure())

            // Read RemoteSetActive & reply with RemoteSetActive(features = 0x1F)
            val serverActive = readFrame(dataIn)
            onLog("AndroidTV RemoteSetActive RX: ${serverActive.size} bytes")
            writeFrame(out, encodeRemoteSetActive())

            ProtocolConnectionEvent(ConnectionState.CONNECTED, "Android TV Remote v2 connected")
        } catch (t: Throwable) {
            ProtocolConnectionEvent(ConnectionState.FAILED, t.message ?: "Control port 6466 failed")
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        try { pairingSocket?.close() } catch (_: Throwable) {}
        try { controlSocket?.close() } catch (_: Throwable) {}
        pairingSocket = null
        controlSocket = null
        _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED)
    }

    override suspend fun checkReachable(): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(device.ipAddress, CONTROL_PORT), 1500)
                true
            }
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

        val socket = controlSocket
        if (socket == null || socket.isClosed || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Android TV is not connected")
        }

        val keyCode = mapAndroidKeyCode(command)
            ?: return@withContext CommandResult.Unsupported("Key $command not mapped")

        return@withContext try {
            val out = DataOutputStream(socket.outputStream)
            // Send SHORT (3) key press
            writeFrame(out, encodeRemoteKeyInject(keyCode, direction = 3))
            CommandResult.Success
        } catch (t: Throwable) {
            _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED, t.message ?: "Socket closed")
            CommandResult.Failure(t.message ?: "Android TV send failed")
        }
    }

    override suspend fun sendText(text: String): CommandResult = withContext(Dispatchers.IO) {
        val socket = controlSocket
        if (socket == null || socket.isClosed || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Android TV is not connected")
        }
        try {
            val out = DataOutputStream(socket.outputStream)
            // Encode RemoteImeBatchEdit (field 21) -> RemoteEditInfo (insert text)
            writeFrame(out, encodeRemoteImeInsert(text))
            CommandResult.Success
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "IME inject failed")
        }
    }

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult {
        // Map major swipe direction to DPAD key inject
        val cmd = when {
            kotlin.math.abs(dx) > kotlin.math.abs(dy) -> if (dx > 0) RemoteCommand.RIGHT else RemoteCommand.LEFT
            else -> if (dy > 0) RemoteCommand.DOWN else RemoteCommand.UP
        }
        return sendCommand(cmd)
    }

    override suspend fun sendTouchpadClick(): CommandResult = sendCommand(RemoteCommand.OK)

    override suspend fun launchApp(shortcut: TvAppShortcut): CommandResult = withContext(Dispatchers.IO) {
        val socket = controlSocket
        if (socket == null || socket.isClosed || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Android TV is not connected")
        }
        val deepLink = androidTvDeepLinkFor(shortcut)
            ?: return@withContext CommandResult.Unsupported("No deep-link URI for ${shortcut.name}")
        try {
            val out = DataOutputStream(socket.outputStream)
            writeFrame(out, encodeAppLinkLaunch(deepLink))
            CommandResult.Success
        } catch (t: Throwable) {
            CommandResult.Failure(t.message ?: "App launch failed")
        }
    }

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = listOf(
        TvAppShortcut("netflix", "Netflix", "https://www.netflix.com"),
        TvAppShortcut("youtube", "YouTube", "https://www.youtube.com"),
        TvAppShortcut("prime", "Prime Video", "https://app.primevideo.com"),
        TvAppShortcut("disney", "Disney+", "https://www.disneyplus.com"),
        TvAppShortcut("spotify", "Spotify", "https://open.spotify.com"),
    )

    private fun createClientCertSslContext(): SSLContext {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(CLIENT_CERT_ALIAS)) {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            val now = Date()
            val expiry = Date(now.time + 1000L * 60 * 60 * 24 * 3650)
            val spec = KeyGenParameterSpec.Builder(
                CLIENT_CERT_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(X500Principal("CN=UniversalRemoteAndroid"))
                .setCertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis()))
                .setCertificateNotBefore(now)
                .setCertificateNotAfter(expiry)
                .build()
            kpg.initialize(spec)
            kpg.generateKeyPair()
        }
        clientCertificate = ks.getCertificate(CLIENT_CERT_ALIAS) as? X509Certificate

        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, null)

        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })

        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, trustAll, SecureRandom())
        }
    }

    companion object {
        const val CONTROL_PORT = 6466
        const val PAIRING_PORT = 6467
        private const val CLIENT_CERT_ALIAS = "android_tv_remote_v2_client"

        fun androidTvDeepLinkFor(shortcut: TvAppShortcut): String? = when (shortcut.id) {
            "netflix" -> "https://www.netflix.com"
            "youtube" -> "https://www.youtube.com"
            "prime" -> "https://app.primevideo.com"
            "disney" -> "https://www.disneyplus.com"
            "spotify" -> "https://open.spotify.com"
            else -> shortcut.packageOrAppId.takeIf { it.startsWith("http") }
        }

        // Standard Android KeyEvent codes used by RemoteKeyInject
        fun mapAndroidKeyCode(command: RemoteCommand): Int? = when (command) {
            RemoteCommand.POWER -> 26       // KEYCODE_POWER
            RemoteCommand.VOLUME_UP -> 24   // KEYCODE_VOLUME_UP
            RemoteCommand.VOLUME_DOWN -> 25 // KEYCODE_VOLUME_DOWN
            RemoteCommand.MUTE -> 164       // KEYCODE_VOLUME_MUTE
            RemoteCommand.CHANNEL_UP -> 166 // KEYCODE_CHANNEL_UP
            RemoteCommand.CHANNEL_DOWN -> 167 // KEYCODE_CHANNEL_DOWN
            RemoteCommand.HOME -> 3         // KEYCODE_HOME
            RemoteCommand.BACK -> 4         // KEYCODE_BACK
            RemoteCommand.MENU -> 82        // KEYCODE_MENU
            RemoteCommand.SETTINGS -> 176   // KEYCODE_SETTINGS
            RemoteCommand.OK -> 23          // KEYCODE_DPAD_CENTER
            RemoteCommand.UP -> 19          // KEYCODE_DPAD_UP
            RemoteCommand.DOWN -> 20        // KEYCODE_DPAD_DOWN
            RemoteCommand.LEFT -> 21        // KEYCODE_DPAD_LEFT
            RemoteCommand.RIGHT -> 22       // KEYCODE_DPAD_RIGHT
            RemoteCommand.PLAY -> 126       // KEYCODE_MEDIA_PLAY
            RemoteCommand.PAUSE -> 127      // KEYCODE_MEDIA_PAUSE
            RemoteCommand.PLAY_PAUSE -> 85  // KEYCODE_MEDIA_PLAY_PAUSE
            RemoteCommand.FAST_FORWARD -> 90 // KEYCODE_MEDIA_FAST_FORWARD
            RemoteCommand.REWIND -> 89      // KEYCODE_MEDIA_REWIND
            RemoteCommand.INPUT_SOURCE -> 178 // KEYCODE_TV_INPUT
            RemoteCommand.HDMI_1 -> 243       // KEYCODE_TV_INPUT_HDMI_1
            RemoteCommand.HDMI_2 -> 244       // KEYCODE_TV_INPUT_HDMI_2
            RemoteCommand.HDMI_3 -> 245       // KEYCODE_TV_INPUT_HDMI_3
            RemoteCommand.HDMI_4 -> 246       // KEYCODE_TV_INPUT_HDMI_4
            RemoteCommand.INPUT_TV -> 170     // KEYCODE_TV
            RemoteCommand.BACKSPACE -> 67   // KEYCODE_DEL
            RemoteCommand.ENTER -> 66       // KEYCODE_ENTER
        }

        // --- Minimal Protobuf Wire Encoder for Android TV Remote v2 ---

        private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
            var v = value
            while ((v and 0x7F.inv()) != 0) {
                out.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            out.write(v and 0x7F)
        }

        private fun fieldVarint(out: ByteArrayOutputStream, fieldNum: Int, value: Int) {
            writeVarint(out, (fieldNum shl 3) or 0)
            writeVarint(out, value)
        }

        private fun fieldBytes(out: ByteArrayOutputStream, fieldNum: Int, data: ByteArray) {
            writeVarint(out, (fieldNum shl 3) or 2)
            writeVarint(out, data.size)
            out.write(data)
        }

        private fun fieldString(out: ByteArrayOutputStream, fieldNum: Int, value: String) {
            fieldBytes(out, fieldNum, value.toByteArray(Charsets.UTF_8))
        }

        fun encodePairingRequest(serviceName: String, clientName: String): ByteArray {
            val req = ByteArrayOutputStream().apply {
                fieldString(this, 1, serviceName)
                fieldString(this, 2, clientName)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 2) // protocol_version = 2
                fieldVarint(this, 2, 200) // status = OK
                fieldBytes(this, 10, req) // pairing_request
            }.toByteArray()
        }

        fun encodePairingOption(): ByteArray {
            val enc = ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 3) // ENCODING_TYPE_HEXADECIMAL
                fieldVarint(this, 2, 6) // symbol_length = 6
            }.toByteArray()
            val opt = ByteArrayOutputStream().apply {
                fieldBytes(this, 1, enc) // input_encodings
                fieldVarint(this, 3, 1) // preferred_role = ROLE_TYPE_INPUT
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 2)
                fieldVarint(this, 2, 200)
                fieldBytes(this, 20, opt)
            }.toByteArray()
        }

        fun encodePairingConfiguration(): ByteArray {
            val enc = ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 3)
                fieldVarint(this, 2, 6)
            }.toByteArray()
            val cfg = ByteArrayOutputStream().apply {
                fieldBytes(this, 1, enc)
                fieldVarint(this, 2, 1) // ROLE_TYPE_INPUT
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 2)
                fieldVarint(this, 2, 200)
                fieldBytes(this, 30, cfg)
            }.toByteArray()
        }

        fun encodePairingSecret(secret: ByteArray): ByteArray {
            val msg = ByteArrayOutputStream().apply {
                fieldBytes(this, 1, secret)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 2)
                fieldVarint(this, 2, 200)
                fieldBytes(this, 40, msg)
            }.toByteArray()
        }

        fun encodeRemoteConfigure(): ByteArray {
            val deviceInfo = ByteArrayOutputStream().apply {
                fieldString(this, 1, "UniversalRemote")
                fieldString(this, 2, "Android")
                fieldVarint(this, 3, 1)
                fieldString(this, 4, "1.0")
                fieldString(this, 5, "com.aistudio.universalremote")
            }.toByteArray()
            val cfg = ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 622) // code1 feature mask
                fieldBytes(this, 2, deviceInfo)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldBytes(this, 1, cfg)
            }.toByteArray()
        }

        fun encodeRemoteSetActive(): ByteArray {
            val active = ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 622)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldBytes(this, 2, active)
            }.toByteArray()
        }

        fun encodeRemoteKeyInject(keyCode: Int, direction: Int): ByteArray {
            val inject = ByteArrayOutputStream().apply {
                fieldVarint(this, 1, keyCode)
                fieldVarint(this, 2, direction)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldBytes(this, 10, inject)
            }.toByteArray()
        }

        fun encodeRemoteImeInsert(text: String): ByteArray {
            val editInfo = ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 1) // insert
                fieldString(this, 2, text)
            }.toByteArray()
            val batch = ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 0)
                fieldVarint(this, 2, 0)
                fieldBytes(this, 3, editInfo)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldBytes(this, 21, batch)
            }.toByteArray()
        }

        fun encodeAppLinkLaunch(url: String): ByteArray {
            val launch = ByteArrayOutputStream().apply {
                fieldString(this, 1, url)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldBytes(this, 90, launch)
            }.toByteArray()
        }

        private fun writeFrame(out: DataOutputStream, payload: ByteArray) {
            val lenHeader = ByteArrayOutputStream().also { writeVarint(it, payload.size) }.toByteArray()
            out.write(lenHeader)
            out.write(payload)
            out.flush()
        }

        private fun readFrame(input: DataInputStream): ByteArray {
            var len = 0
            var shift = 0
            while (true) {
                val b = input.readByte().toInt() and 0xFF
                len = len or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            if (len <= 0 || len > 65536) return ByteArray(0)
            val buf = ByteArray(len)
            input.readFully(buf)
            return buf
        }

        private fun hexToBytes(hex: String): ByteArray {
            val clean = if (hex.length % 2 == 1) "0$hex" else hex
            return ByteArray(clean.length / 2) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }

        private fun computePoloSecret(client: RSAPublicKey, server: RSAPublicKey, nonce: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(stripLeadingZero(client.modulus.toByteArray()))
            digest.update(stripLeadingZero(client.publicExponent.toByteArray()))
            digest.update(stripLeadingZero(server.modulus.toByteArray()))
            digest.update(stripLeadingZero(server.publicExponent.toByteArray()))
            digest.update(nonce)
            return digest.digest()
        }

        private fun stripLeadingZero(bytes: ByteArray): ByteArray {
            return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
        }
    }
}
