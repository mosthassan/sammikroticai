package com.example.wifi

import com.example.data.network.DeviceVendorProtocol
import com.example.data.wifi.ChannelChangeRecord
import com.example.data.wifi.WifiBand
import com.example.domain.network.BeforeChannelChangeSnapshot
import com.example.domain.network.PostChangeVerdict
import com.example.domain.network.PostChannelChangeVerifier
import com.example.domain.network.SafeLinkTelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PostChannelChangeVerifierTest {

    private fun sampleRollbackRecord() = ChannelChangeRecord(
        deviceId = "dev_sec_1",
        deviceName = "Sector North",
        deviceIp = "10.0.0.51",
        vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
        interfaceName = "wlan1",
        band = WifiBand.BAND_5_GHZ,
        previousChannel = 36,
        previousFrequencyMhz = 5180,
        newChannel = 149,
        newFrequencyMhz = 5745
    )

    @Test
    fun `Returns IMPROVED when post-change health score increases by at least 12 points`() {
        val before = BeforeChannelChangeSnapshot(
            deviceId = "dev_sec_1",
            deviceName = "Sector North",
            deviceIp = "10.0.0.51",
            previousChannel = 36,
            newChannel = 149,
            noiseFloorDbm = -74,
            txCcqPercent = 62,
            rttAvgMs = 35.0,
            healthScore = 52
        )
        val after = SafeLinkTelemetrySample(
            deviceId = "dev_sec_1",
            deviceName = "Sector North",
            deviceIp = "10.0.0.51",
            channel = 149,
            noiseFloorDbm = -93,
            txCcqPercent = 96,
            connectedClientsCount = 15,
            rttAvgMs = 9.0,
            rttJitterMs = 2.0,
            packetLossPercent = 0
        )

        val result = PostChannelChangeVerifier.evaluatePostChangeOutcome(
            before = before,
            afterSample = after,
            rollbackRecord = sampleRollbackRecord()
        )
        assertEquals(PostChangeVerdict.IMPROVED, result.verdict)
        assertTrue("Expected deltaScore >= 12, got ${result.deltaScore}", result.deltaScore >= 12)
        assertTrue(result.titleAr.contains("نجح التحسين"))
    }

    @Test
    fun `Returns DEGRADED_ROLLBACK_RECOMMENDED when post-change score drops or stays below 55`() {
        val before = BeforeChannelChangeSnapshot(
            deviceId = "dev_sec_1",
            deviceName = "Sector North",
            deviceIp = "10.0.0.51",
            previousChannel = 36,
            newChannel = 149,
            noiseFloorDbm = -88,
            txCcqPercent = 84,
            rttAvgMs = 14.0,
            healthScore = 82
        )
        val after = SafeLinkTelemetrySample(
            deviceId = "dev_sec_1",
            deviceName = "Sector North",
            deviceIp = "10.0.0.51",
            channel = 149,
            noiseFloorDbm = -72,
            txCcqPercent = 56,
            hwRetriesPercent = 28,
            connectedClientsCount = 15,
            rttAvgMs = 68.0,
            rttJitterMs = 35.0,
            packetLossPercent = 10
        )

        val result = PostChannelChangeVerifier.evaluatePostChangeOutcome(
            before = before,
            afterSample = after,
            rollbackRecord = sampleRollbackRecord()
        )
        assertEquals(PostChangeVerdict.DEGRADED_ROLLBACK_RECOMMENDED, result.verdict)
        assertNotNull(result.rollbackRecord)
        assertEquals(36, result.rollbackRecord?.previousChannel)
        assertTrue(result.summaryAr.contains("التراجع الفوري"))
    }

    @Test
    fun `Returns STABLE_ACCEPTABLE when link stays healthy with modest gain under 12 points`() {
        val before = BeforeChannelChangeSnapshot(
            deviceId = "dev_sec_1",
            deviceName = "Sector North",
            deviceIp = "10.0.0.51",
            previousChannel = 36,
            newChannel = 40,
            noiseFloorDbm = -90,
            txCcqPercent = 90,
            rttAvgMs = 11.0,
            healthScore = 92
        )
        val after = SafeLinkTelemetrySample(
            deviceId = "dev_sec_1",
            deviceName = "Sector North",
            deviceIp = "10.0.0.51",
            channel = 40,
            noiseFloorDbm = -93,
            txCcqPercent = 96,
            connectedClientsCount = 15,
            rttAvgMs = 8.0,
            rttJitterMs = 1.0,
            packetLossPercent = 0
        )

        val result = PostChannelChangeVerifier.evaluatePostChangeOutcome(
            before = before,
            afterSample = after,
            rollbackRecord = sampleRollbackRecord()
        )
        assertEquals(PostChangeVerdict.STABLE_ACCEPTABLE, result.verdict)
        assertTrue(result.afterScore!! >= 92)
    }
}
