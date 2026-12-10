package com.example.data.protocol

import android.content.Context
import com.example.model.ConnectionState
import com.example.model.ProtocolCapabilities
import com.example.model.RemoteCommand
import com.example.model.TvAppShortcut
import com.example.model.TvDevice
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Android TV / Google TV Remote Protocol v2 (TLS over ports 6467 Pairing & 6466 Control).
 * Implements length-prefixed Protobuf wire framing, persisted software PKCS12 RSA-2048
 * client certificate (avoiding AndroidKeyStore Conscrypt RSA-PSS/digest HAL errors),
 * 6-character hex PIN secret verification, and RemoteKeyInject / RemoteAppLinkLaunch.
 */
class AndroidTvRemoteV2Adapter(
    override val device: TvDevice,
    private val context: Context? = null,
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
        _state.value = ProtocolConnectionEvent(ConnectionState.CONNECTING, "Conectando via Android TV Remote v2...")

        // 1. Attempt control channel directly on port 6466 if already paired (client cert trusted by TV)
        if (savedCredential == "paired") {
            val ctrlResult = openControlChannel()
            if (ctrlResult.state == ConnectionState.CONNECTED) {
                _state.value = ctrlResult
                return@withContext ctrlResult
            }
            onLog("AndroidTV control reconnect skipped (${ctrlResult.detail}); starting pairing on 6467")
        }

        // 2. Initiate pairing handshake on port 6467
        try {
            val sslContext = createClientCertSslContext()
            val socket = (sslContext.socketFactory.createSocket() as SSLSocket).apply {
                soTimeout = SOCKET_TIMEOUT_MS
                useClientMode = true
            }
            socket.connect(InetSocketAddress(device.ipAddress, PAIRING_PORT), CONNECT_TIMEOUT_MS)
            socket.startHandshake()
            pairingSocket = socket
            serverCertificate = socket.session.peerCertificates.firstOrNull() as? X509Certificate

            val out = DataOutputStream(socket.outputStream)
            val input = DataInputStream(socket.inputStream)

            // Send PairingRequest (service_name="androidtvremote2", client_name="Universal Remote")
            writeFrame(out, encodePairingRequest("androidtvremote2", "Universal Remote"))
            val requestAck = readFrame(input)
            val reqStatus = parsePairingStatus(requestAck)
            onLog("AndroidTV pairing ack: ${requestAck.size} bytes, status=$reqStatus")
            if (reqStatus != null && reqStatus != STATUS_OK) {
                throw IllegalStateException("TV recusou solicitação de pareamento (código $reqStatus)")
            }

            // Send PairingOption (ENCODING_TYPE_HEXADECIMAL = 3, symbol_length = 6, role = INPUT = 1)
            writeFrame(out, encodePairingOption())
            val optionAck = readFrame(input)
            val optStatus = parsePairingStatus(optionAck)
            onLog("AndroidTV option ack: ${optionAck.size} bytes, status=$optStatus")
            if (optStatus != null && optStatus != STATUS_OK) {
                throw IllegalStateException("TV recusou opções de pareamento (código $optStatus)")
            }

            // Send PairingConfiguration (role = INPUT = 1)
            writeFrame(out, encodePairingConfiguration())
            val configAck = readFrame(input)
            val cfgStatus = parsePairingStatus(configAck)
            onLog("AndroidTV config ack: ${configAck.size} bytes, status=$cfgStatus")
            if (cfgStatus != null && cfgStatus != STATUS_OK) {
                throw IllegalStateException("TV recusou configuração de pareamento (código $cfgStatus)")
            }

            val awaiting = ProtocolConnectionEvent(
                state = ConnectionState.AWAITING_PAIRING,
                detail = "Digite o código de 6 caracteres exibido na tela da TV",
                pairingPromptHint = "Código exibido na TV (ex: A1B2C3)",
            )
            _state.value = awaiting
            awaiting
        } catch (t: Throwable) {
            try { pairingSocket?.close() } catch (_: Throwable) {}
            pairingSocket = null
            onLog("AndroidTV v2 pairing error (${device.ipAddress}:$PAIRING_PORT): ${t.javaClass.simpleName}: ${t.message}")
            val friendlyMessage = formatConnectionError(t, PAIRING_PORT)
            val failed = ProtocolConnectionEvent(
                state = ConnectionState.FAILED,
                detail = friendlyMessage,
            )
            _state.value = failed
            failed
        }
    }

    override suspend fun submitPairingInput(input: String): ProtocolConnectionEvent = withContext(Dispatchers.IO) {
        val pin = input.trim().uppercase()
        if (!pin.matches(Regex("^[0-9A-F]{4,6}$"))) {
            return@withContext ProtocolConnectionEvent(
                ConnectionState.FAILED,
                "Digite exatamente os caracteres hexadecimais (0-9, A-F) exibidos na TV.",
            )
        }
        val socket = pairingSocket
        if (socket == null || socket.isClosed) {
            return@withContext ProtocolConnectionEvent(
                ConnectionState.FAILED,
                "Sessão de pareamento expirada. Toque em Conectar novamente.",
            )
        }

        try {
            val clientPub = clientCertificate?.publicKey as? RSAPublicKey
            val serverPub = serverCertificate?.publicKey as? RSAPublicKey
            if (clientPub == null || serverPub == null) {
                return@withContext ProtocolConnectionEvent(
                    ConnectionState.FAILED,
                    "Certificados RSA da TV ou do celular indisponíveis para pareamento.",
                )
            }

            // Per Android TV Remote v2 spec: secret = SHA-256(clientMod + clientExp + serverMod + serverExp + nonceBytes)
            // First byte of 6-hex-char PIN is prefix/check byte; remaining 2 bytes are the Polo nonce.
            val pinBytes = hexToBytes(pin)
            val nonce = if (pinBytes.size >= 3) pinBytes.copyOfRange(1, pinBytes.size) else pinBytes
            val secretHash = computePoloSecret(clientPub, serverPub, nonce)

            val out = DataOutputStream(socket.outputStream)
            val dataIn = DataInputStream(socket.inputStream)
            writeFrame(out, encodePairingSecret(secretHash))
            val secretAck = readFrame(dataIn)
            val secretStatus = parsePairingStatus(secretAck)
            onLog("AndroidTV secret ack: ${secretAck.size} bytes, status=$secretStatus")
            try { socket.close() } catch (_: Throwable) {}
            pairingSocket = null

            if (secretAck.isEmpty() || (secretStatus != null && secretStatus != STATUS_OK)) {
                val failed = ProtocolConnectionEvent(
                    ConnectionState.FAILED,
                    "Código PIN incorreto ou recusado pela TV.",
                )
                _state.value = failed
                return@withContext failed
            }

            // Now open control socket on port 6466 using the same persisted PKCS12 client certificate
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
            onLog("AndroidTV secret verification error: ${t.javaClass.simpleName}: ${t.message}")
            try { pairingSocket?.close() } catch (_: Throwable) {}
            pairingSocket = null
            val failed = ProtocolConnectionEvent(
                ConnectionState.FAILED,
                "Código PIN recusado ou conexão encerrada pela TV.",
            )
            _state.value = failed
            failed
        }
    }

    private fun openControlChannel(): ProtocolConnectionEvent {
        return try {
            try { controlSocket?.close() } catch (_: Throwable) {}
            val sslContext = createClientCertSslContext()
            val socket = (sslContext.socketFactory.createSocket() as SSLSocket).apply {
                soTimeout = SOCKET_TIMEOUT_MS
                useClientMode = true
            }
            socket.connect(InetSocketAddress(device.ipAddress, CONTROL_PORT), CONNECT_TIMEOUT_MS)
            socket.startHandshake()
            controlSocket = socket

            val out = DataOutputStream(socket.outputStream)
            val dataIn = DataInputStream(socket.inputStream)

            // Read RemoteConfigure from server & reply with RemoteConfigure
            val serverCfg = readFrame(dataIn)
            onLog("AndroidTV RemoteConfigure RX: ${serverCfg.size} bytes")
            writeFrame(out, encodeRemoteConfigure())

            // Read RemoteSetActive & reply with RemoteSetActive(features = 622)
            val serverActive = readFrame(dataIn)
            onLog("AndroidTV RemoteSetActive RX: ${serverActive.size} bytes")
            writeFrame(out, encodeRemoteSetActive())

            ProtocolConnectionEvent(ConnectionState.CONNECTED, "Android TV Remote v2 conectado")
        } catch (t: Throwable) {
            try { controlSocket?.close() } catch (_: Throwable) {}
            controlSocket = null
            onLog("AndroidTV control port 6466 error: ${t.javaClass.simpleName}: ${t.message}")
            ProtocolConnectionEvent(ConnectionState.FAILED, formatConnectionError(t, CONTROL_PORT))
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
            return@withContext CommandResult.Failure("Android TV desconectada")
        }

        val keyCode = mapAndroidKeyCode(command)
            ?: return@withContext CommandResult.Unsupported("Tecla $command não mapeada")

        return@withContext try {
            val out = DataOutputStream(socket.outputStream)
            // Send SHORT (3) key press
            writeFrame(out, encodeRemoteKeyInject(keyCode, direction = 3))
            CommandResult.Success
        } catch (t: Throwable) {
            _state.value = ProtocolConnectionEvent(ConnectionState.DISCONNECTED, t.message ?: "Conexão encerrada")
            CommandResult.Failure("Falha ao enviar comando para a TV")
        }
    }

    override suspend fun sendText(text: String): CommandResult = withContext(Dispatchers.IO) {
        val socket = controlSocket
        if (socket == null || socket.isClosed || _state.value.state != ConnectionState.CONNECTED) {
            return@withContext CommandResult.Failure("Android TV desconectada")
        }
        try {
            val out = DataOutputStream(socket.outputStream)
            // Encode RemoteImeBatchEdit (field 21) -> RemoteEditInfo (insert text)
            writeFrame(out, encodeRemoteImeInsert(text))
            CommandResult.Success
        } catch (t: Throwable) {
            CommandResult.Failure("Falha ao enviar texto para a TV: ${t.message}")
        }
    }

    override suspend fun sendTouchpadDelta(dx: Float, dy: Float): CommandResult {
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
            return@withContext CommandResult.Failure("Android TV desconectada")
        }
        val deepLink = androidTvDeepLinkFor(shortcut)
            ?: return@withContext CommandResult.Unsupported("Sem link direto para ${shortcut.name}")
        try {
            val out = DataOutputStream(socket.outputStream)
            writeFrame(out, encodeAppLinkLaunch(deepLink))
            CommandResult.Success
        } catch (t: Throwable) {
            CommandResult.Failure("Falha ao abrir aplicativo: ${t.message}")
        }
    }

    override suspend fun fetchInstalledApps(): List<TvAppShortcut> = listOf(
        TvAppShortcut("netflix", "Netflix", "https://www.netflix.com"),
        TvAppShortcut("youtube", "YouTube", "https://www.youtube.com"),
        TvAppShortcut("prime", "Prime Video", "https://app.primevideo.com"),
        TvAppShortcut("disney", "Disney+", "https://www.disneyplus.com"),
        TvAppShortcut("spotify", "Spotify", "https://open.spotify.com"),
    )

    internal fun createClientCertSslContext(): SSLContext {
        val ks = loadOrCreatePkcs12KeyStore(context)
        clientCertificate = ks.getCertificate(CLIENT_CERT_ALIAS) as? X509Certificate

        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, P12_PASSWORD)

        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })

        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, trustAll, SecureRandom())
        }
    }

    private fun formatConnectionError(t: Throwable, port: Int): String {
        return when (t) {
            is SocketTimeoutException ->
                "Tempo esgotado ao conectar em ${device.ipAddress}:$port. Confirme se a TV está ligada na mesma rede Wi-Fi."
            is ConnectException ->
                "A TV em ${device.ipAddress} recusou a conexão na porta $port. Verifique se o serviço Android TV Remote está ativo."
            is EOFException ->
                "A TV encerrou o pareamento antes da conclusão."
            is SSLException ->
                "Falha na comunicação segura TLS com ${device.ipAddress}:$port (${t.localizedMessage ?: "protocolo incompatível"})."
            is IllegalStateException ->
                t.message ?: "Erro de pareamento com a TV."
            else ->
                t.message ?: "Não foi possível conectar em ${device.ipAddress}:$port"
        }
    }

    companion object {
        const val CONTROL_PORT = 6466
        const val PAIRING_PORT = 6467
        private const val CONNECT_TIMEOUT_MS = 4500
        private const val SOCKET_TIMEOUT_MS = 10_000
        private const val STATUS_OK = 200
        private const val CLIENT_CERT_ALIAS = "android_tv_remote_v2_client"
        private const val CLIENT_P12_FILENAME = "android_tv_v2_client.p12"
        private val P12_PASSWORD = charArrayOf('u', 'r', '_', 'p', '1', '2', '_', '2', '0', '2', '6')
        private val p12Lock = Any()

        @Volatile
        private var inMemoryKeyStore: KeyStore? = null

        /**
         * Loads or creates a software RSA-2048 + X.509v3 PKCS12 KeyStore persisted in app private filesDir.
         * Software RSA keys support all Conscrypt TLS 1.2 & TLS 1.3 signature algorithms (including RSA-PSS),
         * avoiding AndroidKeyStore TEE OPENSSL_internal errors during client CertificateVerify.
         */
        fun loadOrCreatePkcs12KeyStore(context: Context?): KeyStore = synchronized(p12Lock) {
            val p12File = context?.let { File(it.filesDir, CLIENT_P12_FILENAME) }
            if (p12File != null && p12File.exists()) {
                try {
                    val existing = KeyStore.getInstance("PKCS12")
                    FileInputStream(p12File).use { fis ->
                        existing.load(fis, P12_PASSWORD)
                    }
                    if (existing.containsAlias(CLIENT_CERT_ALIAS) &&
                        existing.getCertificate(CLIENT_CERT_ALIAS) is X509Certificate
                    ) {
                        return@synchronized existing
                    }
                } catch (_: Throwable) {
                    p12File.delete()
                }
            } else if (p12File == null) {
                inMemoryKeyStore?.let { return@synchronized it }
            }

            val kpg = KeyPairGenerator.getInstance("RSA").apply {
                initialize(2048, SecureRandom())
            }
            val keyPair = kpg.generateKeyPair()
            val cert = generateSelfSignedX509Cert(keyPair, "UniversalRemoteAndroid")

            val ks = KeyStore.getInstance("PKCS12").apply {
                load(null, P12_PASSWORD)
                setKeyEntry(CLIENT_CERT_ALIAS, keyPair.private, P12_PASSWORD, arrayOf(cert))
            }

            if (p12File != null) {
                FileOutputStream(p12File).use { fos ->
                    ks.store(fos, P12_PASSWORD)
                }
            } else {
                inMemoryKeyStore = ks
            }
            ks
        }

        /**
         * Pure-Kotlin RFC 5280 DER encoder for a self-signed X.509 v3 certificate signed with SHA256withRSA.
         */
        fun generateSelfSignedX509Cert(keyPair: KeyPair, commonName: String): X509Certificate {
            val now = System.currentTimeMillis()
            val notBefore = Date(now - 24L * 60 * 60 * 1000)
            val notAfter = Date(now + 10L * 365 * 24 * 60 * 60 * 1000)

            val versionV3 = derTag(0xA0, derInteger(BigInteger.valueOf(2)))
            val serial = derInteger(BigInteger(63, SecureRandom()).abs().add(BigInteger.ONE))
            val sigAlg = derSha256WithRsaAlgId()
            val name = derCommonName(commonName)
            val validity = derSequence(derTime(notBefore), derTime(notAfter))
            val spki = keyPair.public.encoded

            val tbsCertificate = derSequence(
                versionV3,
                serial,
                sigAlg,
                name,
                validity,
                name,
                spki,
            )

            val sigBytes = Signature.getInstance("SHA256withRSA").run {
                initSign(keyPair.private)
                update(tbsCertificate)
                sign()
            }
            val sigBitString = derTag(0x03, byteArrayOf(0x00) + sigBytes)
            val certDer = derSequence(tbsCertificate, sigAlg, sigBitString)

            return CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        }

        private fun derSha256WithRsaAlgId(): ByteArray {
            // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption) + NULL
            val oid = byteArrayOf(
                0x06, 0x09,
                0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B,
            )
            val asnNull = byteArrayOf(0x05, 0x00)
            return derSequence(oid, asnNull)
        }

        private fun derCommonName(cn: String): ByteArray {
            // OID 2.5.4.3 (commonName)
            val oid = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)
            val utf8 = derTag(0x0C, cn.toByteArray(Charsets.UTF_8))
            return derSequence(derTag(0x31, derSequence(oid, utf8)))
        }

        private fun derTime(date: Date): ByteArray {
            val utc = TimeZone.getTimeZone("UTC")
            val cal = Calendar.getInstance(utc).apply { time = date }
            val year = cal.get(Calendar.YEAR)
            return if (year in 1950..2049) {
                val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
                derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
            } else {
                val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
                derTag(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
            }
        }

        private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

        private fun derSequence(vararg elements: ByteArray): ByteArray {
            val body = ByteArrayOutputStream().apply {
                for (el in elements) write(el)
            }.toByteArray()
            return derTag(0x30, body)
        }

        private fun derTag(tag: Int, content: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(tag)
            val len = content.size
            if (len < 128) {
                out.write(len)
            } else {
                val lenBytes = mutableListOf<Byte>()
                var rem = len
                while (rem > 0) {
                    lenBytes.add(0, (rem and 0xFF).toByte())
                    rem = rem ushr 8
                }
                out.write(0x80 or lenBytes.size)
                for (b in lenBytes) out.write(b.toInt() and 0xFF)
            }
            out.write(content)
            return out.toByteArray()
        }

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

        /**
         * Parses field 2 (status varint) from an Android TV Remote v2 PairingMessage protobuf payload.
         */
        fun parsePairingStatus(payload: ByteArray): Int? {
            if (payload.isEmpty()) return null
            var idx = 0
            fun readVarint(): Int? {
                var result = 0
                var shift = 0
                while (idx < payload.size) {
                    val b = payload[idx++].toInt() and 0xFF
                    result = result or ((b and 0x7F) shl shift)
                    if ((b and 0x80) == 0) return result
                    shift += 7
                    if (shift > 35) return null
                }
                return null
            }

            while (idx < payload.size) {
                val tag = readVarint() ?: return null
                val fieldNum = tag ushr 3
                val wireType = tag and 0x07
                when (wireType) {
                    0 -> {
                        val value = readVarint() ?: return null
                        if (fieldNum == 2) return value
                    }
                    2 -> {
                        val len = readVarint() ?: return null
                        if (len < 0 || idx + len > payload.size) return null
                        idx += len
                    }
                    1 -> {
                        if (idx + 8 > payload.size) return null
                        idx += 8
                    }
                    5 -> {
                        if (idx + 4 > payload.size) return null
                        idx += 4
                    }
                    else -> return null
                }
            }
            return null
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
                fieldVarint(this, 2, STATUS_OK) // status = OK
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
                fieldVarint(this, 2, STATUS_OK)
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
                fieldVarint(this, 2, STATUS_OK)
                fieldBytes(this, 30, cfg)
            }.toByteArray()
        }

        fun encodePairingSecret(secret: ByteArray): ByteArray {
            val msg = ByteArrayOutputStream().apply {
                fieldBytes(this, 1, secret)
            }.toByteArray()
            return ByteArrayOutputStream().apply {
                fieldVarint(this, 1, 2)
                fieldVarint(this, 2, STATUS_OK)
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
