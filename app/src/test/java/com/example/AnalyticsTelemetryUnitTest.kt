package com.example

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.data.analytics.AnalyticsTracker
import com.example.data.analytics.UserHeartbeatRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class AnalyticsTelemetryUnitTest {

    @Test
    fun sanitizeRouterModel_stripsIpsAndPrivateCharacters() {
        assertEquals("RB1100AHx4", AnalyticsTracker.sanitizeRouterModel("RB1100AHx4"))
        assertEquals("CCR1036-12G-4S", AnalyticsTracker.sanitizeRouterModel("CCR1036-12G-4S 192.168.88.1"))
        assertEquals("UNKNOWN_MODEL", AnalyticsTracker.sanitizeRouterModel("   "))
        assertEquals("UNKNOWN_MODEL", AnalyticsTracker.sanitizeRouterModel(null))
        assertFalse(AnalyticsTracker.sanitizeRouterModel("RB750Gr3 10.0.0.1").contains("10.0.0.1"))
    }

    @Test
    fun quantityBucket_andApproximateQuantity_preservePrivacy() {
        assertEquals("0", AnalyticsTracker.quantityBucket(0))
        assertEquals("1_50", AnalyticsTracker.quantityBucket(25))
        assertEquals("51_200", AnalyticsTracker.quantityBucket(120))
        assertEquals("201_500", AnalyticsTracker.quantityBucket(350))
        assertEquals("501_1000", AnalyticsTracker.quantityBucket(750))
        assertEquals("1000_plus", AnalyticsTracker.quantityBucket(2500))

        assertEquals(0L, AnalyticsTracker.approximateQuantity(0))
        assertEquals(10L, AnalyticsTracker.approximateQuantity(7))
        assertEquals(50L, AnalyticsTracker.approximateQuantity(48))
        assertEquals(250L, AnalyticsTracker.approximateQuantity(237))
    }

    @Test
    fun computePlatformUserStats_accuratelyAggregatesActiveWindowsAndPlans() {
        val now = 1_750_000_000_000L
        val hour = 60L * 60L * 1000L
        val day = 24L * hour

        val records = listOf(
            UserHeartbeatRecord(uid = "u1", lastActiveAt = now - 2 * hour, currentPlan = "PRO"),
            UserHeartbeatRecord(uid = "u2", lastActiveAt = now - 20 * hour, currentPlan = "ENTERPRISE"),
            UserHeartbeatRecord(uid = "u3", lastActiveAt = now - 3 * day, currentPlan = "FREE"),
            UserHeartbeatRecord(uid = "u4", lastActiveAt = now - 6 * day, currentPlan = "pro"),
            UserHeartbeatRecord(uid = "u5", lastActiveAt = now - 15 * day, currentPlan = "FREE"),
            UserHeartbeatRecord(uid = "u6", lastActiveAt = 0L, currentPlan = "")
        )

        val stats = AnalyticsTracker.computePlatformUserStats(records, nowEpochMs = now)
        assertEquals(6, stats.totalAccounts)
        assertEquals(2, stats.activeLast24Hours)
        assertEquals(4, stats.activeLast7Days)
        assertEquals(3, stats.paidSubscribers)
        assertEquals(3, stats.freeSubscribers)
    }

    @Test
    fun analyticsTracker_eventCalls_areSafeWithoutFirebaseInit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        AnalyticsTracker.logAppOpened(context)
        AnalyticsTracker.logRouterConnected(context, "RB1100AHx4")
        AnalyticsTracker.logVouchersGenerated(context, 100)
        AnalyticsTracker.logWifiSpectrumScanned(context)
        AnalyticsTracker.logAiCopilotUsed(context)
        AnalyticsTracker.logPosVoucherTransferred(context, 50)
        assertTrue(AnalyticsTracker.resolveDeviceModel().isNotBlank())
    }

    @Test
    fun privacyDocsAndFirestoreRules_containRequiredTelemetryAndHeartbeatUpdates() {
        val rulesFile = listOf(File("firestore.rules"), File("../firestore.rules")).firstOrNull { it.exists() }
        assertNotNull("firestore.rules must exist", rulesFile)
        val rulesText = rulesFile?.readText().orEmpty()
        assertTrue(rulesText.contains("match /users/{userId}"))

        val privacyFile = listOf(File("PRIVACY.md"), File("../PRIVACY.md")).firstOrNull { it.exists() }
        assertNotNull("PRIVACY.md must exist", privacyFile)
        val privacyText = privacyFile?.readText().orEmpty()
        assertTrue(privacyText.contains("Firebase Analytics"))
        assertTrue(privacyText.contains("lastActiveAt"))

        val dataSafetyFile = listOf(File("docs/data-safety.md"), File("../docs/data-safety.md")).firstOrNull { it.exists() }
        assertNotNull("docs/data-safety.md must exist", dataSafetyFile)
        val dataSafetyText = dataSafetyFile?.readText().orEmpty()
        assertTrue(dataSafetyText.contains("Firebase Analytics"))
        assertTrue(dataSafetyText.contains("lastActiveAt"))
    }
}
