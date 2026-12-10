package com.example.data.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.data.protocol.LanNetworkClients
import com.example.model.DiscoveredTv
import com.example.model.TvBrand
import com.example.model.TvProtocolType
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlin.coroutines.resume

/**
 * Real LAN Smart TV discovery combining:
 * 1) UDP SSDP M-SEARCH multicast (239.255.255.250:1900) + UPnP XML device descriptor inspection
 * 2) Serialized Android NsdManager (mDNS) for _androidtvremote2._tcp and _googlecast._tcp with TXT fn/md parsing,
 *    IPv4 preference, and real TCP port probing
 * 3) Direct IP protocol probing for routers with multicast/AP isolation
 */
class TvDiscoveryManager(private val context: Context) {

    fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun discoverTvs(onLog: (String) -> Unit): Flow<DiscoveredTv> = channelFlow {
        val seenKeys = ConcurrentHashMap.newKeySet<String>()
        val seenIpv4Names = ConcurrentHashMap.newKeySet<String>()
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = try {
            wifiManager?.createMulticastLock("universal_remote_ssdp")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (_: Throwable) {
            null
        }

        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val nsdListeners = mutableListOf<NsdManager.DiscoveryListener>()
        val resolveQueue = Channel<NsdServiceInfo>(Channel.UNLIMITED)

        fun emitUnique(tv: DiscoveredTv) {
            val isIpv4 = !tv.ipAddress.contains(':')
            val normalizedName = tv.name.trim().lowercase()
            if (isIpv4) {
                seenIpv4Names.add(normalizedName)
            } else if (seenIpv4Names.contains(normalizedName)) {
                // Skip duplicate IPv6 card when IPv4 for the same TV was already discovered
                return
            }
            val key = "${tv.ipAddress}:${tv.protocolType.name}"
            if (seenKeys.add(key)) {
                trySend(tv)
            }
        }

        // Serialized mDNS resolve worker so Android NsdManager never drops concurrent resolves with FAILURE_ALREADY_ACTIVE
        val nsdWorkerJob = launch(Dispatchers.IO) {
            if (nsdManager == null) return@launch
            for (pending in resolveQueue) {
                val resolved = resolveServiceBlocking(nsdManager, pending) ?: continue
                launch(Dispatchers.IO) {
                    val host = extractPreferredIp(resolved) ?: return@launch
                    val (displayName, txtModel) = extractMdnsDisplayInfo(
                        resolved.serviceName.orEmpty(),
                        resolved.attributes.orEmpty(),
                    )
                    val isAndroidRemote = resolved.serviceType.orEmpty().contains("androidtvremote2")
                    val hint = "$displayName $txtModel ${resolved.serviceName.orEmpty()}"
                    val fallbackBrand = if (isAndroidRemote) TvBrand.ANDROID_TV else TvBrand.GOOGLE_TV
                    val inferredBrand = inferBrandFromName(hint, fallback = fallbackBrand)

                    if (isAndroidRemote) {
                        val portReachable = isTcpPortOpen(host, 6467, 1100) || isTcpPortOpen(host, 6466, 1100)
                        if (!portReachable) {
                            onLog("mDNS _androidtvremote2 ignorado em $host (portas 6466/6467 inacessíveis)")
                            return@launch
                        }
                        emitUnique(
                            DiscoveredTv(
                                uniqueKey = "$host:${TvProtocolType.ANDROID_TV_V2.name}",
                                name = displayName,
                                brand = inferredBrand,
                                modelName = txtModel.ifBlank { "Android TV Remote v2" },
                                ipAddress = host,
                                port = 6466,
                                protocolType = TvProtocolType.ANDROID_TV_V2,
                                isCompatible = true,
                                discoverySource = "mDNS (Android TV)",
                            )
                        )
                    } else {
                        // _googlecast._tcp can be advertised by Android TVs, Chromecast audio speakers, or non-Android TVs.
                        // Verify whether Android TV Remote v2 (6467/6466) or another brand remote port is actually open.
                        val hasRemoteV2 = isTcpPortOpen(host, 6467, 1100) || isTcpPortOpen(host, 6466, 1100)
                        if (hasRemoteV2) {
                            emitUnique(
                                DiscoveredTv(
                                    uniqueKey = "$host:${TvProtocolType.ANDROID_TV_V2.name}",
                                    name = displayName,
                                    brand = inferredBrand,
                                    modelName = txtModel.ifBlank { "Google TV / Android TV" },
                                    ipAddress = host,
                                    port = 6466,
                                    protocolType = TvProtocolType.ANDROID_TV_V2,
                                    isCompatible = true,
                                    discoverySource = "mDNS (Google Cast / TV)",
                                )
                            )
                        } else {
                            val altPort = probeAlternateTvPort(host)
                            if (altPort != null) {
                                val altBrand = inferredBrand.takeIf { it != TvBrand.GOOGLE_TV }
                                    ?: brandForProtocol(altPort.second, fallbackBrand)
                                emitUnique(
                                    DiscoveredTv(
                                        uniqueKey = "$host:${altPort.second.name}",
                                        name = displayName,
                                        brand = altBrand,
                                        modelName = txtModel.ifBlank { altPort.second.label },
                                        ipAddress = host,
                                        port = altPort.first,
                                        protocolType = altPort.second,
                                        isCompatible = true,
                                        discoverySource = "mDNS + TCP :${altPort.first}",
                                    )
                                )
                            } else if (hint.contains("tv", ignoreCase = true) || hint.contains("chromecast", ignoreCase = true)) {
                                emitUnique(
                                    DiscoveredTv(
                                        uniqueKey = "$host:${TvProtocolType.UNSUPPORTED.name}",
                                        name = displayName,
                                        brand = inferredBrand,
                                        modelName = txtModel.ifBlank { "Somente Google Cast" },
                                        ipAddress = host,
                                        port = resolved.port.takeIf { it > 0 } ?: 8009,
                                        protocolType = TvProtocolType.UNSUPPORTED,
                                        isCompatible = false,
                                        compatibilityReason = "Dispositivo possui Google Cast, mas sem porta Android TV Remote (6466/6467) ativa.",
                                        discoverySource = "mDNS (Google Cast)",
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // 1) Start mDNS NSD discovery for Android TV / Google TV
        if (nsdManager != null) {
            val serviceTypes = listOf("_androidtvremote2._tcp.", "_googlecast._tcp.")
            for (serviceType in serviceTypes) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String) {
                        onLog("mDNS iniciado: $regType")
                    }

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        resolveQueue.trySend(serviceInfo)
                    }

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                        onLog("mDNS falhou ao iniciar ($serviceType): erro $errorCode")
                    }
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                }
                try {
                    nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                    nsdListeners.add(listener)
                } catch (t: Throwable) {
                    onLog("mDNS erro ($serviceType): ${t.message}")
                }
            }
        }

        // 2) Run UDP SSDP multicast search on IO
        val ssdpJob = launch(Dispatchers.IO) {
            try {
                runSsdpSearch(onLog) { found -> emitUnique(found) }
            } catch (t: Throwable) {
                onLog("SSDP erro: ${t.message}")
            }
        }

        // Auto-stop discovery after 7 seconds
        launch {
            delay(7000L)
            ssdpJob.cancel()
            resolveQueue.close()
            nsdWorkerJob.cancel()
            close()
        }

        awaitClose {
            ssdpJob.cancel()
            resolveQueue.close()
            nsdWorkerJob.cancel()
            for (listener in nsdListeners) {
                try {
                    nsdManager?.stopServiceDiscovery(listener)
                } catch (_: Throwable) {
                }
            }
            try {
                if (multicastLock?.isHeld == true) multicastLock.release()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun resolveServiceBlocking(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
    ): NsdServiceInfo? = withTimeoutOrNull(2500L) {
        suspendCancellableCoroutine { cont ->
            val resumed = AtomicBoolean(false)
            @Suppress("DEPRECATION")
            nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (resumed.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(null)
                    }
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    if (resumed.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(resolved)
                    }
                }
            })
        }
    }

    @Suppress("DEPRECATION")
    private fun extractPreferredIp(resolved: NsdServiceInfo): String? {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                addAll(resolved.hostAddresses)
            }
            resolved.host?.let { add(it) }
        }
        return selectBestIpAddress(candidates)
    }

    private fun isTcpPortOpen(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private suspend fun probeAlternateTvPort(host: String): Pair<Int, TvProtocolType>? = coroutineScope {
        val ports = listOf(
            8060 to TvProtocolType.ROKU_ECP,
            8001 to TvProtocolType.SAMSUNG_WS,
            8002 to TvProtocolType.SAMSUNG_WS,
            3000 to TvProtocolType.LG_WEBOS,
            3001 to TvProtocolType.LG_WEBOS,
            1925 to TvProtocolType.PHILIPS_JOINTSPACE,
            80 to TvProtocolType.SONY_BRAVIA,
            36669 to TvProtocolType.HISENSE_VIDAA,
        )
        ports.map { (port, proto) ->
            async {
                if (isTcpPortOpen(host, port, 1000)) port to proto else null
            }
        }.awaitAll().filterNotNull().firstOrNull()
    }

    private fun brandForProtocol(proto: TvProtocolType, fallback: TvBrand): TvBrand = when (proto) {
        TvProtocolType.SAMSUNG_WS -> TvBrand.SAMSUNG
        TvProtocolType.LG_WEBOS -> TvBrand.LG
        TvProtocolType.ROKU_ECP -> TvBrand.ROKU
        TvProtocolType.SONY_BRAVIA -> TvBrand.SONY
        TvProtocolType.PHILIPS_JOINTSPACE -> TvBrand.PHILIPS
        TvProtocolType.HISENSE_VIDAA -> TvBrand.HISENSE
        TvProtocolType.ANDROID_TV_V2 -> fallback
        else -> fallback
    }

    private suspend fun runSsdpSearch(
        onLog: (String) -> Unit,
        onFound: (DiscoveredTv) -> Unit,
    ) = coroutineScope {
        val searchTargets = listOf(
            "roku:ecp",
            "urn:lge-com:service:webos-second-screen:1",
            "urn:samsung.com:device:RemoteControlReceiver:1",
            "urn:dial-multiscreen-org:service:dial:1",
            "urn:schemas-upnp-org:device:MediaRenderer:1",
            "ssdp:all",
        )
        val socket = DatagramSocket().apply {
            soTimeout = 1500
            broadcast = true
        }
        val group = InetAddress.getByName("239.255.255.250")
        val seenLocations = ConcurrentHashMap.newKeySet<String>()

        socket.use { sock ->
            for (st in searchTargets) {
                val msg = buildSsdpSearchPacket(st).toByteArray(Charsets.UTF_8)
                val packet = DatagramPacket(msg, msg.size, group, 1900)
                try {
                    sock.send(packet)
                } catch (_: Throwable) {
                }
            }

            val buf = ByteArray(4096)
            val deadline = System.currentTimeMillis() + 5500L
            while (System.currentTimeMillis() < deadline) {
                val recv = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(recv)
                    val raw = String(recv.data, 0, recv.length, Charsets.UTF_8)
                    val senderIp = recv.address.hostAddress ?: continue
                    val parsed = parseSsdpResponse(raw, senderIp)
                    val dedupKey = parsed.location.ifBlank { "${parsed.ip}:${parsed.st}" }
                    if (seenLocations.add(dedupKey)) {
                        launch {
                            val resolved = enrichFromLocation(parsed, onLog)
                            if (resolved != null) onFound(resolved)
                        }
                    }
                } catch (_: Throwable) {
                    // SO_TIMEOUT elapsed; loop until deadline
                }
            }
        }
    }

    private fun enrichFromLocation(ssdp: SsdpPacket, onLog: (String) -> Unit): DiscoveredTv? {
        var friendlyName = ""
        var manufacturer = ""
        var modelName = ""

        if (ssdp.location.startsWith("http://") || ssdp.location.startsWith("https://")) {
            try {
                val req = Request.Builder().url(ssdp.location).get().build()
                LanNetworkClients.httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val xml = resp.body?.string().orEmpty()
                        val info = parseUpnpDeviceXml(xml)
                        friendlyName = info.friendlyName
                        manufacturer = info.manufacturer
                        modelName = info.modelName
                    }
                }
            } catch (t: Throwable) {
                onLog("Falha ao ler XML UPnP (${ssdp.location}): ${t.message}")
            }
        }

        if (friendlyName.isBlank() && ssdp.st.contains("roku", ignoreCase = true)) {
            friendlyName = "Roku TV (${ssdp.ip})"
            manufacturer = "Roku"
        }

        val combinedHint = "$manufacturer $modelName $friendlyName ${ssdp.server} ${ssdp.st}"
        val (brand, protocol, port) = inferBrandAndProtocol(combinedHint, ssdp.ip)

        val looksLikeTvOrMedia = combinedHint.contains("tv", ignoreCase = true) ||
            combinedHint.contains("samsung", ignoreCase = true) ||
            combinedHint.contains("lg", ignoreCase = true) ||
            combinedHint.contains("webos", ignoreCase = true) ||
            combinedHint.contains("roku", ignoreCase = true) ||
            combinedHint.contains("bravia", ignoreCase = true) ||
            combinedHint.contains("sony", ignoreCase = true) ||
            combinedHint.contains("philips", ignoreCase = true) ||
            combinedHint.contains("hisense", ignoreCase = true) ||
            combinedHint.contains("tcl", ignoreCase = true) ||
            combinedHint.contains("android", ignoreCase = true) ||
            combinedHint.contains("google", ignoreCase = true) ||
            ssdp.st.contains("dial", ignoreCase = true) ||
            ssdp.st.contains("MediaRenderer", ignoreCase = true)

        if (!looksLikeTvOrMedia) return null

        val isCompat = protocol != TvProtocolType.UNSUPPORTED
        return DiscoveredTv(
            uniqueKey = "${ssdp.ip}:${protocol.name}",
            name = friendlyName.ifBlank { "${brand.displayName} (${ssdp.ip})" },
            brand = brand,
            modelName = modelName.ifBlank { manufacturer },
            ipAddress = ssdp.ip,
            port = port,
            protocolType = protocol,
            isCompatible = isCompat,
            compatibilityReason = if (isCompat) "" else "Dispositivo usa apenas UPnP/DLNA sem API de controle suportada",
            discoverySource = "SSDP (${ssdp.st.take(36)})",
        )
    }

