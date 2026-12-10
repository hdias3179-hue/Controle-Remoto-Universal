package com.example.data.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.example.data.protocol.LanNetworkClients
import com.example.model.DiscoveredTv
import com.example.model.TvBrand
import com.example.model.TvProtocolType
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * Real LAN Smart TV discovery combining:
 * 1) UDP SSDP M-SEARCH multicast (239.255.255.250:1900) + UPnP XML device descriptor inspection
 * 2) Android NsdManager (mDNS) for _androidtvremote2._tcp and _googlecast._tcp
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
        val seenKeys = mutableSetOf<String>()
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

        fun emitUnique(tv: DiscoveredTv) {
            val key = "${tv.ipAddress}:${tv.protocolType.name}"
            if (seenKeys.add(key)) {
                trySend(tv)
            }
        }

        // 1) Start mDNS NSD discovery for Android TV / Google TV
        if (nsdManager != null) {
            val serviceTypes = listOf("_androidtvremote2._tcp.", "_googlecast._tcp.")
            for (serviceType in serviceTypes) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String) {
                        onLog("mDNS started: $regType")
                    }

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        @Suppress("DEPRECATION")
                        nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val host = resolved.host?.hostAddress ?: return
                                val serviceName = resolved.serviceName ?: "Smart TV"
                                val isAndroidRemote = resolved.serviceType.contains("androidtvremote2")
                                val inferredBrand = inferBrandFromName(serviceName, fallback = if (isAndroidRemote) TvBrand.ANDROID_TV else TvBrand.GOOGLE_TV)
                                emitUnique(
                                    DiscoveredTv(
                                        uniqueKey = "$host:${TvProtocolType.ANDROID_TV_V2.name}",
                                        name = serviceName,
                                        brand = inferredBrand,
                                        modelName = if (isAndroidRemote) "Android TV Remote v2" else "Google Cast / TV",
                                        ipAddress = host,
                                        port = 6466,
                                        protocolType = TvProtocolType.ANDROID_TV_V2,
                                        isCompatible = true,
                                        discoverySource = "mDNS (${resolved.serviceType})"
                                    )
                                )
                            }
                        })
                    }

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                    override fun onDiscoveryStopped(serviceType: String) = Unit
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                }
                try {
                    nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                    nsdListeners.add(listener)
                } catch (t: Throwable) {
                    onLog("mDNS error ($serviceType): ${t.message}")
                }
            }
        }

        // 2) Run UDP SSDP multicast search on IO
        val ssdpJob = launch(Dispatchers.IO) {
            try {
                runSsdpSearch(onLog) { found -> emitUnique(found) }
            } catch (t: Throwable) {
                onLog("SSDP error: ${t.message}")
            }
        }

        // Auto-stop discovery after 7 seconds
        launch {
            delay(7000L)
            ssdpJob.cancel()
            close()
        }

        awaitClose {
            ssdpJob.cancel()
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
        val seenLocations = mutableSetOf<String>()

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
                onLog("UPnP descriptor fetch failed (${ssdp.location}): ${t.message}")
            }
        }

        // Probe Roku ECP if header or descriptor hints Roku
        if (friendlyName.isBlank() && ssdp.st.contains("roku", ignoreCase = true)) {
            friendlyName = "Roku TV (${ssdp.ip})"
            manufacturer = "Roku"
        }

        val combinedHint = "$manufacturer $modelName $friendlyName ${ssdp.server} ${ssdp.st}"
        val (brand, protocol, port) = inferBrandAndProtocol(combinedHint, ssdp.ip)

        // Filter out non-TV UPnP routers/printers/NAS unless clearly a TV/media receiver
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
            compatibilityReason = if (isCompat) "" else "Device uses UPnP/DLNA only without supported remote API",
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
            1925 to TvProtocolType.PHILIPS_JOINTSPACE,
            80 to TvProtocolType.SONY_BRAVIA,
            36669 to TvProtocolType.HISENSE_VIDAA,
        )

        val openPorts = coroutineScope {
            candidatePorts.map { (port, proto) ->
                async {
                    val reachable = try {
                        Socket().use { s ->
                            s.connect(InetSocketAddress(cleanIp, port), 1200)
                            true
                        }
                    } catch (_: Throwable) {
                        false
                    }
                    if (reachable) port to proto else null
                }
            }.awaitAll().filterNotNull()
        }

        if (openPorts.isEmpty()) return@withContext null

        val matched = openPorts.firstOrNull { it.second == selectedBrand.defaultProtocol }
            ?: openPorts.first()

        DiscoveredTv(
            uniqueKey = "$cleanIp:${matched.second.name}",
            name = "${selectedBrand.displayName} ($cleanIp)",
            brand = selectedBrand,
            modelName = "Manual IP (${matched.first})",
            ipAddress = cleanIp,
            port = matched.first,
            protocolType = matched.second,
            isCompatible = true,
            discoverySource = "TCP Probe :${matched.first}",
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
