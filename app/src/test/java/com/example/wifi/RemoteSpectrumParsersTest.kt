package com.example.wifi

import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.OuiVendorLookup
import com.example.data.wifi.ChannelRecommendationEngine
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.LanHttpRequest
import com.example.data.wifi.remote.LanHttpResponse
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.MikrotikSpectrumParser
import com.example.data.wifi.remote.NoiseFloorQuality
import com.example.data.wifi.remote.OpenWrtUbusParser
import com.example.data.wifi.remote.OpenWrtUbusSpectrumAdapter
import com.example.data.wifi.remote.RawMikrotikSpectrumPayload
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteScanTransportPath
import com.example.data.wifi.remote.UbiquitiAirOsParser
import com.example.data.wifi.remote.UbiquitiAirOsSpectrumAdapter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteSpectrumParsersTest {

    @Test
    fun `MikroTik parser merges frequency-usage and Noise Floor into ChannelRecommendationEngine`() {
        val payload = RawMikrotikSpectrumPayload(
            interfaceName = "wlan1",
            isWifiWave2 = false,
            allInterfaceNames = listOf("wlan1", "wlan2"),
            interfaceConfigRow = mapOf(
                "name" to "wlan1",
                "band" to "2ghz-b/g/n",
                "frequency" to "2412",
                "channel-width" to "20/40mhz-Ce"
            ),
            monitorRow = mapOf(
                "channel" to "2412/20-Ce/gn",
                "noise-floor" to "-95",
                "overall-tx-ccq" to "94%"
            ),
            frequencyUsageRows = listOf(
                mapOf("freq" to "2412", "usage" to "82.5", "noise-floor" to "-78"),
                mapOf("freq" to "2437", "usage" to "45.0", "noise-floor" to "-85"),
                mapOf("freq" to "2462", "usage" to "0.5", "noise-floor" to "-98")
            )
        )

        val result = MikrotikSpectrumParser.parsePayload(
            targetId = "dev_mt1",
            deviceName = "Sector North",
            requestedBand = WifiBand.BAND_2_4_GHZ,
            payload = payload
        )

        assertEquals(-95, result.noiseFloor.noiseFloorDbm)
        assertEquals(NoiseFloorQuality.EXCELLENT, result.noiseFloor.quality)
        assertEquals(94, result.noiseFloor.txCcqPercent)
        assertEquals(83, result.noiseFloor.channelUtilizationPercent)
        assertEquals(1, result.noiseFloor.currentChannel)
        assertEquals(RemoteScanTransportPath.DIRECT_MIKROTIK_API, result.noiseFloor.transportPath)
        // Busy frequencies 2412 (ch1) and 2437 (ch6) emitted; clean 2462 (ch11) remains unpenalized
        assertEquals(2, result.accessPoints.size)
        assertTrue(result.accessPoints.any { it.channel == 1 })
        assertTrue(result.accessPoints.any { it.channel == 6 })

        val evaluation = ChannelRecommendationEngine.evaluateBand(
            accessPoints = result.accessPoints,
            band = WifiBand.BAND_2_4_GHZ
        )
        val best = evaluation.topRecommendedChannels.first()
        assertNotEquals(1, best.channel)
        assertEquals(11, best.channel)
    }

    @Test
    fun `OpenWrt ubus direct adapter parses Kasda 5GHz info and scan and ALWAYS destroys session`() = runTest {
        val calls = mutableListOf<String>()
        val fakeTransport = object : LanHttpTransport {
            override fun execute(request: LanHttpRequest): LanHttpResponse {
                val body = request.body.orEmpty()
                return when {
                    body.contains("\"login\"") -> {
                        calls.add("login")
                        LanHttpResponse(
                            200,
                            emptyMap(),
                            """{"jsonrpc":"2.0","id":1,"result":[0,{"ubus_rpc_session":"sess_abc123456789"}]}"""
                        )
                    }
                    body.contains("\"devices\"") -> {
                        calls.add("devices")
                        LanHttpResponse(
                            200,
                            emptyMap(),
                            """{"jsonrpc":"2.0","id":2,"result":[0,{"devices":["phy0-ap0","phy1-ap0"]}]}"""
                        )
                    }
                    body.contains("\"info\"") && body.contains("phy0-ap0") -> {
                        calls.add("info:phy0-ap0")
                        LanHttpResponse(
                            200,
                            emptyMap(),
                            """{"jsonrpc":"2.0","id":10,"result":[0,{"frequency":2437,"channel":6,"noise":-91,"htmode":"HT20","quality":62,"quality_max":70}]}"""
                        )
                    }
                    body.contains("\"info\"") && body.contains("phy1-ap0") -> {
                        calls.add("info:phy1-ap0")
                        LanHttpResponse(
                            200,
                            emptyMap(),
                            """{"jsonrpc":"2.0","id":11,"result":[0,{"frequency":5180,"channel":36,"noise":-96,"htmode":"VHT80","quality":68,"quality_max":70}]}"""
                        )
                    }
                    body.contains("\"scan\"") -> {
                        calls.add("scan")
                        LanHttpResponse(
                            200,
                            emptyMap(),
                            """{"jsonrpc":"2.0","id":50,"result":[0,{"results":[
                                {"ssid":"TowerA_5G","bssid":"AA:BB:CC:DD:EE:01","channel":36,"signal":-64,"encryption":{"enabled":true,"wpa":[2]}},
                                {"ssid":"TowerB_5G","bssid":"AA:BB:CC:DD:EE:02","channel":44,"signal":-79,"encryption":{"enabled":false}}
                            ]}]}"""
                        )
                    }
                    body.contains("\"destroy\"") -> {
                        calls.add("destroy")
                        LanHttpResponse(200, emptyMap(), """{"jsonrpc":"2.0","id":99,"result":[0]}""")
                    }
                    else -> LanHttpResponse(404, emptyMap(), "")
                }
            }
        }

        val target = RemoteScanTarget(
            id = "dev_kasda",
            displayName = "Kasda KT-360",
            ipAddress = "192.168.10.25",
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            deviceType = DeviceType.ACCESS_POINT,
            managementPort = 22,
            webManagementPort = 80,
            preferredInterface = "",
            username = "root",
            hasStoredPassword = true
        )

        val result = OpenWrtUbusSpectrumAdapter.scan(
            target = target,
            band = WifiBand.BAND_5_GHZ,
            httpTransport = fakeTransport
        )

        assertEquals(WifiBand.BAND_5_GHZ, result.band)
        assertEquals("phy1-ap0", result.noiseFloor.interfaceName)
        assertEquals(-96, result.noiseFloor.noiseFloorDbm)
        assertEquals(80, result.noiseFloor.channelWidthMhz)
        assertEquals(2, result.accessPoints.size)
        assertEquals("TowerA_5G", result.accessPoints[0].ssid)
        assertEquals(RemoteScanTransportPath.DIRECT_LAN_HTTP, result.noiseFloor.transportPath)
        assertTrue("session.destroy must be called in finally", calls.last() == "destroy")
    }

    @Test
    fun `OpenWrt adapter falls back via MikroTik SSH on isolated subnet and blocks unsafe interface names`() = runTest {
        val failingDirect = object : LanHttpTransport {
            override fun execute(request: LanHttpRequest): LanHttpResponse {
                throw java.net.ConnectException("Network unreachable on isolated VLAN")
            }
        }
        val executedCommands = mutableListOf<String>()
        val target = RemoteScanTarget(
            id = "dev_360t7m",
            displayName = "360T7M Tower",
            ipAddress = "10.50.10.30",
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            deviceType = DeviceType.ACCESS_POINT,
            managementPort = 22,
            webManagementPort = 80,
            preferredInterface = "",
            username = "root",
            hasStoredPassword = true
        )

        // Include a malicious injected device name alongside a valid one; parser must ignore the malicious one!
        val result = OpenWrtUbusSpectrumAdapter.scan(
            target = target,
            band = WifiBand.BAND_2_4_GHZ,
            httpTransport = failingDirect,
            sshFallbackExecutor = { cmd ->
                executedCommands.add(cmd)
                when {
                    cmd == "ubus call iwinfo devices" ->
                        Result.success("""{"devices":["wlan0; reboot","wlan0"]}""")
                    cmd.startsWith("ubus call iwinfo info") ->
                        Result.success("""{"frequency":2412,"channel":1,"noise":-90,"htmode":"HT20"}""")
                    cmd.startsWith("ubus call iwinfo scan") ->
                        Result.success("""{"results":[{"ssid":"Nearby24","bssid":"11:22:33:44:55:66","channel":1,"signal":-61}]}""")
                    else -> Result.failure(IllegalArgumentException("Unexpected command: $cmd"))
                }
            }
        )

        assertEquals(RemoteScanTransportPath.ROUTER_SSH_FALLBACK, result.noiseFloor.transportPath)
        assertEquals("wlan0", result.noiseFloor.interfaceName)
        assertEquals(-90, result.noiseFloor.noiseFloorDbm)
        assertEquals(1, result.accessPoints.size)
        assertTrue("Injected device must NEVER appear in SSH commands", executedCommands.none { it.contains("reboot") })
    }

    @Test
    fun `Ubiquiti airOS direct adapter parses status cgi and survey json cgi and ALWAYS logs out`() = runTest {
        val pathsCalled = mutableListOf<String>()
        val fakeTransport = object : LanHttpTransport {
            override fun execute(request: LanHttpRequest): LanHttpResponse {
                pathsCalled.add(request.path)
                return when (request.path) {
                    "/login.cgi" -> LanHttpResponse(
                        200,
                        mapOf("Set-Cookie" to listOf("AIROS_SESSIONID=tok_999; Path=/")),
                        "OK"
                    )
                    "/status.cgi" -> LanHttpResponse(
                        200,
                        emptyMap(),
                        """{"interfaces":[{"ifname":"ath0"}],"wireless":{"frequency":"5500 MHz","noisef":-93,"chanbw":40,"ccq":975}}"""
                    )
                    "/survey.json.cgi" -> LanHttpResponse(
                        200,
                        emptyMap(),
                        """[{"essid":"UBNT_Sector_2","mac":"24:A4:3C:11:22:33","frequency":"5500","channel":100,"signal_level":-67,"encryption":"WPA2"}]"""
                    )
                    "/logout.cgi" -> LanHttpResponse(200, emptyMap(), "bye")
                    else -> LanHttpResponse(404, emptyMap(), "")
                }
            }
        }

        val target = RemoteScanTarget(
            id = "dev_ubnt",
            displayName = "LiteBeam 5AC",
            ipAddress = "10.10.2.15",
            vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
            deviceType = DeviceType.ACCESS_POINT,
            managementPort = 22,
            webManagementPort = 80,
            preferredInterface = "ath0",
            username = "ubnt",
            hasStoredPassword = true
        )

        val result = UbiquitiAirOsSpectrumAdapter.scan(
            target = target,
            band = WifiBand.BAND_5_GHZ,
            httpTransport = fakeTransport
        )

        assertEquals(-93, result.noiseFloor.noiseFloorDbm)
        assertEquals(5500, result.noiseFloor.currentFrequencyMhz)
        assertEquals(40, result.noiseFloor.channelWidthMhz)
        assertEquals(97, result.noiseFloor.txCcqPercent)
        assertEquals(1, result.accessPoints.size)
        assertEquals("UBNT_Sector_2", result.accessPoints[0].ssid)
        assertEquals(RemoteScanTransportPath.DIRECT_LAN_HTTP, result.noiseFloor.transportPath)
        assertTrue("logout.cgi must be called in finally", pathsCalled.last() == "/logout.cgi")
    }

    @Test
    fun `Ubiquiti parser supports mca-status and iwlist fallback cleanly`() {
        val mca = """
            freq=5540
            noise=-91
            chanbw=20
            ccq=980
        """.trimIndent()
        val parsed = UbiquitiAirOsParser.parseMcaStatusOutput(mca)
        assertEquals(-91, parsed.noiseFloorDbm)
        assertEquals(5540, parsed.frequencyMhz)
        assertEquals(108, parsed.channel)
        assertEquals(98, parsed.ccqPercent)

        val iwlist = """
            Cell 01 - Address: DC:9F:DB:01:02:03
                      ESSID:"AirMaxLink"
                      Frequency:5.54 GHz (Channel 108)
                      Signal level=-65 dBm  Noise level=-91 dBm
                      Encryption key:on
                      IE: IEEE 802.11i/WPA2 Version 1
        """.trimIndent()
        val aps = UbiquitiAirOsParser.parseIwlistScanText(iwlist, WifiBand.BAND_5_GHZ)
        assertEquals(1, aps.size)
        assertEquals("AirMaxLink", aps[0].ssid)
        assertEquals(108, aps[0].channel)
        assertEquals(-65, aps[0].rssiDbm)
    }

    @Test
    fun `OuiVendorLookup suggests correct DeviceVendorProtocol for MikroTik Ubiquiti Kasda 360T7M and Xiaomi`() {
        assertEquals(
            DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            OuiVendorLookup.suggestVendorProtocol("CC:2D:E0:11:22:33", null)
        )
        assertEquals(
            DeviceVendorProtocol.UBIQUITI_AIROS,
            OuiVendorLookup.suggestVendorProtocol("24:A4:3C:44:55:66", null)
        )
        assertEquals(
            DeviceVendorProtocol.OPENWRT_KASDA,
            OuiVendorLookup.suggestVendorProtocol("00:25:68:AA:BB:CC", null)
        )
        assertEquals(
            DeviceVendorProtocol.OPENWRT_KASDA,
            OuiVendorLookup.suggestVendorProtocol("50:FA:84:12:34:56", null)
        )
        assertEquals(
            DeviceVendorProtocol.OPENWRT_KASDA,
            OuiVendorLookup.suggestVendorProtocol("34:CE:00:AA:11:22", null)
        )
        assertEquals(
            DeviceVendorProtocol.OPENWRT_KASDA,
            OuiVendorLookup.suggestVendorProtocol("", "Kasda KT-900 OpenWrt")
        )
        assertEquals(
            DeviceVendorProtocol.OPENWRT_KASDA,
            OuiVendorLookup.suggestVendorProtocol("", "360T7M")
        )
        assertEquals(
            DeviceVendorProtocol.UBIQUITI_AIROS,
            OuiVendorLookup.suggestVendorProtocol("", "LiteBeam 5AC Gen2")
        )
    }

    @Test
    fun `OpenWrtUbusParser rejects unsafe interface names in JSON-RPC builders`() {
        try {
            OpenWrtUbusParser.buildScanRequest("sess_123", "wlan0; reboot")
            fail("Expected SecurityException for injected interface name")
        } catch (_: SecurityException) {
            // expected
        }
    }
}