    /**
     * Probes an IP address entered manually by the user across known TV protocol ports.
     * Verifies real TCP connectivity so unreachable IPs are never marked connected.
     */
    suspend fun probeManualIp(ip: String, selectedBrand: TvBrand): DiscoveredTv? = withContext(Dispatchers.IO) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return@withContext null

        val candidatePorts = listOf(
            8060 to TvProtocolType.ROKU_ECP,
            8001 to TvProtocolType.SAMSUNG_WS,
            8002 to TvProtocolType.SAMSUNG_WS,
            3000 to TvProtocolType.LG_WEBOS,
            3001 to TvProtocolType.LG_WEBOS,
            6466 to TvProtocolType.ANDROID_TV_V2,
            6467 to TvProtocolType.ANDROID_TV_V2,
            1925 to TvProtocolType.PHILIPS_JOINTSPACE,
            80 to TvProtocolType.SONY_BRAVIA,
            36669 to TvProtocolType.HISENSE_VIDAA,
        )

        val openPorts = coroutineScope {
            candidatePorts.map { (port, proto) ->
                async {
                    if (isTcpPortOpen(cleanIp, port, 1200)) port to proto else null
                }
            }.awaitAll().filterNotNull()
        }

        if (openPorts.isEmpty()) return@withContext null

