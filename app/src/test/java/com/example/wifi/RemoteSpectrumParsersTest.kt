package com.example.wifi

import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.OuiVendorLookup
import com.example.data.wifi.ChannelRecommendationEngine
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.LanHttpRequest
import com.example.data.wifi.remote.LanHttpResponse
import com.example.data.wifi.remote.LanHttpTransport
import com.example.data.wifi.remote.MikrotikSpectrumParser
import com.example.data.wifi.remote.NoiseFloorQuality
import com.example.data.wifi.remote.OpenWrtUbusParser
import com.example.data.wifi.remote.OpenWrtUbusSpectrumAdapter
import com.example.data.wifi.remote.RawMikrotikSpectrumPayload
import com.example.data.wifi.remote.RemoteScanIntensity
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteScanTransportPath
import com.example.data.wifi.remote.RouterOsWirelessStack
import com.example.data.wifi.remote.UbiquitiAirOsParser
import com.example.data.wifi.remote.UbiquitiAirOsSpectrumAdapter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            stack = RouterOsWirelessStack.LEGACY_WIRELESS,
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
            ),
            scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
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
        assertEquals(40, result.noiseFloor.channelWidthMhz)
        assertEquals(RemoteScanTransportPath.DIRECT_MIKROTIK_API, result.noiseFloor.transportPath)
        // H7 fix: frequency-usage emits real FrequencyOccupancySample, NEVER synthetic MIKROTIK_FREQ_USAGE AP markers
        assertTrue("No synthetic MIKROTIK_FREQ_USAGE AP markers should be emitted", result.accessPoints.isEmpty())
        assertEquals(3, result.occupancySamples.size)
        assertEquals(EvaluationReadiness.READY_FULL_SCAN, result.readiness)

        val evaluation = ChannelRecommendationEngine.evaluateBand(
            accessPoints = result.accessPoints,
            band = WifiBand.BAND_2_4_GHZ,
            occupancySamples = result.occupancySamples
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
            httpTransport = fakeTransport,
            scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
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
            },
            scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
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
            httpTransport = fakeTransport,
            scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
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

    @Test
    fun `MikroTik parser reads v7 load field, surfaces streamTrapError, and gates passive mode (C1 C3 C4)`() {
        // C3: wifiwave2/wifi uses 'load' field
        val v7Payload = RawMikrotikSpectrumPayload(
            interfaceName = "wifi1",
            isWifiWave2 = true,
            stack = RouterOsWirelessStack.WIFI_V7,
            routerOsVersion = "7.15.3",
            allInterfaceNames = listOf("wifi1"),
            interfaceConfigRow = mapOf(
                "name" to "wifi1",
                "configuration.country" to "etsi"
            ),
            monitorRow = mapOf(
                "channel" to "5180/20-Ceee/ac",
                "noise-floor" to "-94"
            ),
            frequencyUsageRows = listOf(
                mapOf("freq" to "5180", "load" to "61", "noise-floor" to "-92"),
                mapOf("freq" to "5745", "load" to "8", "noise-floor" to "-98")
            ),
            scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
        )
        val v7Result = MikrotikSpectrumParser.parsePayload("dev_v7", "hAP ax3", WifiBand.BAND_5_GHZ, v7Payload)
        assertEquals(80, v7Result.noiseFloor.channelWidthMhz)
        assertEquals(5210, v7Result.noiseFloor.centerFreq0Mhz)
        assertEquals("Ceee", v7Result.noiseFloor.extensionLayout)
        assertEquals("etsi", v7Result.noiseFloor.countryCode)
        assertEquals(61, v7Result.noiseFloor.channelUtilizationPercent)
        assertEquals(EvaluationReadiness.READY_FULL_SCAN, v7Result.readiness)

        // C4: SAFE_PASSIVE returns PASSIVE_SINGLE_CHANNEL_ONLY, never READY_FULL_SCAN
        val passiveResult = MikrotikSpectrumParser.parsePayload(
            "dev_pass", "Sector Passive", WifiBand.BAND_5_GHZ,
            v7Payload.copy(frequencyUsageRows = emptyList(), scanIntensity = RemoteScanIntensity.SAFE_PASSIVE)
        )
        assertEquals(EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY, passiveResult.readiness)

        // C3: !trap message surfaces as ERROR readiness
        val trapResult = MikrotikSpectrumParser.parsePayload(
            "dev_trap", "Sector Trap", WifiBand.BAND_5_GHZ,
            v7Payload.copy(frequencyUsageRows = emptyList(), streamTrapError = "no such command")
        )
        assertEquals(EvaluationReadiness.ERROR, trapResult.readiness)
        assertEquals("no such command", trapResult.streamTrapError)
    }

    @Test
    fun `OpenWrt SAFE_PASSIVE skips disruptive scan on active AP and preserves missing RSSI (M8 M9)`() = runTest {
        val calls = mutableListOf<String>()
        val transport = object : LanHttpTransport {
            override fun execute(request: LanHttpRequest): LanHttpResponse {
                val body = request.body.orEmpty()
                return when {
                    body.contains("\"login\"") -> LanHttpResponse(200, emptyMap(), """{"result":[0,{"ubus_rpc_session":"s1"}]}""")
                    body.contains("\"devices\"") -> LanHttpResponse(200, emptyMap(), """{"result":[0,{"devices":["phy0-ap0"]}]}""")
                    body.contains("\"info\"") -> {
                        calls.add("info")
                        LanHttpResponse(200, emptyMap(), """{"result":[0,{"frequency":2437,"channel":6,"noise":-92,"htmode":"HT20"}]}""")
                    }
                    body.contains("\"scan\"") -> {
                        calls.add("scan")
                        LanHttpResponse(200, emptyMap(), """{"result":[0,{"results":[]}]}""")
                    }
                    body.contains("\"destroy\"") -> LanHttpResponse(200, emptyMap(), """{"result":[0]}""")
                    else -> LanHttpResponse(404, emptyMap(), "")
                }
            }
        }
        val apTarget = RemoteScanTarget(
            id = "dev_ap", displayName = "AP", ipAddress = "192.168.10.20",
            vendor = DeviceVendorProtocol.OPENWRT_KASDA, deviceType = DeviceType.ACCESS_POINT,
            managementPort = 22, webManagementPort = 80, preferredInterface = "", username = "root", hasStoredPassword = true
        )
        val passive = OpenWrtUbusSpectrumAdapter.scan(
            target = apTarget, band = WifiBand.BAND_2_4_GHZ, httpTransport = transport,
            scanIntensity = RemoteScanIntensity.SAFE_PASSIVE
        )
        assertFalse("SAFE_PASSIVE must NEVER call iwinfo.scan on active AP", "scan" in calls)
        assertEquals(EvaluationReadiness.PASSIVE_SINGLE_CHANNEL_ONLY, passive.readiness)

        // M8: missing signal must emit hasMeasuredRssi == false instead of fake -85 dBm
        val parsedNoRssi = OpenWrtUbusParser.parseIwinfoScan(
            org.json.JSONObject("""{"results":[{"ssid":"NoSig","bssid":"AA:BB:CC:DD:EE:99","channel":6}]}"""),
            WifiBand.BAND_2_4_GHZ
        )
        assertEquals(1, parsedNoRssi.size)
        assertFalse(parsedNoRssi.first().hasMeasuredRssi)
    }

    @Test
    fun `Phase 2 MikroTik deep scan merges neighbor APs, excludes own interface MAC, and prevents unsampled channels from winning`() {
        val payload = RawMikrotikSpectrumPayload(
            interfaceName = "wlan1",
            isWifiWave2 = false,
            stack = RouterOsWirelessStack.LEGACY_WIRELESS,
            allInterfaceNames = listOf("wlan1"),
            interfaceConfigRow = mapOf(
                "name" to "wlan1",
                "band" to "2ghz-b/g/n",
                "frequency" to "2412",
                "mac-address" to "CC:2D:E0:11:22:33"
            ),
            monitorRow = mapOf(
                "channel" to "2412/20/gn",
                "noise-floor" to "-94",
                "registered-clients" to "10"
            ),
            frequencyUsageRows = listOf(
                mapOf("freq" to "2412", "usage" to "30.0", "noise-floor" to "-93"),
                mapOf("freq" to "2437", "usage" to "12.0", "noise-floor" to "-95"),
                mapOf("freq" to "2462", "usage" to "58.0", "noise-floor" to "-84")
            ),
            neighborScanRows = listOf(
                // Own AP + own VAP on CH 1 -> must be excluded by CRED-2!
                mapOf("address" to "CC:2D:E0:11:22:33", "ssid" to "MyTower", "channel" to "2412/20/gn", "sig" to "-35"),
                mapOf("address" to "CC:2D:E0:11:22:34", "ssid" to "MyTower_Guest", "channel" to "2412/20/gn", "sig" to "-38"),
                // Real external interference on CH 11
                mapOf("address" to "AA:BB:CC:11:22:01", "ssid" to "Rival1", "channel" to "2462/20/gn", "sig" to "-58"),
                mapOf("address" to "AA:BB:CC:11:22:02", "ssid" to "Rival2", "channel" to "2462/20/gn", "sig" to "-61")
            ),
            ownInterfaceMacs = setOf("CC:2D:E0:11:22:33"),
            scanIntensity = RemoteScanIntensity.DEEP_DISRUPTIVE
        )

        val result = MikrotikSpectrumParser.parsePayload(
            targetId = "dev_mt_p2",
            deviceName = "Sector P2",
            requestedBand = WifiBand.BAND_2_4_GHZ,
            payload = payload
        )
        assertTrue(result.noiseFloor.ownInterfaceMacs.contains("CC:2D:E0:11:22:33"))
        assertEquals(4, result.accessPoints.size)

        val evaluation = ChannelRecommendationEngine.evaluateBand(
            accessPoints = result.accessPoints,
            band = WifiBand.BAND_2_4_GHZ,
            remoteNoiseFloorDbm = result.noiseFloor.noiseFloorDbm,
            remoteChannelUtilizationPercent = result.noiseFloor.channelUtilizationPercent,
            currentChannel = result.noiseFloor.currentChannel,
            occupancySamples = result.occupancySamples,
            excludedBssids = result.noiseFloor.ownInterfaceMacs,
            ownConnectedClientsCount = result.noiseFloor.connectedStationCount ?: 0
        )

        val ch1 = evaluation.allChannelScores.first { it.channel == 1 }
        val ch11 = evaluation.allChannelScores.first { it.channel == 11 }
        val ch3 = evaluation.allChannelScores.first { it.channel == 3 }
        assertEquals("Own AP & VAP must not count as co-channel interference", 0, ch1.coChannelCount)
        assertEquals("Real external neighbors on CH 11 must be counted", 2, ch11.coChannelCount)
        assertTrue("Unsampled CH 3 must be flagged isUnsampled", ch3.isUnsampled)
        assertFalse("Unsampled channel must never win best recommendation", evaluation.recommendedChannel == 3)
    }

    @Test
    fun `Phase 2 Ubiquiti status cgi and OpenWrt iwinfo info extract ownInterfaceMacs for CRED-2`() {
        val ubntParsed = UbiquitiAirOsParser.parseStatusCgiJson(
            """{"interfaces":[{"ifname":"ath0","hwaddr":"24:A4:3C:AA:BB:CC"}],"wireless":{"apmac":"24:A4:3C:AA:BB:CD","frequency":"5500 MHz","noisef":-94,"chanbw":20,"ccq":980,"count":8}}"""
        )
        assertTrue(ubntParsed.ownMacs.contains("24:A4:3C:AA:BB:CC"))
        assertTrue(ubntParsed.ownMacs.contains("24:A4:3C:AA:BB:CD"))
        assertEquals(8, ubntParsed.connectedClientsCount)

        val openWrtParsed = OpenWrtUbusParser.parseIwinfoInfo(
            "phy0-ap0",
            org.json.JSONObject("""{"frequency":2437,"channel":6,"noise":-92,"htmode":"HT20","bssid":"00:25:68:11:22:33"}""")
        )
        assertEquals("00:25:68:11:22:33", openWrtParsed.bssid)
    }
}


