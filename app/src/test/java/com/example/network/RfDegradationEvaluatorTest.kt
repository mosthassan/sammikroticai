package com.example.network

import com.example.data.network.DeviceVendorProtocol
import com.example.domain.network.DegradationRootCause
import com.example.domain.network.PerDeviceRollingBaseline
import com.example.domain.network.RfDegradationEvaluator
import com.example.domain.network.RfWatchdogTransition
import com.example.domain.network.SafeLinkTelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RfDegradationEvaluatorTest {

    private fun healthyBaseline(deviceId: String = "dev_1"): PerDeviceRollingBaseline {
        var b: PerDeviceRollingBaseline? = null
        val t0 = 1_700_000_000_000L
        repeat(8) { i ->
            val outcome = RfDegradationEvaluator.evaluate(
                sample = SafeLinkTelemetrySample(
                    deviceId = deviceId,
                    deviceName = "PowerBeam M5 الشرق",
                    deviceIp = "10.0.0.101",
                    vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                    channel = 36,
                    noiseFloorDbm = -92,
                    txCcqPercent = 96,
                    avgStationSignalDbm = -62,
                    hwRetriesPercent = 4,
                    connectedClientsCount = 18,
                    rttAvgMs = 8.0,
                    rttJitterMs = 2.0,
                    packetLossPercent = 0,
                    capturedAtEpochMs = t0 + i * 60_000L
                ),
                existingBaseline = b,
                hourOfDayOverride = 20
            )
            b = outcome.updatedBaseline
        }
        return b!!
    }

    @Test
    fun `RF interference triggers alert after 3 consecutive degraded checks and freezes EWMA baseline`() {
        var base = healthyBaseline()
        val initialEwmaNf = base.ewmaNoiseFloorDbm!!
        assertEquals(-92.0, initialEwmaNf, 0.5)

        val tBase = 1_700_001_000_000L
        var lastOutcome = RfDegradationEvaluator.evaluate(
            sample = SafeLinkTelemetrySample(
                deviceId = "dev_1",
                deviceName = "PowerBeam M5 الشرق",
                deviceIp = "10.0.0.101",
                channel = 36,
                noiseFloorDbm = -72, // +20 dB jump
                txCcqPercent = 58,
                avgStationSignalDbm = -64, // good signal
                hwRetriesPercent = 28,
                connectedClientsCount = 21,
                rttAvgMs = 25.0,
                rttJitterMs = 12.0,
                packetLossPercent = 0,
                capturedAtEpochMs = tBase
            ),
            existingBaseline = base,
            hourOfDayOverride = 21
        )
        // Critical (<40) takes 2 checks; verify baseline is FROZEN during degradation
        assertEquals(RfWatchdogTransition.NONE, lastOutcome.transition)
        assertEquals(
            "Baseline Freeze Guard must NOT raise EWMA noise floor while degraded",
            initialEwmaNf,
            lastOutcome.updatedBaseline.ewmaNoiseFloorDbm!!,
            0.001
        )
        base = lastOutcome.updatedBaseline

        // Second check confirms alert (score < 40 critical -> 2 checks)
        lastOutcome = RfDegradationEvaluator.evaluate(
            sample = SafeLinkTelemetrySample(
                deviceId = "dev_1",
                deviceName = "PowerBeam M5 الشرق",
                deviceIp = "10.0.0.101",
                channel = 36,
                noiseFloorDbm = -72,
                txCcqPercent = 58,
                avgStationSignalDbm = -64,
                hwRetriesPercent = 28,
                connectedClientsCount = 21,
                rttAvgMs = 25.0,
                rttJitterMs = 12.0,
                packetLossPercent = 0,
                capturedAtEpochMs = tBase + 60_000L
            ),
            existingBaseline = base,
            hourOfDayOverride = 21
        )
        assertEquals(RfWatchdogTransition.ALERT_DEGRADED, lastOutcome.transition)
        assertEquals(DegradationRootCause.RF_INTERFERENCE, lastOutcome.evaluation.rootCause)
        assertNotNull(lastOutcome.notificationTitle)
        assertNotNull(lastOutcome.notificationBody)
        assertTrue(lastOutcome.notificationTitle!!.contains("PowerBeam M5 الشرق"))
        assertTrue(lastOutcome.notificationBody!!.contains("10.0.0.101"))
        assertTrue(lastOutcome.notificationBody!!.contains("21"))
        assertEquals(1, lastOutcome.updatedBaseline.hourlyDegradationCounts[21])
        // Baseline remains frozen
        assertEquals(initialEwmaNf, lastOutcome.updatedBaseline.ewmaNoiseFloorDbm!!, 0.001)

        // Recovery requires 2 consecutive checks >= 75
        base = lastOutcome.updatedBaseline
        val rec1 = RfDegradationEvaluator.evaluate(
            sample = SafeLinkTelemetrySample(
                deviceId = "dev_1",
                deviceName = "PowerBeam M5 الشرق",
                deviceIp = "10.0.0.101",
                channel = 36,
                noiseFloorDbm = -91,
                txCcqPercent = 95,
                avgStationSignalDbm = -63,
                connectedClientsCount = 21,
                rttAvgMs = 9.0,
                rttJitterMs = 2.0,
                packetLossPercent = 0,
                capturedAtEpochMs = tBase + 120_000L
            ),
            existingBaseline = base,
            hourOfDayOverride = 21
        )
        assertEquals(RfWatchdogTransition.NONE, rec1.transition)
        assertTrue(rec1.updatedBaseline.isCurrentlyDegraded)

        val rec2 = RfDegradationEvaluator.evaluate(
            sample = SafeLinkTelemetrySample(
                deviceId = "dev_1",
                deviceName = "PowerBeam M5 الشرق",
                deviceIp = "10.0.0.101",
                channel = 36,
                noiseFloorDbm = -92,
                txCcqPercent = 96,
                avgStationSignalDbm = -63,
                connectedClientsCount = 21,
                rttAvgMs = 8.0,
                rttJitterMs = 2.0,
                packetLossPercent = 0,
                capturedAtEpochMs = tBase + 180_000L
            ),
            existingBaseline = rec1.updatedBaseline,
            hourOfDayOverride = 21
        )
        assertEquals(RfWatchdogTransition.RECOVERED, rec2.transition)
        assertFalse(rec2.updatedBaseline.isCurrentlyDegraded)
    }

    @Test
    fun `Root cause distinguishes WEAK_SIGNAL_OR_ALIGNMENT and CAPACITY_CONGESTION accurately`() {
        val base = healthyBaseline("dev_align")

        val weakSignalSample = SafeLinkTelemetrySample(
            deviceId = "dev_align",
            deviceName = "Dish Alignment",
            deviceIp = "10.0.0.102",
            channel = 149,
            noiseFloorDbm = -93, // clean noise
            txCcqPercent = 52,
            avgStationSignalDbm = -82, // misaligned dish
            hwRetriesPercent = 25,
            connectedClientsCount = 10,
            rttAvgMs = 15.0,
            rttJitterMs = 4.0,
            packetLossPercent = 0
        )
        val weakOutcome = RfDegradationEvaluator.evaluate(weakSignalSample, base)
        assertTrue(weakOutcome.evaluation.isDegradedSample)
        assertEquals(DegradationRootCause.WEAK_SIGNAL_OR_ALIGNMENT, weakOutcome.evaluation.rootCause)

        val congestionSample = SafeLinkTelemetrySample(
            deviceId = "dev_align",
            deviceName = "Busy Sector",
            deviceIp = "10.0.0.103",
            channel = 40,
            noiseFloorDbm = -92, // clean noise
            txCcqPercent = 66,
            avgStationSignalDbm = -61, // strong signal
            airmaxCapacityPercent = 18,
            connectedClientsCount = 38,
            rttAvgMs = 85.0,
            rttJitterMs = 42.0,
            packetLossPercent = 15
        )
        val congestionOutcome = RfDegradationEvaluator.evaluate(congestionSample, base)
        assertTrue(congestionOutcome.evaluation.isDegradedSample)
        assertEquals(DegradationRootCause.CAPACITY_CONGESTION, congestionOutcome.evaluation.rootCause)
    }

    @Test
    fun `Idle sector guard suppresses false CCQ alarms when 0 clients connected`() {
        var base = healthyBaseline("dev_idle")
        repeat(4) { i ->
            val outcome = RfDegradationEvaluator.evaluate(
                sample = SafeLinkTelemetrySample(
                    deviceId = "dev_idle",
                    deviceName = "Idle Sector",
                    deviceIp = "10.0.0.104",
                    noiseFloorDbm = -89, // slight noise variance, NOT >= -75 & +10 dB
                    txCcqPercent = 12, // naturally low CCQ when 0 clients
                    connectedClientsCount = 0,
                    rttAvgMs = 8.0,
                    packetLossPercent = 0,
                    capturedAtEpochMs = 1_700_005_000_000L + i * 60_000L
                ),
                existingBaseline = base
            )
            assertEquals("Idle sector must NOT trigger false alarm", RfWatchdogTransition.NONE, outcome.transition)
            assertFalse(outcome.evaluation.isDegradedSample)
            base = outcome.updatedBaseline
        }

        // However, severe noise jump (>= +10 dB AND >= -75 dBm) DOES alert even on idle sector
        var alerted = false
        repeat(3) { i ->
            val outcome = RfDegradationEvaluator.evaluate(
                sample = SafeLinkTelemetrySample(
                    deviceId = "dev_idle",
                    deviceName = "Idle Sector",
                    deviceIp = "10.0.0.104",
                    noiseFloorDbm = -70, // +22 dB jump and >= -75
                    txCcqPercent = 10,
                    connectedClientsCount = 0,
                    rttAvgMs = 8.0,
                    packetLossPercent = 0,
                    capturedAtEpochMs = 1_700_006_000_000L + i * 60_000L
                ),
                existingBaseline = base
            )
            if (outcome.transition == RfWatchdogTransition.ALERT_DEGRADED) {
                alerted = true
                assertEquals(DegradationRootCause.RF_INTERFERENCE, outcome.evaluation.rootCause)
            }
            base = outcome.updatedBaseline
        }
        assertTrue("Severe idle-sector noise jump must still trigger RF_INTERFERENCE alert", alerted)
    }

    @Test
    fun `False-alarm guards pause when router CPU above 85 percent or packet loss is 100 percent`() {
        val base = healthyBaseline("dev_guard")

        val cpuHigh = RfDegradationEvaluator.evaluate(
            sample = SafeLinkTelemetrySample(
                deviceId = "dev_guard",
                deviceName = "Guard AP",
                deviceIp = "10.0.0.105",
                noiseFloorDbm = -68,
                txCcqPercent = 40,
                connectedClientsCount = 12
            ),
            existingBaseline = base,
            routerCpuPercent = 91
        )
        assertTrue(cpuHigh.evaluation.isSkippedGuard)
        assertEquals(RfWatchdogTransition.NONE, cpuHigh.transition)
        assertEquals(0, cpuHigh.updatedBaseline.consecutiveDegradedCount)

        val fullOutage = RfDegradationEvaluator.evaluate(
            sample = SafeLinkTelemetrySample(
                deviceId = "dev_guard",
                deviceName = "Guard AP",
                deviceIp = "10.0.0.105",
                packetLossPercent = 100
            ),
            existingBaseline = base,
            routerCpuPercent = 22
        )
        assertTrue(fullOutage.evaluation.isSkippedGuard)
        assertEquals(RfWatchdogTransition.NONE, fullOutage.transition)
        assertNull(fullOutage.evaluation.rootCause)
    }
}
