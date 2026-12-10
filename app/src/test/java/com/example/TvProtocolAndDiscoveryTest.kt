package com.example

import com.example.data.discovery.TvDiscoveryManager
import com.example.data.ir.IrController
import com.example.data.protocol.AndroidTvRemoteV2Adapter
import com.example.data.protocol.LgWebOsAdapter
import com.example.data.protocol.PhilipsJointSpaceAdapter
import com.example.data.protocol.RokuEcpAdapter
import com.example.data.protocol.SamsungTvAdapter
import com.example.data.protocol.SonyBraviaAdapter
import com.example.model.RemoteCommand
import com.example.model.TvBrand
import com.example.model.TvProtocolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TvProtocolAndDiscoveryTest {

    @Test
    fun `ssdp response parser extracts location server and st`() {
        val raw = """
            HTTP/1.1 200 OK
            CACHE-CONTROL: max-age=1800
            LOCATION: http://192.168.1.44:8060/
            SERVER: Roku/12.5.0 UPnP/1.0 Roku/12.5.0
            ST: roku:ecp
        """.trimIndent()

        val parsed = TvDiscoveryManager.parseSsdpResponse(raw, "192.168.1.44")
        assertEquals("http://192.168.1.44:8060/", parsed.location)
        assertEquals("roku:ecp", parsed.st)
        assertTrue(parsed.server.contains("Roku"))
    }

    @Test
    fun `upnp xml parser extracts friendlyName manufacturer and model`() {
        val xml = """
            <?xml version="1.0"?>
            <root>
              <device>
                <friendlyName>Living Room LG OLED</friendlyName>
                <manufacturer>LG Electronics</manufacturer>
                <modelName>OLED55C3PSA</modelName>
              </device>
            </root>
        """.trimIndent()

        val info = TvDiscoveryManager.parseUpnpDeviceXml(xml)
        assertEquals("Living Room LG OLED", info.friendlyName)
        assertEquals("LG Electronics", info.manufacturer)
        assertEquals("OLED55C3PSA", info.modelName)
    }

    @Test
    fun `brand and protocol inference routes TCL Roku and LG webOS accurately`() {
        val (tclBrand, tclProto, tclPort) = TvDiscoveryManager.inferBrandAndProtocol("TCL Roku TV 55S435", "192.168.1.20")
        assertEquals(TvBrand.TCL, tclBrand)
        assertEquals(TvProtocolType.ROKU_ECP, tclProto)
        assertEquals(8060, tclPort)

        val (lgBrand, lgProto, lgPort) = TvDiscoveryManager.inferBrandAndProtocol("LG Electronics webOS TV", "192.168.1.21")
        assertEquals(TvBrand.LG, lgBrand)
        assertEquals(TvProtocolType.LG_WEBOS, lgProto)
        assertEquals(3000, lgPort)

        val (samBrand, samProto, samPort) = TvDiscoveryManager.inferBrandAndProtocol("Samsung QLED 65", "192.168.1.22")
        assertEquals(TvBrand.SAMSUNG, samBrand)
        assertEquals(TvProtocolType.SAMSUNG_WS, samProto)
        assertEquals(8001, samPort)
    }

    @Test
    fun `roku apps xml parser parses installed apps`() {
        val xml = """
            <apps>
              <app id="12" type="appl" version="5.1">Netflix</app>
              <app id="837" type="appl" version="2.2">YouTube</app>
            </apps>
        """.trimIndent()
        val apps = RokuEcpAdapter.parseRokuAppsXml(xml)
        assertEquals(2, apps.size)
        assertEquals("Netflix", apps[0].name)
        assertEquals("12", apps[0].packageOrAppId)
        assertEquals("YouTube", apps[1].name)
    }

    @Test
    fun `protocol command mappings cover core buttons for all brands`() {
        val core = listOf(
            RemoteCommand.POWER,
            RemoteCommand.VOLUME_UP,
            RemoteCommand.VOLUME_DOWN,
            RemoteCommand.MUTE,
            RemoteCommand.HOME,
            RemoteCommand.BACK,
            RemoteCommand.OK,
            RemoteCommand.UP,
            RemoteCommand.DOWN,
            RemoteCommand.LEFT,
            RemoteCommand.RIGHT,
        )
        core.forEach { cmd ->
            assertNotNull(SamsungTvAdapter.mapKey(cmd))
            assertNotNull(RokuEcpAdapter.mapKey(cmd))
            assertNotNull(SonyBraviaAdapter.mapIrccCode(cmd))
            assertNotNull(PhilipsJointSpaceAdapter.mapKey(cmd))
            assertNotNull(AndroidTvRemoteV2Adapter.mapAndroidKeyCode(cmd))
        }
    }

    @Test
    fun `lg register payload embeds client key when present`() {
        val payload = LgWebOsAdapter.buildRegisterPayload("abc-123-key")
        assertTrue(payload.contains("\"client-key\":\"abc-123-key\""))
        assertTrue(payload.contains("\"pairingType\":\"PROMPT\""))
    }

    @Test
    fun `android tv protobuf encoders produce non empty framed bytes`() {
        val req = AndroidTvRemoteV2Adapter.encodePairingRequest("androidtvremote2", "Universal Remote")
        val key = AndroidTvRemoteV2Adapter.encodeRemoteKeyInject(24, 3)
        assertTrue(req.isNotEmpty())
        assertTrue(key.isNotEmpty())
    }

    @Test
    fun `ir waveform generator builds valid 38kHz and 40kHz pulse patterns`() {
        val samsung = IrController.buildIrWaveform(TvBrand.SAMSUNG, RemoteCommand.POWER)
        assertNotNull(samsung)
        assertEquals(38000, samsung!!.frequencyHz)
        assertEquals(67, samsung.patternUs.size)

        val sony = IrController.buildIrWaveform(TvBrand.SONY, RemoteCommand.POWER)
        assertNotNull(sony)
        assertEquals(40000, sony!!.frequencyHz)
        assertEquals(26, sony.patternUs.size)
    }

    @Test
    fun `hdmi and live tv inputs map cleanly on supported brand adapters`() {
        val inputs = listOf(
            RemoteCommand.HDMI_1,
            RemoteCommand.HDMI_2,
            RemoteCommand.HDMI_3,
            RemoteCommand.HDMI_4,
            RemoteCommand.INPUT_TV,
        )
        inputs.forEach { cmd ->
            assertNotNull(SamsungTvAdapter.mapKey(cmd))
            assertNotNull(RokuEcpAdapter.mapKey(cmd))
            assertNotNull(SonyBraviaAdapter.mapIrccCode(cmd))
            assertNotNull(AndroidTvRemoteV2Adapter.mapAndroidKeyCode(cmd))
        }
        assertEquals("WatchTV", PhilipsJointSpaceAdapter.mapKey(RemoteCommand.INPUT_TV))
    }

    @Test
    fun `android tv v2 builds and persists software PKCS12 X509 client SSLContext cleanly`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val device = com.example.model.TvDevice(
            id = "test_tv",
            name = "Smart TV",
            brand = TvBrand.GOOGLE_TV,
            modelName = "Google TV",
            ipAddress = "192.168.18.98",
            port = 6466,
            protocolType = TvProtocolType.ANDROID_TV_V2,
        )
        val adapter = AndroidTvRemoteV2Adapter(device, context) {}
        val sslContext = adapter.createClientCertSslContext()
        assertNotNull(sslContext)
        val p12File = java.io.File(context.filesDir, "android_tv_v2_client.p12")
        assertTrue(p12File.exists() && p12File.length() > 0L)
    }

    @Test
    fun `android tv v2 pairing status parser reads status varint cleanly`() {
        val okPayload = AndroidTvRemoteV2Adapter.encodePairingSecret(byteArrayOf(1, 2, 3))
        assertEquals(200, AndroidTvRemoteV2Adapter.parsePairingStatus(okPayload))
        assertEquals(null, AndroidTvRemoteV2Adapter.parsePairingStatus(byteArrayOf()))
    }

    @Test
    fun `mdns display info extracts fn and md and strips trailing uuid hash`() {
        val (nameFromFn, modelFromMd) = TvDiscoveryManager.extractMdnsDisplayInfo(
            serviceName = "SMART-TV-eb2125e45c6a259440c935e36c29dff9",
            attributes = mapOf(
                "fn" to "TV da Sala".toByteArray(Charsets.UTF_8),
                "md" to "OLED 4K".toByteArray(Charsets.UTF_8),
            )
        )
        assertEquals("TV da Sala", nameFromFn)
        assertEquals("OLED 4K", modelFromMd)

        val (cleanedFallback, _) = TvDiscoveryManager.extractMdnsDisplayInfo(
            serviceName = "Smart-TV-Pro-7a392cfb27bf8b5f2ab137fa4346ad93",
            attributes = emptyMap()
        )
        assertEquals("Smart TV Pro", cleanedFallback)
    }

    @Test
    fun `selectBestIpAddress prioritizes IPv4 over IPv6`() {
        val ipv6 = java.net.InetAddress.getByName("2804:248:fc8a:4600:10ee:e163:c36f:3496")
        val ipv4 = java.net.InetAddress.getByName("192.168.18.98")
        assertEquals("192.168.18.98", TvDiscoveryManager.selectBestIpAddress(listOf(ipv6, ipv4)))
    }
}
