package com.example

import com.example.data.network.RouterTelemetry
import com.example.ui.components.safeProgressRatio
import com.example.ui.components.toSafeProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeProgressUtilsTest {

    @Test
    fun routerTelemetryMemoryUsageRatioNeverReturnsNaNOrOutOfRange() {
        val defaultDisconnected = RouterTelemetry()
        assertEquals(0f, defaultDisconnected.memoryUsageRatio, 0f)
        assertTrue(defaultDisconnected.memoryUsageRatio.isFinite())

        val zeroTotal = RouterTelemetry(memoryUsedMb = 0f, memoryTotalMb = 0f)
        assertEquals(0f, zeroTotal.memoryUsageRatio, 0f)

        val negativeTotal = RouterTelemetry(memoryUsedMb = 64f, memoryTotalMb = -10f)
        assertEquals(0f, negativeTotal.memoryUsageRatio, 0f)

        val nanValues = RouterTelemetry(memoryUsedMb = Float.NaN, memoryTotalMb = Float.NaN)
        assertEquals(0f, nanValues.memoryUsageRatio, 0f)

        val infValues = RouterTelemetry(memoryUsedMb = Float.POSITIVE_INFINITY, memoryTotalMb = 512f)
        assertEquals(0f, infValues.memoryUsageRatio, 0f)

        val negativeUsed = RouterTelemetry(memoryUsedMb = -5f, memoryTotalMb = 512f)
        assertEquals(0f, negativeUsed.memoryUsageRatio, 0f)

        val overTotal = RouterTelemetry(memoryUsedMb = 1024f, memoryTotalMb = 512f)
        assertEquals(1f, overTotal.memoryUsageRatio, 0f)

        val normal = RouterTelemetry(memoryUsedMb = 256f, memoryTotalMb = 1024f)
        assertEquals(0.25f, normal.memoryUsageRatio, 0.0001f)
    }

    @Test
    fun toSafeProgressConvertsNonFiniteValuesToZeroAndClamps() {
        assertEquals(0f, Float.NaN.toSafeProgress(), 0f)
        assertEquals(0f, Float.POSITIVE_INFINITY.toSafeProgress(), 0f)
        assertEquals(0f, Float.NEGATIVE_INFINITY.toSafeProgress(), 0f)
        assertEquals(0f, (-0.5f).toSafeProgress(), 0f)
        assertEquals(1f, 1.5f.toSafeProgress(), 0f)
        assertEquals(0.42f, 0.42f.toSafeProgress(), 0.0001f)
    }

    @Test
    fun safeProgressRatioGuardsZeroAndInvalidDenominators() {
        assertEquals(0f, safeProgressRatio(0, 0), 0f)
        assertEquals(0f, safeProgressRatio(10, 0), 0f)
        assertEquals(0f, safeProgressRatio(10, -5), 0f)
        assertEquals(0f, safeProgressRatio(-2, 10), 0f)
        assertEquals(1f, safeProgressRatio(15, 10), 0f)
        assertEquals(0.5f, safeProgressRatio(5, 10), 0.0001f)
        assertEquals(0f, safeProgressRatio(Float.NaN, 100f), 0f)
        assertEquals(0f, safeProgressRatio(50f, Float.NaN), 0f)
    }
}