        val matched = openPorts.firstOrNull { it.second == selectedBrand.defaultProtocol }
            ?: openPorts.first()
        val effectivePort = if (matched.second == TvProtocolType.ANDROID_TV_V2) 6466 else matched.first

        DiscoveredTv(
            uniqueKey = "$cleanIp:${matched.second.name}",
            name = "${selectedBrand.displayName} ($cleanIp)",
            brand = selectedBrand,
            modelName = "IP Manual ($effectivePort)",
            ipAddress = cleanIp,
            port = effectivePort,
            protocolType = matched.second,
            isCompatible = true,
            discoverySource = "Probe TCP :$effectivePort",
        )
    }

    data class SsdpPacket(
        val ip: String,
        val location: String,
        val server: String,
        val st: String,
    )

    data class UpnpDeviceInfo(
        val friendlyName: String,
        val manufacturer: String,
        val modelName: String,
    )

    companion object {
        private val TRAILING_HEX_UUID_REGEX = Regex("[-_][0-9a-fA-F]{16,}$")

        /**
         * Extracts clean user-facing TV name (`fn`) and model (`md`) from mDNS TXT attributes,
         * stripping ugly trailing UUID hashes when `fn` is absent.
         */
        fun extractMdnsDisplayInfo(
            serviceName: String,
            attributes: Map<String, ByteArray?>,
        ): Pair<String, String> {
            val friendly = attributes["fn"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
            val model = attributes["md"]?.toString(Charsets.UTF_8)?.trim().orEmpty()
            val cleanedService = serviceName.trim()
                .replace(TRAILING_HEX_UUID_REGEX, "")
                .replace('-', ' ')
                .trim()
            val displayName = friendly.ifBlank {
                cleanedService.ifBlank { serviceName.ifBlank { "Smart TV" } }
            }
            return displayName to model
        }

        /**
         * Selects the best IP address from resolved mDNS addresses, strongly preferring IPv4.
         */
        fun selectBestIpAddress(addresses: List<InetAddress>): String? {
            val ipv4 = addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            val chosen = ipv4 ?: addresses.firstOrNull { !it.isLoopbackAddress } ?: return null
            val raw = chosen.hostAddress ?: return null
            val scopeIdx = raw.indexOf('%')
            return if (scopeIdx > 0) raw.substring(0, scopeIdx) else raw
        }

        fun buildSsdpSearchPacket(st: String): String =
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 3\r\n" +
                "ST: $st\r\n\r\n"

        fun parseSsdpResponse(raw: String, senderIp: String): SsdpPacket {
            var location = ""
            var server = ""
            var st = ""
            for (line in raw.lines()) {
                val idx = line.indexOf(':')
                if (idx <= 0) continue
                val key = line.substring(0, idx).trim().lowercase()
                val value = line.substring(idx + 1).trim()
                when (key) {
                    "location" -> location = value
                    "server" -> server = value
                    "st" -> st = value
                }
            }
            return SsdpPacket(ip = senderIp, location = location, server = server, st = st)
        }

        fun parseUpnpDeviceXml(xml: String): UpnpDeviceInfo {
            var friendlyName = ""
            var manufacturer = ""
            var modelName = ""
            try {
                val factory = XmlPullParserFactory.newInstance()
                val parser = factory.newPullParser()
                parser.setInput(StringReader(xml))
                var event = parser.eventType
                var currentTag = ""
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> currentTag = parser.name.orEmpty()
                        XmlPullParser.TEXT -> {
                            val txt = parser.text?.trim().orEmpty()
                            if (txt.isNotEmpty()) {
                                when (currentTag) {
                                    "friendlyName" -> if (friendlyName.isEmpty()) friendlyName = txt
                                    "manufacturer" -> if (manufacturer.isEmpty()) manufacturer = txt
                                    "modelName" -> if (modelName.isEmpty()) modelName = txt
                                }
                            }
                        }
                        XmlPullParser.END_TAG -> currentTag = ""
                    }
                    event = parser.next()
                }
            } catch (_: Throwable) {
            }
            return UpnpDeviceInfo(friendlyName, manufacturer, modelName)
        }

        fun inferBrandFromName(name: String, fallback: TvBrand): TvBrand {
            val lower = name.lowercase()
            return when {
                "samsung" in lower -> TvBrand.SAMSUNG
                "lg" in lower || "webos" in lower -> TvBrand.LG
                "bravia" in lower || "sony" in lower -> TvBrand.SONY
                "tcl" in lower -> TvBrand.TCL
                "philips" in lower -> TvBrand.PHILIPS
                "roku" in lower -> TvBrand.ROKU
                "hisense" in lower || "vidaa" in lower -> TvBrand.HISENSE
                "google" in lower -> TvBrand.GOOGLE_TV
                else -> fallback
            }
        }

        fun inferBrandAndProtocol(hint: String, ip: String): Triple<TvBrand, TvProtocolType, Int> {
            val lower = hint.lowercase()
            return when {
                "roku" in lower -> {
                    val brand = when {
                        "tcl" in lower -> TvBrand.TCL
                        "hisense" in lower -> TvBrand.HISENSE
                        else -> TvBrand.ROKU
                    }
                    Triple(brand, TvProtocolType.ROKU_ECP, 8060)
                }
                "samsung" in lower -> Triple(TvBrand.SAMSUNG, TvProtocolType.SAMSUNG_WS, 8001)
                "lg" in lower || "webos" in lower -> Triple(TvBrand.LG, TvProtocolType.LG_WEBOS, 3000)
                "bravia" in lower || "sony" in lower -> Triple(TvBrand.SONY, TvProtocolType.SONY_BRAVIA, 80)
                "philips" in lower -> Triple(TvBrand.PHILIPS, TvProtocolType.PHILIPS_JOINTSPACE, 1925)
                "vidaa" in lower || "hisense" in lower -> Triple(TvBrand.HISENSE, TvProtocolType.HISENSE_VIDAA, 36669)
                "android" in lower || "tcl" in lower -> Triple(TvBrand.ANDROID_TV, TvProtocolType.ANDROID_TV_V2, 6466)
                "google" in lower || "chromecast" in lower -> Triple(TvBrand.GOOGLE_TV, TvProtocolType.ANDROID_TV_V2, 6466)
                else -> Triple(TvBrand.ANDROID_TV, TvProtocolType.UNSUPPORTED, 0)
            }
        }
    }
}
