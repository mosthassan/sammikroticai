package com.example.wifi

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.TenantIsolationManager
import com.example.data.local.AppDatabase
import com.example.data.network.ChannelApplierService
import com.example.data.network.ChannelApplyResult
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.OuiVendorLookup
import com.example.data.wifi.ChannelChangeHistoryStore
import com.example.data.wifi.ChannelChangeRecord
import com.example.data.wifi.ChannelRecommendationEngine
import com.example.data.wifi.WifiAccessPoint
import com.example.data.wifi.WifiBand
import com.example.data.wifi.WifiFrequencyHelper
import com.example.data.wifi.WifiSecurityType
import com.example.data.wifi.remote.NoiseFloorQuality
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanTransportPath
import com.example.ui.wifi.WifiSpectrumViewModel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpectrumUpgradeAndRollbackTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    AppDatabase.installTriggers(db)
                    AppDatabase.seedDefaultData(db)
                }
            })
            .build()
        ChannelChangeHistoryStore.getInstance(context).clearAllForTenant()
    }

    @After
    fun tearDown() {
        ChannelChangeHistoryStore.getInstance(context).clearAllForTenant()
        db.close()
    }

    private fun fakeAp(
        bssid: String,
        ssid: String = "TestAP",
        channel: Int,
        band: WifiBand,
        rssiDbm: Int = -55,
        widthMhz: Int = 20,
        capabilities: String = "[WPA2-PSK-CCMP]"
    ): WifiAccessPoint {
        val freq = WifiFrequencyHelper.channelToFrequency(channel, band)
            ?: error("Unsupported channel $channel on $band")
        return WifiAccessPoint(
            bssid = bssid,
            ssid = ssid,
            frequencyMhz = freq,
            channel = channel,
            channelWidthMhz = widthMhz,
            rssiDbm = rssiDbm,
            securityType = WifiSecurityType.WPA2,
            band = band,
            capabilities = capabilities
        )
    }

    @Test
    fun `5GHz DFS channels are flagged accurately and non-DFS is prioritized when clean`() {
        assertTrue(WifiFrequencyHelper.isDfsChannel(52))
        assertTrue(WifiFrequencyHelper.isDfsChannel(100))
        assertTrue(WifiFrequencyHelper.isDfsChannel(144))
        assertFalse(WifiFrequencyHelper.isDfsChannel(36))
        assertFalse(WifiFrequencyHelper.isDfsChannel(149))
        assertEquals("UNII-2A DFS", WifiFrequencyHelper.get5GhzSegmentLabel(56))
        assertEquals("UNII-2C DFS", WifiFrequencyHelper.get5GhzSegmentLabel(116))
        assertEquals("UNII-2C طقس DFS", WifiFrequencyHelper.get5GhzSegmentLabel(120))
        assertEquals("UNII-3", WifiFrequencyHelper.get5GhzSegmentLabel(153))

        // Congest all non-DFS channels cleanly except UNII-3 157/161 -> engine must prefer non-DFS over empty DFS
        val congestedAps = listOf(
            fakeAp("00:11:22:33:44:01", "U1-36", channel = 36, band = WifiBand.BAND_5_GHZ, rssiDbm = -45),
            fakeAp("00:11:22:33:44:02", "U1-40", channel = 40, band = WifiBand.BAND_5_GHZ, rssiDbm = -45),
            fakeAp("00:11:22:33:44:03", "U1-44", channel = 44, band = WifiBand.BAND_5_GHZ, rssiDbm = -45),
            fakeAp("00:11:22:33:44:04", "U1-48", channel = 48, band = WifiBand.BAND_5_GHZ, rssiDbm = -45),
            fakeAp("00:11:22:33:44:05", "U3-149", channel = 149, band = WifiBand.BAND_5_GHZ, rssiDbm = -45),
            fakeAp("00:11:22:33:44:06", "U3-153", channel = 153, band = WifiBand.BAND_5_GHZ, rssiDbm = -45)
        )

        val rec = ChannelRecommendationEngine.evaluateBand(
            accessPoints = congestedAps,
            band = WifiBand.BAND_5_GHZ,
            targetWidthMhz = 20
        )

        assertFalse("Clean non-DFS channel 157/161 should win over DFS", WifiFrequencyHelper.isDfsChannel(rec.recommendedChannel))
        assertTrue(rec.recommendedChannel in listOf(157, 161))
        assertFalse(rec.hasDfsRecommendation)

        // When all non-DFS channels (including CH 165) are saturated, DFS fallback triggers clear DFS CAC notice
        val saturatedNonDfs = (WifiFrequencyHelper.STANDARD_5_GHZ_CHANNELS + 165).mapIndexed { idx, ch ->
            fakeAp("00:11:22:33:55:${idx.toString().padStart(2, '0')}", "Sat-$ch", channel = ch, band = WifiBand.BAND_5_GHZ, rssiDbm = -42)
        }
        val dfsRec = ChannelRecommendationEngine.evaluateBand(
            accessPoints = saturatedNonDfs,
            band = WifiBand.BAND_5_GHZ,
            targetWidthMhz = 20
        )
        assertTrue("Expected DFS channel recommendation when all non-DFS are busy", WifiFrequencyHelper.isDfsChannel(dfsRec.recommendedChannel))
        assertTrue(dfsRec.hasDfsRecommendation)
        assertNotNull(dfsRec.dfsNoticeArabic)
        assertTrue(dfsRec.dfsNoticeArabic!!.contains("DFS"))
    }

    @Test
    fun `5GHz 80MHz bonded width detects overlap with neighboring AP in same 80MHz block`() {
        val span36At80 = WifiFrequencyHelper.getSpanned5GhzChannels(36, 80)
        assertEquals(setOf(36, 40, 44, 48), span36At80)

        // An AP on channel 44 overlaps with 80MHz centered on 36!
        val aps = listOf(
            fakeAp("AA:11:22:33:44:44", "Neighbor-44", channel = 44, band = WifiBand.BAND_5_GHZ, rssiDbm = -44, widthMhz = 20)
        )
        val rec80 = ChannelRecommendationEngine.evaluateBand(
            accessPoints = aps,
            band = WifiBand.BAND_5_GHZ,
            targetWidthMhz = 80
        )
        val ch36Score = rec80.allChannelScores.first { it.channel == 36 }
        assertTrue("CH 36 at 80MHz must count true CCI overlap from CH 44", ch36Score.coChannelCount >= 1)
        assertTrue("Expected recommendation to avoid CH 36 block and pick UNII-3", rec80.recommendedChannel >= 149)
    }

    @Test
    fun `remote real noise floor and utilization penalize active channel`() {
        val noiseSnapshot = RemoteNoiseFloorSnapshot(
            deviceName = "Sector North",
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            interfaceName = "wlan1",
            band = WifiBand.BAND_2_4_GHZ,
            noiseFloorDbm = -72,
            currentFrequencyMhz = 2412,
            currentChannel = 1,
            channelWidthMhz = 20,
            channelUtilizationPercent = 82,
            transportPath = RemoteScanTransportPath.DIRECT_MIKROTIK_API
        )
        assertEquals(NoiseFloorQuality.NOISY, noiseSnapshot.quality)
        val rec = ChannelRecommendationEngine.evaluateBand(
            accessPoints = emptyList(),
            band = WifiBand.BAND_2_4_GHZ,
            targetWidthMhz = 20,
            remoteNoiseFloorDbm = noiseSnapshot.noiseFloorDbm,
            remoteChannelUtilizationPercent = noiseSnapshot.channelUtilizationPercent,
            currentChannel = noiseSnapshot.currentChannel,
            occupancySamples = listOf(
                com.example.data.wifi.remote.FrequencyOccupancySample(
                    freqMhz = 2412,
                    usagePercent = 82.0,
                    noiseFloorDbm = -72
                ),
                com.example.data.wifi.remote.FrequencyOccupancySample(
                    freqMhz = 2462,
                    usagePercent = 2.0,
                    noiseFloorDbm = -96
                )
            )
        )
        val ch1Score = rec.allChannelScores.first { it.channel == 1 }
        assertTrue("Noisy remote channel 1 should have elevated congestion", ch1Score.congestionPercent > 20)
        assertTrue("Recommendation should steer away from noisy CH 1", rec.recommendedChannel != 1)
    }

    @Test
    fun `ChannelApplierService enforces PrivateIpGuard and safe interface validation before remote execution`() = runTest {
        val publicDevice = NetworkDevice(
            id = "pub-1",
            name = "Public Target",
            ipAddress = "8.8.8.8",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS
        )
        val pubResult = ChannelApplierService.applyChannel(
            device = publicDevice,
            channel = 11,
            frequencyMhz = 2462,
            mainRouterProfile = null
        )
        assertTrue(pubResult is ChannelApplyResult.Error)
        assertTrue((pubResult as ChannelApplyResult.Error).messageArabic.contains("RFC1918") || pubResult.messageArabic.contains("الخاصة"))

        val loopbackDevice = publicDevice.copy(ipAddress = "127.0.0.1")
        val loopbackResult = ChannelApplierService.applyChannel(
            device = loopbackDevice,
            channel = 6,
            frequencyMhz = 2437,
            mainRouterProfile = null
        )
        assertTrue(loopbackResult is ChannelApplyResult.Error)

        val injectionDevice = NetworkDevice(
            id = "inj-1",
            name = "Bad Interface",
            ipAddress = "192.168.88.10",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            interfaceName = "wlan1; /system reboot"
        )
        val injResult = ChannelApplierService.applyChannel(
            device = injectionDevice,
            channel = 149,
            frequencyMhz = 5745,
            mainRouterProfile = null,
            preferredInterfaceOverride = "wlan1;reboot"
        )
        assertTrue(injResult is ChannelApplyResult.Error)

        // OpenWrt backwards compatibility & 5GHz smart radio resolution
        assertEquals(
            "uci set wireless.radio0.channel='11' && uci commit wireless && wifi reload",
            ChannelApplierService.buildOpenWrtChannelCommand(11)
        )
        assertEquals("radio1", ChannelApplierService.resolveOpenWrtRadioSection(WifiBand.BAND_5_GHZ, null))
        assertEquals(
            "uci set wireless.radio1.channel='149' && uci commit wireless && wifi reload",
            ChannelApplierService.buildOpenWrtChannelCommand(149, "radio1")
        )
    }

    @Test
    fun `ChannelChangeHistoryStore persists without secrets supports rollback and is wiped by TenantIsolationManager`() = runTest {
        val store = ChannelChangeHistoryStore.getInstance(context)
        val leakedPassword = "UltraSecretRouterPassword#123"
        val rec = store.recordChange(
            ChannelChangeRecord(
                id = "rec-1",
                deviceId = "sector-1",
                deviceName = "Sector East",
                deviceIp = "192.168.88.50",
                vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                interfaceName = "wlan1",
                band = WifiBand.BAND_5_GHZ,
                previousChannel = 36,
                previousFrequencyMhz = 5180,
                newChannel = 149,
                newFrequencyMhz = 5745,
                channelWidthMhz = 20,
                statusMessage = "Updated with password=$leakedPassword safely"
            )
        )

        val historyFile = File(context.filesDir, ChannelChangeHistoryStore.FILE_NAME)
        assertTrue("History file should be written atomically", historyFile.exists())
        val rawDisk = historyFile.readText()
        assertFalse("Secrets/passwords must NEVER be stored in channel history JSON", rawDisk.contains(leakedPassword))

        assertTrue(rec.canRollback)
        assertEquals("rec-1", store.latestRollbackCandidateForDevice("sector-1")?.id)
        assertEquals("rec-1", store.latestRollbackCandidate()?.id)

        // Mark rolled back
        val rollbackRec = store.recordChange(
            ChannelChangeRecord(
                id = "rec-rollback-1",
                deviceId = "sector-1",
                deviceName = "Sector East",
                deviceIp = "192.168.88.50",
                vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
                interfaceName = "wlan1",
                band = WifiBand.BAND_5_GHZ,
                previousChannel = 149,
                previousFrequencyMhz = 5745,
                newChannel = 36,
                newFrequencyMhz = 5180,
                channelWidthMhz = 20,
                isRollback = true
            )
        )
        store.markRolledBack("rec-1", rollbackRec.id)
        assertNull(store.latestRollbackCandidate())

        // TenantIsolationManager must wipe both memory and disk file
        TenantIsolationManager.wipeLocalTenantWorkspace(
            context = context,
            db = db
        )
        assertTrue("Channel change history must be empty after tenant wipe", store.records.value.isEmpty())
        assertFalse("channel_change_history.json must be deleted on tenant wipe", historyFile.exists())
    }

    @Test
    fun `classifyApInterference and Mikrotik occupancy marker and OUI vendor enrichment work accurately`() {
        val coChannelAp = fakeAp("4C:5E:0C:11:22:33", "MT-Peer", channel = 36, band = WifiBand.BAND_5_GHZ)
        val adjacent40Ap = fakeAp("24:5A:4C:44:55:66", "UBNT-Adj", channel = 40, band = WifiBand.BAND_5_GHZ, widthMhz = 40)
        val farAp = fakeAp("00:11:22:33:44:55", "Far-157", channel = 157, band = WifiBand.BAND_5_GHZ)

        val edgeAdjAp = fakeAp("24:5A:4C:44:55:66", "UBNT-Adj", channel = 40, band = WifiBand.BAND_5_GHZ, widthMhz = 20)
        assertEquals(
            WifiSpectrumViewModel.Companion.ApInterferenceRelation.CO_CHANNEL,
            WifiSpectrumViewModel.classifyApInterference(coChannelAp, referenceChannel = 36, referenceWidthMhz = 20)
        )
        assertEquals(
            WifiSpectrumViewModel.Companion.ApInterferenceRelation.CO_CHANNEL,
            WifiSpectrumViewModel.classifyApInterference(adjacent40Ap, referenceChannel = 36, referenceWidthMhz = 40)
        )
        assertEquals(
            WifiSpectrumViewModel.Companion.ApInterferenceRelation.ADJACENT,
            WifiSpectrumViewModel.classifyApInterference(edgeAdjAp, referenceChannel = 36, referenceWidthMhz = 20)
        )
        assertEquals(
            WifiSpectrumViewModel.Companion.ApInterferenceRelation.CLEAR,
            WifiSpectrumViewModel.classifyApInterference(farAp, referenceChannel = 36, referenceWidthMhz = 20)
        )

        val occupancyMarker = fakeAp(
            bssid = "MT:FREQ:5180",
            ssid = "قياس طيف (5180 MHz)",
            channel = 36,
            band = WifiBand.BAND_5_GHZ,
            capabilities = "MIKROTIK_FREQ_USAGE"
        )
        assertTrue(WifiFrequencyHelper.isMikrotikOccupancyMarker(occupancyMarker))
        assertFalse(WifiFrequencyHelper.isMikrotikOccupancyMarker(coChannelAp))
        assertEquals("MikroTik", OuiVendorLookup.lookupVendor(coChannelAp.bssid))
        assertEquals("Ubiquiti", OuiVendorLookup.lookupVendor(adjacent40Ap.bssid))
    }
}
