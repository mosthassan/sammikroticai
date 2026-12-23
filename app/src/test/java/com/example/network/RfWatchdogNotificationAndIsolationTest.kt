package com.example.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.TenantIsolationManager
import com.example.data.local.AppDatabase
import com.example.data.notifications.AppNotification
import com.example.data.notifications.LocalNotificationDispatcher
import com.example.data.notifications.NotificationChannels
import com.example.data.notifications.NotificationRepository
import com.example.data.notifications.NotificationType
import com.example.domain.network.RfDegradationWatchdog
import com.example.domain.network.RfLinkBaselineStore
import com.example.domain.network.RfWatchdogTransition
import com.example.domain.network.SafeLinkTelemetrySample
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class RfWatchdogNotificationAndIsolationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RfDegradationWatchdog.resetForTenantSwitch(context)
        NotificationRepository(context).clearLocalCacheAndStop()
    }

    @Test
    fun `RF degradation dispatches on CHANNEL_NETWORK_OUTAGES with DEEP_LINK_SPECTRUM_DEVICE and referenceId`() = runTest {
        val notifRepo = NotificationRepository(context)
        val t0 = 1_700_010_000_000L

        // Establish healthy baseline
        repeat(6) { idx ->
            RfDegradationWatchdog.processSample(
                context = context,
                sample = SafeLinkTelemetrySample(
                    deviceId = "dev_east_pb5",
                    deviceName = "PowerBeam M5 البرج الشرقي",
                    deviceIp = "10.0.0.101",
                    channel = 36,
                    noiseFloorDbm = -90,
                    txCcqPercent = 96,
                    avgStationSignalDbm = -63,
                    connectedClientsCount = 21,
                    rttAvgMs = 9.0,
                    rttJitterMs = 2.0,
                    packetLossPercent = 0,
                    capturedAtEpochMs = t0 + idx * 60_000L
                ),
                routerCpuPercent = 25,
                hourOfDayOverride = 21,
                notificationRepository = notifRepo
            )
        }

        // Inject severe interference twice (< 40 critical -> triggers on 2nd consecutive check)
        var lastTransition = RfWatchdogTransition.NONE
        repeat(2) { idx ->
            val out = RfDegradationWatchdog.processSample(
                context = context,
                sample = SafeLinkTelemetrySample(
                    deviceId = "dev_east_pb5",
                    deviceName = "PowerBeam M5 البرج الشرقي",
                    deviceIp = "10.0.0.101",
                    channel = 36,
                    noiseFloorDbm = -72,
                    txCcqPercent = 58,
                    avgStationSignalDbm = -64,
                    hwRetriesPercent = 28,
                    connectedClientsCount = 21,
                    rttAvgMs = 24.0,
                    rttJitterMs = 10.0,
                    packetLossPercent = 0,
                    capturedAtEpochMs = t0 + (10 + idx) * 60_000L
                ),
                routerCpuPercent = 25,
                hourOfDayOverride = 21,
                notificationRepository = notifRepo
            )
            lastTransition = out.transition
        }

        assertEquals(RfWatchdogTransition.ALERT_DEGRADED, lastTransition)
        val alerts = notifRepo.notifications.value
        assertEquals(1, alerts.size)
        val alert = alerts.first()
        assertEquals(NotificationType.DEVICE_RF_DEGRADATION.name, alert.type)
        assertEquals(NotificationChannels.CHANNEL_NETWORK_OUTAGES, alert.resolvedChannelId())
        assertEquals(NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE, alert.deepLinkTarget)
        assertEquals("dev_east_pb5", alert.referenceId)
        assertTrue(alert.title.contains("PowerBeam M5 البرج الشرقي"))
        assertTrue(alert.body.contains("10.0.0.101"))
        assertTrue(alert.body.contains("21"))

        val deepLinkIntent = LocalNotificationDispatcher.buildDeepLinkIntent(context, alert)
        assertEquals(
            NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE,
            deepLinkIntent.getStringExtra(NotificationChannels.EXTRA_DEEP_LINK_TARGET)
        )
        assertEquals(
            "dev_east_pb5",
            deepLinkIntent.getStringExtra(NotificationChannels.EXTRA_REFERENCE_ID)
        )
    }

    @Test
    fun `TenantIsolationManager wipes RF baselines and rf watchdog prefs on tenant switch`() = runTest {
        val db = AppDatabase.getInstance(context)
        val notifRepo = NotificationRepository(context)

        RfDegradationWatchdog.setRfMonitoringEnabled(context, false)
        RfDegradationWatchdog.processSample(
            context = context,
            sample = SafeLinkTelemetrySample(
                deviceId = "dev_tenant_a",
                deviceName = "Tenant A Sector",
                deviceIp = "10.10.1.50",
                noiseFloorDbm = -91,
                txCcqPercent = 95,
                connectedClientsCount = 12
            ),
            notificationRepository = notifRepo
        )
        assertTrue(File(context.filesDir, RfLinkBaselineStore.FILE_NAME).exists())
        assertFalse(RfDegradationWatchdog.rfMonitoringEnabled.value)

        TenantIsolationManager.wipeLocalTenantWorkspace(
            context = context,
            db = db,
            notificationRepository = notifRepo,
            clearActiveBinding = true
        )

        assertFalse(
            "rf_link_baselines.json must be deleted on tenant wipe",
            File(context.filesDir, RfLinkBaselineStore.FILE_NAME).exists()
        )
        assertNull(RfDegradationWatchdog.getBaseline(context, "dev_tenant_a"))
        assertTrue(RfDegradationWatchdog.deviceStatuses.value.isEmpty())
        assertTrue(RfDegradationWatchdog.rfMonitoringEnabled.value)

        // Verify AppNotification serialization round-trip preserves new RF types
        val sampleNotif = AppNotification(
            title = "اختبار",
            body = "اختبار تشويش",
            type = NotificationType.DEVICE_RF_RECOVERED.name,
            deepLinkTarget = NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE,
            referenceId = "dev_x"
        )
        val roundTripped = AppNotification.fromJson(sampleNotif.toJson())!!
        assertEquals(NotificationType.DEVICE_RF_RECOVERED, roundTripped.notificationType())
        assertEquals(NotificationChannels.CHANNEL_NETWORK_OUTAGES, roundTripped.resolvedChannelId())
        assertEquals("dev_x", roundTripped.referenceId)
    }

    @Test
    fun `recordAndDispatchIncomingPush deduplicates same cloud notificationId across FCM and Firestore`() = runTest {
        val repo1 = NotificationRepository(context)
        val repo2 = NotificationRepository(context)
        val cloudNotif = AppNotification(
            id = "cloud_rf_rtr1_wlan1_1700010000000",
            recipientUid = "owner_1",
            senderUid = "cloud_watchdog",
            title = "تشويش حاد على البرج الرئيسي",
            body = "انخفضت جودة الرابط إلى 45/100",
            type = NotificationType.DEVICE_RF_DEGRADATION.name,
            deepLinkTarget = NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE,
            referenceId = "rtr1_wlan1"
        )

        repo1.recordAndDispatchIncomingPush(cloudNotif)
        // Second call (e.g. concurrent Firestore SnapshotListener or duplicate FCM delivery) must NOT duplicate cache entry
        repo2.recordAndDispatchIncomingPush(cloudNotif)

        val cached = repo1.notifications.value.filter { it.id == cloudNotif.id }
        assertEquals("Expected single cached notification entry for shared notificationId", 1, cached.size)
        val dispatched = context
            .getSharedPreferences("sammikrotik_notifications_prefs", Context.MODE_PRIVATE)
            .getStringSet("dispatched_tray_ids", emptySet())
            .orEmpty()
        assertTrue("Expected cloud notificationId in dispatched_tray_ids", cloudNotif.id in dispatched)
    }
}

