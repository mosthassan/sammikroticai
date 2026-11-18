package com.example

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.data.notifications.AppNotification
import com.example.data.notifications.LocalNotificationDispatcher
import com.example.data.notifications.NotificationChannels
import com.example.data.notifications.NotificationRepository
import com.example.data.notifications.NotificationType
import kotlinx.coroutines.runBlocking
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
class NotificationSystemUnitTest {

    @Test
    fun appNotification_firestoreAndJsonRoundTrip_preservesAllFields() {
        val original = AppNotification(
            id = "notif_order_101",
            recipientUid = "owner_uid_1",
            senderUid = "pos_uid_9",
            networkId = "owner_uid_1",
            title = "طلب كروت جديد من بقالة النور",
            body = "طلب رقم #ORD-101 بإجمالي 50 كرت",
            type = NotificationType.POS_ORDER.name,
            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
            referenceId = "ORD-101",
            isRead = false,
            createdAtEpochMs = 1_750_000_000_000L
        )

        val firestoreMap = original.toFirestoreMap()
        assertEquals(false, firestoreMap["isRead"])
        assertEquals(NotificationType.POS_ORDER.name, firestoreMap["type"])

        val fromFirestore = AppNotification.fromMap(original.id, firestoreMap)
        assertEquals(original, fromFirestore)
        assertEquals(NotificationChannels.CHANNEL_POS_ORDERS, fromFirestore.resolvedChannelId())

        val fromJson = AppNotification.fromJson(original.toJson())
        assertEquals(original, fromJson)
    }

    @Test
    fun localNotificationDispatcher_createsThreeClassifiedChannels_andBuildsDeepLinkIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        LocalNotificationDispatcher.ensureNotificationChannels(context)

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posChannel = manager.getNotificationChannel(NotificationChannels.CHANNEL_POS_ORDERS)
        val complaintsChannel = manager.getNotificationChannel(NotificationChannels.CHANNEL_COMPLAINTS_SUPPORT)
        val financialChannel = manager.getNotificationChannel(NotificationChannels.CHANNEL_FINANCIAL_ALERTS)

        assertNotNull("pos_orders channel must be created", posChannel)
        assertNotNull("complaints_support channel must be created", complaintsChannel)
        assertNotNull("financial_alerts channel must be created", financialChannel)

        assertEquals(NotificationManager.IMPORTANCE_HIGH, posChannel.importance)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, complaintsChannel.importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, financialChannel.importance)

        val notif = AppNotification(
            id = "dl_1",
            title = "طلب كروت",
            body = "تفاصيل",
            type = NotificationType.POS_ORDER.name,
            deepLinkTarget = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS
        )
        val intent = LocalNotificationDispatcher.buildDeepLinkIntent(context, notif)
        assertEquals(
            NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS,
            intent.getStringExtra(NotificationChannels.EXTRA_DEEP_LINK_TARGET)
        )
        assertEquals(
            "dl_1",
            intent.getStringExtra(NotificationChannels.EXTRA_NOTIFICATION_ID)
        )
    }

    @Test
    fun notificationRepository_sendMarkReadAndMarkAllRead_updatesUnreadCounter() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("sammikrotik_notifications_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()

        val repo = NotificationRepository(context)
        assertEquals(0, repo.unreadCount.value)

        val n1 = AppNotification(
            id = "n_1",
            recipientUid = "",
            title = "طلب كروت جديد",
            body = "50 كرت فئة 100",
            type = NotificationType.POS_ORDER.name
        )
        val n2 = AppNotification(
            id = "n_2",
            recipientUid = "",
            title = "بلاغ وشكوى جديدة",
            body = "كرت غير شغال",
            type = NotificationType.COMPLAINT.name
        )

        repo.sendNotification("", n1, dispatchLocallyIfSelf = false)
        repo.sendNotification("", n2, dispatchLocallyIfSelf = false)
        assertEquals(2, repo.unreadCount.value)
        assertEquals(2, repo.notifications.value.size)

        repo.markAsRead("", "n_1")
        assertEquals(1, repo.unreadCount.value)
        assertTrue(repo.notifications.value.first { it.id == "n_1" }.isRead)
        assertFalse(repo.notifications.value.first { it.id == "n_2" }.isRead)

        repo.markAllAsRead("")
        assertEquals(0, repo.unreadCount.value)
        assertTrue(repo.notifications.value.all { it.isRead })
    }

    @Test
    fun checkLowStockAndNotify_firesBelow15_andDeduplicatesSameDay() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("sammikrotik_notifications_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()

        val repo = NotificationRepository(context)
        val packages = listOf(
            "فئة 100 ريال" to 12,
            "فئة 200 ريال" to 15,
            "فئة 500 ريال" to 40
        )

        val firstRun = repo.checkLowStockAndNotify(
            ownerUid = "",
            networkId = "net_1",
            packagesWithStock = packages,
            threshold = 15
        )
        assertEquals(1, firstRun.size)
        assertEquals("تنبيه انخفاض مخزون الكروت", firstRun.first().title)
        assertTrue(firstRun.first().body.contains("فئة 100 ريال"))
        assertTrue(firstRun.first().body.contains("12"))
        assertEquals(NotificationType.LOW_STOCK.name, firstRun.first().type)

        // Same-day deduplication prevents spamming repeated alerts for the same package
        val secondRun = repo.checkLowStockAndNotify(
            ownerUid = "",
            networkId = "net_1",
            packagesWithStock = packages,
            threshold = 15
        )
        assertEquals(0, secondRun.size)
    }

    @Test
    fun resolvePosNotificationRecipient_routesExclusivelyToAssignedAgentOrOwnerFallback() {
        // 1. Assigned Agent UID takes top priority (exclusive to that agent)
        val toAgentUid = NotificationRepository.resolvePosNotificationRecipient(
            assignedAgentUid = "UID_AGENT_ANIR",
            assignedAgentId = "AGENT_ANIR",
            networkOwnerUid = "UID_OWNER_MAIN"
        )
        assertEquals("UID_AGENT_ANIR", toAgentUid)

        // 2. When UID is unavailable, falls back to assignedAgentId (still exclusive, never broadcast)
        val toAgentId = NotificationRepository.resolvePosNotificationRecipient(
            assignedAgentUid = null,
            assignedAgentId = "AGENT_ANIR",
            networkOwnerUid = "UID_OWNER_MAIN"
        )
        assertEquals("AGENT_ANIR", toAgentId)

        // 3. When POS is not assigned to any agent, routes exclusively to Network Owner
        val toOwner = NotificationRepository.resolvePosNotificationRecipient(
            assignedAgentUid = null,
            assignedAgentId = null,
            networkOwnerUid = "UID_OWNER_MAIN"
        )
        assertEquals("UID_OWNER_MAIN", toOwner)
    }

    @Test
    fun firestoreRules_containsNotificationAndFcmTokenRules() {
        val candidates = listOf(File("firestore.rules"), File("../firestore.rules"))
        val rulesFile = candidates.firstOrNull { it.exists() }
        assertNotNull("firestore.rules must exist", rulesFile)
        val text = rulesFile?.readText().orEmpty()
        assertTrue(text.contains("match /users/{userId}/fcmTokens/{tokenId}"))
        assertTrue(text.contains("match /users/{userId}/notifications/{notificationId}"))
        assertTrue(text.contains("resource.data.get('recipientUid', userId) == request.auth.uid"))
        assertTrue(text.contains("request.resource.data.get('recipientUid', userId) == userId"))
        assertTrue(text.contains("affectedKeys().hasOnly(['isRead'])"))
    }
}

