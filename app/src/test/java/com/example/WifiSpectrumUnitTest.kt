package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.wifi.ChannelRating
import com.example.data.wifi.ChannelRecommendationEngine
import com.example.data.wifi.EvaluationReadiness
import com.example.data.wifi.RecommendationAction
import com.example.data.wifi.ScanState
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.WifiScannerManager
import com.example.data.wifi.WifiSecurityType
import com.example.data.wifi.remote.FrequencyOccupancySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WifiSpectrumUnitTest {

    @Test
    fun testFrequencyToChannel24Ghz() {
        assertEquals(1, WifiFrequencyHelper.frequencyToChannel(2412))
        assertEquals(6, WifiFrequencyHelper.frequencyToChannel(2437))
        assertEquals(11, WifiFrequencyHelper.frequencyToChannel(2462))
        assertEquals(13, WifiFrequencyHelper.frequencyToChannel(2472))
        assertEquals(14, WifiFrequencyHelper.frequencyToChannel(2484))
    }

    @Test
    fun testFrequencyToChannel5Ghz() {
        assertEquals(36, WifiFrequencyHelper.frequencyToChannel(5180))
        assertEquals(40, WifiFrequencyHelper.frequencyToChannel(5200))
        assertEquals(48, WifiFrequencyHelper.frequencyToChannel(5240))
        assertEquals(149, WifiFrequencyHelper.frequencyToChannel(5745))
        assertEquals(165, WifiFrequencyHelper.frequencyToChannel(5825))
    }

    @Test
    fun testChannelToFrequencyMapping() {
        assertEquals(2412, WifiFrequencyHelper.channelToFrequency(1, WifiBand.BAND_2_4_GHZ))
        assertEquals(2437, WifiFrequencyHelper.channelToFrequency(6, WifiBand.BAND_2_4_GHZ))
        assertEquals(2462, WifiFrequencyHelper.channelToFrequency(11, WifiBand.BAND_2_4_GHZ))
        assertEquals(5180, WifiFrequencyHelper.channelToFrequency(36, WifiBand.BAND_5_GHZ))
    }

    @Test
    fun testParseSecurityType() {
        assertEquals(
            WifiSecurityType.WPA3,
            WifiFrequencyHelper.parseSecurityType("[WPA3-SAE-CCMP][ESS]")
        )
        assertEquals(
            WifiSecurityType.WPA2,
            WifiFrequencyHelper.parseSecurityType("[WPA2-PSK-CCMP][ESS]")
        )
        assertEquals(
            WifiSecurityType.OPEN,
            WifiFrequencyHelper.parseSecurityType("[ESS]")
        )
        assertEquals(
            WifiSecurityType.WEP,
            WifiFrequencyHelper.parseSecurityType("[WEP][ESS]")
        )
    }

    @Test
    fun testChannelRecommendationEngine24Ghz() {
        // Given APs heavily congesting channel 1 and channel 6
        val congestedAps = listOf(
            WifiAccessPoint(
                bssid = "AA:BB:CC:DD:EE:01",
                ssid = "Busy-AP-Ch1",
                frequencyMhz = 2412,
                channel = 1,
                channelWidthMhz = 20,
                rssiDbm = -40,
                securityType = WifiSecurityType.WPA2,
                band = WifiBand.BAND_2_4_GHZ,
                capabilities = "[WPA2-PSK-CCMP]"
            ),
            WifiAccessPoint(
                bssid = "AA:BB:CC:DD:EE:02",
                ssid = "Busy-AP-Ch6",
                frequencyMhz = 2437,
                channel = 6,
                channelWidthMhz = 20,
                rssiDbm = -45,
                securityType = WifiSecurityType.WPA2,
                band = WifiBand.BAND_2_4_GHZ,
                capabilities = "[WPA2-PSK-CCMP]"
            )
        )

        val recommendation = ChannelRecommendationEngine.evaluateBand(
            congestedAps,
            WifiBand.BAND_2_4_GHZ
        )

        assertNotNull(recommendation)
        // Channel 11 must be chosen as the cleanest non-overlapping channel (EXCELLENT or GOOD due to distant -45 dBm on CH 6)
        assertEquals(11, recommendation.recommendedChannel)
        assertTrue(
            "CH 11 should be EXCELLENT or GOOD, got ${recommendation.rating}",
            recommendation.rating == ChannelRating.EXCELLENT || recommendation.rating == ChannelRating.GOOD
        )
        assertTrue(recommendation.rationale.contains("11"))
    }

    @Test
    fun testChannelRecommendationEngine5Ghz() {
        val aps5G = listOf(
            WifiAccessPoint(
                bssid = "00:11:22:33:44:01",
                ssid = "Mikrotik-5G",
                frequencyMhz = 5180,
                channel = 36,
                channelWidthMhz = 40,
                rssiDbm = -50,
                securityType = WifiSecurityType.WPA3,
                band = WifiBand.BAND_5_GHZ,
                capabilities = "[WPA3-SAE-CCMP]"
            )
        )

        val recommendation = ChannelRecommendationEngine.evaluateBand(
            aps5G,
            WifiBand.BAND_5_GHZ
        )

        assertNotNull(recommendation)
        assertTrue(recommendation.recommendedChannel > 0)
        assertEquals(WifiBand.BAND_5_GHZ, recommendation.band)
    }

    @Test
    fun testSignalPercentageClamping() {
        val apStrong = WifiAccessPoint(
            bssid = "00:00:00:00:00:01",
            ssid = "StrongAP",
            frequencyMhz = 2412,
            channel = 1,
            channelWidthMhz = 20,
            rssiDbm = -30,
            securityType = WifiSecurityType.OPEN,
            band = WifiBand.BAND_2_4_GHZ,
            capabilities = ""
        )
        assertEquals(100, apStrong.signalPercent)

        val apWeak = WifiAccessPoint(
            bssid = "00:00:00:00:00:02",
            ssid = "WeakAP",
            frequencyMhz = 2412,
            channel = 1,
            channelWidthMhz = 20,
            rssiDbm = -105,
            securityType = WifiSecurityType.OPEN,
            band = WifiBand.BAND_2_4_GHZ,
            capabilities = ""
        )
        assertEquals(0, apWeak.signalPercent)
    }

    @Test
    fun testHiddenSsidFallback() {
        val hiddenAp = WifiAccessPoint(
            bssid = "AA:BB:CC:11:22:33",
            ssid = "",
            frequencyMhz = 2412,
            channel = 1,
            channelWidthMhz = 20,
            rssiDbm = -65,
            securityType = WifiSecurityType.WPA2,
            band = WifiBand.BAND_2_4_GHZ,
            capabilities = ""
        )
        assertTrue(hiddenAp.displaySsid.contains("مخفية"))
        assertTrue(hiddenAp.displaySsid.contains("AA:BB:CC:11:22:33"))
    }

    @Test
    fun testScanStateHierarchy() {
        val readyState: ScanState = ScanState.Ready(emptyList())
        assertTrue(readyState is ScanState.Ready)

        val noPermState: ScanState = ScanState.NoPermission
        assertEquals(ScanState.NoPermission, noPermState)

        val disabledState: ScanState = ScanState.WifiDisabled
        assertEquals(ScanState.WifiDisabled, disabledState)

        val emptyState: ScanState = ScanState.Empty
        assertEquals(ScanState.Empty, emptyState)

        val errorState: ScanState = ScanState.Error("Test error")
        assertTrue(errorState is ScanState.Error)
        assertEquals("Test error", (errorState as ScanState.Error).message)
    }

    @Test
    fun testScannerManagerNeverEmitsMockOrFakeTelemetries() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scanner = WifiScannerManager(context)
        val state = scanner.scan()
        // Must never return 9 hardcoded fake APs
        assertTrue(
            state is ScanState.Empty || state is ScanState.NoPermission ||
                state is ScanState.WifiDisabled || state is ScanState.LocationServicesDisabled
        )
        val aps = (state as? ScanState.Ready)?.accessPoints.orEmpty()
        assertTrue("Scanned access points must be empty when no physical APs broadcast", aps.isEmpty())
    }

    @Test
    fun test10StarChannelRatingComputation() {
        val aps = listOf(
            WifiAccessPoint(
                bssid = "AA:BB:CC:DD:EE:01",
                ssid = "AP-1",
                frequencyMhz = 2412,
                channel = 1,
                channelWidthMhz = 20,
                rssiDbm = -50,
                securityType = WifiSecurityType.WPA2,
                band = WifiBand.BAND_2_4_GHZ,
                capabilities = ""
            )
        )
        val rec = ChannelRecommendationEngine.evaluateBand(aps, WifiBand.BAND_2_4_GHZ)
        assertNotNull(rec)
        assertTrue(rec.allChannelScores.isNotEmpty())
        
        // Channel 1 has an AP so its score/star rating will be lower than empty channel 11
        val ch1 = rec.allChannelScores.firstOrNull { it.channel == 1 }
        val ch11 = rec.allChannelScores.firstOrNull { it.channel == 11 }
        assertNotNull(ch1)
        assertNotNull(ch11)
        assertTrue("Star rating must be between 1 and 10", ch1!!.starRating in 1..10)
        assertTrue("Star rating must be between 1 and 10", ch11!!.starRating in 1..10)
        assertTrue("Channel 11 should have >= stars than congested channel 1", ch11.starRating >= ch1.starRating)
        assertTrue("Channel scores must include channel width 20 MHz", ch1.channelWidthMhz == 20)
    }

    @Test
    fun testCurrentWifiConnectionModel() {
        val conn = com.example.data.wifi.CurrentWifiConnection(
            isConnected = true,
            ssid = "Talqa-Net 26",
            bssid = "ec:31:4a:1a:44:f9",
            frequencyMhz = 2462,
            channel = 11,
            rssiDbm = -60,
            linkSpeedMbps = 97,
            ipAddress = "10.50.7.251",
            distanceMetersApprox = 9.7
        )
        assertTrue(conn.isConnected)
        assertEquals("Talqa-Net 26", conn.ssid)
        assertEquals(11, conn.channel)
        assertEquals(97, conn.linkSpeedMbps)
        assertEquals("10.50.7.251", conn.ipAddress)
    }

    @Test
    fun testExcludedCurrentChannelDoesNotPenalizeItself() {
        val aps = listOf(
            // Own AP on Channel 6 should not disqualify Channel 6 when excluded
            WifiAccessPoint(
                bssid = "EC:31:4A:1A:44:F9",
                ssid = "My-Sector-AP",
                frequencyMhz = 2437,
                channel = 6,
                channelWidthMhz = 20,
                rssiDbm = -30,
                securityType = WifiSecurityType.WPA2,
                band = WifiBand.BAND_2_4_GHZ,
                capabilities = "[WPA2-PSK-CCMP]"
            )
        )

        val recExcluded = ChannelRecommendationEngine.evaluateBand(
            accessPoints = aps,
            band = WifiBand.BAND_2_4_GHZ,
            excludeChannel = 6
        )
        val ch6Excluded = recExcluded.allChannelScores.first { it.channel == 6 }
        assertTrue("Excluded channel 6 must not be recommended", recExcluded.recommendedChannel != 6)
        assertEquals("Physical AP on CH 6 is still counted in RF environment", 1, ch6Excluded.coChannelCount)
        assertEquals(3, recExcluded.topRecommendedChannels.size)
    }

    @Test
    fun testC5_ThreeWeakApsBeatOneStrongApInPhysicsEngine() {
        val aps = listOf(
            // 3 very weak APs (-92 dBm) on Channel 1 (~1.9e-9 mW total -> far below CCA-PD -82 dBm)
            WifiAccessPoint("00:00:00:00:01:01", "Far1", 2412, 1, 20, -92, WifiSecurityType.WPA2, WifiBand.BAND_2_4_GHZ, ""),
            WifiAccessPoint("00:00:00:00:01:02", "Far2", 2412, 1, 20, -92, WifiSecurityType.WPA2, WifiBand.BAND_2_4_GHZ, ""),
            WifiAccessPoint("00:00:00:00:01:03", "Far3", 2412, 1, 20, -92, WifiSecurityType.WPA2, WifiBand.BAND_2_4_GHZ, ""),
            // 1 very strong AP (-40 dBm) on Channel 6 (1e-4 mW -> 50,000x stronger!)
            WifiAccessPoint("00:00:00:00:06:01", "Near1", 2437, 6, 20, -40, WifiSecurityType.WPA2, WifiBand.BAND_2_4_GHZ, "")
        )
        val rec = ChannelRecommendationEngine.evaluateBand(aps, WifiBand.BAND_2_4_GHZ)
        val ch1 = rec.allChannelScores.first { it.channel == 1 }
        val ch6 = rec.allChannelScores.first { it.channel == 6 }
        assertTrue("3x -92 dBm (CH 1) MUST score MUCH better than 1x -40 dBm (CH 6)", ch1.starRating > ch6.starRating)
        assertTrue("CINR on CH 1 must exceed CINR on CH 6", (ch1.estimatedCinrDb ?: 0.0) > (ch6.estimatedCinrDb ?: 0.0))
    }

    @Test
    fun testH4_80MhzOverlapCountsAsTrueCciNotAci() {
        val wideAp = WifiAccessPoint(
            bssid = "AA:BB:CC:DD:EE:42",
            ssid = "Wide80",
            frequencyMhz = 5180,
            channel = 36,
            channelWidthMhz = 80,
            rssiDbm = -50,
            securityType = WifiSecurityType.WPA2,
            band = WifiBand.BAND_5_GHZ,
            capabilities = "",
            centerFreq0Mhz = 5210
        )
        val rec = ChannelRecommendationEngine.evaluateBand(listOf(wideAp), WifiBand.BAND_5_GHZ, targetWidthMhz = 20)
        val ch44 = rec.allChannelScores.first { it.channel == 44 }
        assertTrue("CH 44 falls inside 80 MHz block centered at 5210 -> must count as coChannelCount >= 1", ch44.coChannelCount >= 1)
    }

    @Test
    fun testM2_PerFrequencyNoiseFloorNotSmearedAcrossBand() {
        val occ = listOf(
            FrequencyOccupancySample(freqMhz = 2412, usagePercent = 85.0, noiseFloorDbm = -72),
            FrequencyOccupancySample(freqMhz = 2462, usagePercent = 2.0, noiseFloorDbm = -98)
        )
        val rec = ChannelRecommendationEngine.evaluateBand(
            accessPoints = emptyList(),
            band = WifiBand.BAND_2_4_GHZ,
            occupancySamples = occ
        )
        val ch1 = rec.allChannelScores.first { it.channel == 1 }
        val ch11 = rec.allChannelScores.first { it.channel == 11 }
        assertEquals(-72, ch1.effectiveNoiseFloorDbm)
        assertEquals(-98, ch11.effectiveNoiseFloorDbm)
        assertTrue(ch11.starRating > ch1.starRating)
        assertEquals(EvaluationReadiness.READY_FULL_SCAN, rec.readiness)
    }

    @Test
    fun testH6_ScanAgeComputationAndPassiveReadinessHonesty() {
        val ageMs = WifiScannerManager.computeScanAgeMs(
            resultTimestampUs = 50_000_000L, // 50s
            nowElapsedUs = 120_000_000L // 120s
        )
        assertEquals(70_000L, ageMs)

        val emptyRec = ChannelRecommendationEngine.evaluateBand(emptyList(), WifiBand.BAND_2_4_GHZ)
        assertEquals(EvaluationReadiness.INSUFFICIENT_DATA, emptyRec.readiness)
        assertEquals(0, emptyRec.allChannelScores.first().starRating)
    }

    @Test
    fun testRecalibratedScoringGives8To10StarsForCleanChannelsAndTaperedAdjacentPenalty() {
        val aps = listOf(
            WifiAccessPoint(
                bssid = "AA:00:00:00:00:01",
                ssid = "Neighbor-1",
                frequencyMhz = 2412,
                channel = 1,
                channelWidthMhz = 20,
                rssiDbm = -45,
                securityType = WifiSecurityType.WPA2,
                band = WifiBand.BAND_2_4_GHZ,
                capabilities = ""
            ),
            WifiAccessPoint(
                bssid = "AA:00:00:00:00:02",
                ssid = "Neighbor-2",
                frequencyMhz = 2412,
                channel = 1,
                channelWidthMhz = 20,
                rssiDbm = -50,
                securityType = WifiSecurityType.WPA2,
                band = WifiBand.BAND_2_4_GHZ,
                capabilities = ""
            ),
            WifiAccessPoint(
                bssid = "AA:00:00:00:00:03",
                ssid = "Neighbor-3",
                frequencyMhz = 2412,
                channel = 1,
                channelWidthMhz = 20,
                rssiDbm = -42,
                securityType = WifiSecurityType.WPA2,
                band = WifiBand.BAND_2_4_GHZ,
                capabilities = ""
            )
        )

        val rec = ChannelRecommendationEngine.evaluateBand(aps, WifiBand.BAND_2_4_GHZ)
        val ch1 = rec.allChannelScores.first { it.channel == 1 }
        val ch2 = rec.allChannelScores.first { it.channel == 2 }
        val ch11 = rec.allChannelScores.first { it.channel == 11 }

        val ch6 = rec.allChannelScores.first { it.channel == 6 }
        assertTrue("Heavily congested CH 1 should score <= 4 stars", ch1.starRating <= 4)
        assertEquals("Partial-overlap CH 2 must NOT inflate coChannelCount (CRED-3)", 0, ch2.coChannelCount)
        assertTrue("Partial-overlap CH 2 must suffer heavy ACI penalty", ch2.adjacentChannelCount >= 1 && ch2.starRating <= 5)
        assertTrue("Non-overlapping CH 6 should score well above CH 1", ch6.starRating > ch1.starRating)
        assertTrue("Clean CH 11 must score between 8 and 10 stars", ch11.starRating in 8..10)
    }

    @Test
    fun testStickyCacheRetainsLastScanWhenThrottledEmpty() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scanner = WifiScannerManager(context)
        val sampleAp = WifiAccessPoint(
            bssid = "11:22:33:44:55:66",
            ssid = "Cached-Sector",
            frequencyMhz = 2462,
            channel = 11,
            channelWidthMhz = 20,
            rssiDbm = -62,
            securityType = WifiSecurityType.WPA2,
            band = WifiBand.BAND_2_4_GHZ,
            capabilities = ""
        )

        val first = scanner.resolveWithStickyCache(listOf(sampleAp))
        assertEquals(1, first.size)

        // Android scan throttling returns an empty list -> Sticky Cache must preserve previous scan
        val throttled = scanner.resolveWithStickyCache(emptyList())
        assertEquals(1, throttled.size)
        assertEquals("11:22:33:44:55:66", throttled.first().bssid)
    }

    @Test
    fun testChannelApplierServiceCommandsAndFallback() = kotlinx.coroutines.runBlocking {
        val openWrtCmd = com.example.data.network.ChannelApplierService.buildOpenWrtChannelCommand(11)
        assertEquals(
            "uci set wireless.radio0.channel='11' && uci commit wireless && wifi reload",
            openWrtCmd
        )

        val ubntCmd = com.example.data.network.ChannelApplierService.buildUbiquitiAirOsFrequencyCommand(5500)
        assertTrue(ubntCmd.contains("radio.1.freq=5500"))
        assertTrue(ubntCmd.contains("/tmp/system.cfg"))
        assertTrue(ubntCmd.contains("cfgmtd -w -p /etc/ && /usr/etc/rc.d/rc.softrestart save"))

        // Missing SSH password must gracefully return RequiresWebFallback with URL and frequency
        val ubntNoPass = com.example.data.network.NetworkDevice(
            name = "LiteBeam-North",
            ipAddress = "10.10.1.55",
            vendor = com.example.data.network.DeviceVendorProtocol.UBIQUITI_AIROS,
            managementPort = 22,
            credentials = "ubnt",
            password = ""
        )
        val result = com.example.data.network.ChannelApplierService.applyChannel(
            device = ubntNoPass,
            channel = 11,
            frequencyMhz = 2462,
            mainRouterProfile = null
        )
        assertTrue("Missing SSH password should trigger web fallback", result is com.example.data.network.ChannelApplyResult.RequiresWebFallback)
        val fallback = result as com.example.data.network.ChannelApplyResult.RequiresWebFallback
        assertEquals("http://10.10.1.55", fallback.webUrl)
        assertEquals("2462", fallback.frequencyCopyText)
    }

    // ==================== Phase 1 Credibility & Anti-Oscillation Tests ====================

    @Test
    fun testCred1AndCred5_NoOscillationBetweenCh1AndCh11WithSingleChannelNoiseFloor() {
        // Ubiquiti/OpenWrt scenario: only current channel noise floor (-82 dBm), 0 external APs
        val onCh1 = ChannelRecommendationEngine.evaluateBand(
            accessPoints = emptyList(),
            band = WifiBand.BAND_2_4_GHZ,
            currentChannel = 1,
            remoteNoiseFloorDbm = -82,
            remoteChannelUtilizationPercent = 30
        )
        assertEquals(EvaluationReadiness.READY_FULL_SCAN, onCh1.readiness)
        assertEquals(RecommendationAction.STAY_ON_CURRENT, onCh1.action)
        assertEquals(1, onCh1.recommendedChannel)

        // Move device to CH 11 under identical single-channel NF (-82 dBm) -> MUST stay on CH 11 (zero ping-pong!)
        val onCh11 = ChannelRecommendationEngine.evaluateBand(
            accessPoints = emptyList(),
            band = WifiBand.BAND_2_4_GHZ,
            currentChannel = 11,
            remoteNoiseFloorDbm = -82,
            remoteChannelUtilizationPercent = 30
        )
        assertEquals(EvaluationReadiness.READY_FULL_SCAN, onCh11.readiness)
        assertEquals(RecommendationAction.STAY_ON_CURRENT, onCh11.action)
        assertEquals(11, onCh11.recommendedChannel)
    }

    @Test
    fun testCred2_OwnApAndVirtualApExcludedAndOwnClientsDiscounted() {
        val ownAndVapAps = listOf(
            // Exact own sector BSSID on CH 1 at -40 dBm
            WifiAccessPoint("CC:2D:E0:11:22:01", "My-Sector", 2412, 1, 20, -40, WifiSecurityType.WPA2, WifiBand.BAND_2_4_GHZ, ""),
            // Virtual AP derived from same radio (5-byte prefix match on CH 1)
            WifiAccessPoint("CC:2D:E0:11:22:02", "My-Sector-Guest", 2412, 1, 20, -41, WifiSecurityType.OPEN, WifiBand.BAND_2_4_GHZ, ""),
            // RouterOS locally-administered VAP (bit 1 of byte 0 toggled: CC -> CE)
            WifiAccessPoint("CE:2D:E0:11:22:01", "My-Sector-Hotspot", 2412, 1, 20, -42, WifiSecurityType.OPEN, WifiBand.BAND_2_4_GHZ, "")
        )
        val rec = ChannelRecommendationEngine.evaluateBand(
            accessPoints = ownAndVapAps,
            band = WifiBand.BAND_2_4_GHZ,
            currentChannel = 1,
            excludedBssids = setOf("cc:2d:e0:11:22:01"),
            ownConnectedClientsCount = 10
        )
        val ch1 = rec.allChannelScores.first { it.channel == 1 }
        assertEquals("Own AP & derived VAPs must NOT be counted as interference", 0, ch1.coChannelCount)
        assertEquals(RecommendationAction.STAY_ON_CURRENT, rec.action)
        assertEquals(1, rec.recommendedChannel)
    }

    @Test
    fun testCred3_24GhzSeparatesTrueCciFromPartialOverlapAciWithMonotonicDecay() {
        val neighborOnCh1 = listOf(
            WifiAccessPoint("AA:BB:CC:11:22:33", "External-Ch1", 2412, 1, 20, -52, WifiSecurityType.WPA2, WifiBand.BAND_2_4_GHZ, "")
        )
        val rec = ChannelRecommendationEngine.evaluateBand(
            accessPoints = neighborOnCh1,
            band = WifiBand.BAND_2_4_GHZ
        )
        val ch1 = rec.allChannelScores.first { it.channel == 1 }
        val ch2 = rec.allChannelScores.first { it.channel == 2 }
        val ch3 = rec.allChannelScores.first { it.channel == 3 }
        val ch4 = rec.allChannelScores.first { it.channel == 4 }
        val ch6 = rec.allChannelScores.first { it.channel == 6 }

        assertEquals(1, ch1.coChannelCount)
        assertEquals(0, ch2.coChannelCount)
        assertEquals(0, ch3.coChannelCount)
        assertEquals(0, ch4.coChannelCount)
        assertEquals(1, ch2.adjacentChannelCount)
        assertEquals(1, ch3.adjacentChannelCount)
        assertEquals(1, ch4.adjacentChannelCount)

        // Impact must decay monotonically: CH 2 > CH 3 > CH 4 > CH 6
        assertTrue("CH 2 ACI must exceed CH 3", (ch2.aciPowerDbm ?: -120.0) > (ch3.aciPowerDbm ?: -120.0))
        assertTrue("CH 3 ACI must exceed CH 4", (ch3.aciPowerDbm ?: -120.0) > (ch4.aciPowerDbm ?: -120.0))
        assertTrue("CH 4 congestion must be >= CH 6", ch4.congestionPercent >= ch6.congestionPercent)
    }

    @Test
    fun testCred5_RealCongestionTriggersSwitchThenReScanStaysOnNewChannel() {
        val externalOnCh1 = WifiAccessPoint(
            bssid = "99:88:77:66:55:44",
            ssid = "Strong-Competitor",
            frequencyMhz = 2412,
            channel = 1,
            channelWidthMhz = 20,
            rssiDbm = -52,
            securityType = WifiSecurityType.WPA2,
            band = WifiBand.BAND_2_4_GHZ,
            capabilities = ""
        )
        // Step 1: Our device is on CH 1 alongside strong competitor -> MUST recommend switch to CH 11
        val beforeSwitch = ChannelRecommendationEngine.evaluateBand(
            accessPoints = listOf(externalOnCh1),
            band = WifiBand.BAND_2_4_GHZ,
            currentChannel = 1,
            excludedBssids = setOf("CC:2D:E0:AA:BB:CC")
        )
        assertEquals(RecommendationAction.SWITCH_RECOMMENDED, beforeSwitch.action)
        assertEquals(11, beforeSwitch.recommendedChannel)
        assertTrue(beforeSwitch.improvementPercent >= 15)

        // Step 2: We switched our device to CH 11 (competitor stays on CH 1, our own beacon moves to CH 11)
        val ownBeaconOnCh11 = WifiAccessPoint(
            bssid = "CC:2D:E0:AA:BB:CC",
            ssid = "My-Sector",
            frequencyMhz = 2462,
            channel = 11,
            channelWidthMhz = 20,
            rssiDbm = -38,
            securityType = WifiSecurityType.WPA2,
            band = WifiBand.BAND_2_4_GHZ,
            capabilities = ""
        )
        val afterSwitch = ChannelRecommendationEngine.evaluateBand(
            accessPoints = listOf(externalOnCh1, ownBeaconOnCh11),
            band = WifiBand.BAND_2_4_GHZ,
            currentChannel = 11,
            excludedBssids = setOf("CC:2D:E0:AA:BB:CC")
        )
        assertEquals(RecommendationAction.STAY_ON_CURRENT, afterSwitch.action)
        assertEquals(11, afterSwitch.recommendedChannel)
    }

    @Test
    fun testCred4_UnsampledChannelsCannotWinBestRecommendation() {
        val partialOccupancy = listOf(
            FrequencyOccupancySample(freqMhz = 2412, usagePercent = 45.0, noiseFloorDbm = -84),
            FrequencyOccupancySample(freqMhz = 2437, usagePercent = 18.0, noiseFloorDbm = -91)
            // CH 11 (2462) intentionally missing (unsampled due to short scan window)
        )
        val rec = ChannelRecommendationEngine.evaluateBand(
            accessPoints = emptyList(),
            band = WifiBand.BAND_2_4_GHZ,
            occupancySamples = partialOccupancy
        )
        val ch11 = rec.allChannelScores.first { it.channel == 11 }
        assertTrue("Unsampled CH 11 must be flagged isUnsampled", ch11.isUnsampled)
        assertEquals("Cleanest SAMPLED channel CH 6 must win, never unsampled CH 11", 6, rec.recommendedChannel)
    }

    @Test
    fun testCred1_NoOscillationWhenSingleChannelNoiseFloorIsHigh() {
        for (noiseDbm in listOf(-74, -70)) {
            val onCh1 = ChannelRecommendationEngine.evaluateBand(
                accessPoints = emptyList(),
                band = WifiBand.BAND_2_4_GHZ,
                currentChannel = 1,
                remoteNoiseFloorDbm = noiseDbm,
                remoteChannelUtilizationPercent = 25
            )
            assertEquals(EvaluationReadiness.READY_FULL_SCAN, onCh1.readiness)
            assertEquals("Must stay on CH 1 at single-channel NF=$noiseDbm dBm", RecommendationAction.STAY_ON_CURRENT, onCh1.action)
            assertEquals(1, onCh1.recommendedChannel)
            val ch1Score = onCh1.allChannelScores.first { it.channel == 1 }
            assertTrue("High noise floor $noiseDbm dBm must still lower star rating honestly (< 9)", ch1Score.starRating < 9)

            val onCh11 = ChannelRecommendationEngine.evaluateBand(
                accessPoints = emptyList(),
                band = WifiBand.BAND_2_4_GHZ,
                currentChannel = 11,
                remoteNoiseFloorDbm = noiseDbm,
                remoteChannelUtilizationPercent = 25
            )
            assertEquals(EvaluationReadiness.READY_FULL_SCAN, onCh11.readiness)
            assertEquals("Must stay on CH 11 at single-channel NF=$noiseDbm dBm", RecommendationAction.STAY_ON_CURRENT, onCh11.action)
            assertEquals(11, onCh11.recommendedChannel)
        }
    }
}
