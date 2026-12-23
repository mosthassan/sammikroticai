package com.example.data.notifications

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Firebase Cloud Messaging service for SamMikrotik:
 * - Persists refreshed FCM tokens under `users/{uid}/fcmTokens`
 * - Ensures classified notification channels (`pos_orders`, `complaints_support`, `financial_alerts`)
 * - Dispatches incoming remote notifications with Deep Linking support
 */
class SamMikrotikMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        LocalNotificationDispatcher.ensureNotificationChannels(applicationContext)
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "FCM token refreshed")
        val repo = NotificationRepository(applicationContext)
        repo.cachePendingFcmToken(token)
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        if (!uid.isNullOrBlank()) {
            serviceScope.launch {
                repo.saveFcmToken(uid, token)
            }
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val data = remoteMessage.data
        val notifType = NotificationType.fromRaw(data["type"])
        val title = data["title"]?.takeIf { it.isNotBlank() }
            ?: remoteMessage.notification?.title?.takeIf { it.isNotBlank() }
            ?: notifType.labelAr
        val body = data["body"]?.takeIf { it.isNotBlank() }
            ?: remoteMessage.notification?.body?.takeIf { it.isNotBlank() }
            ?: "لديك إشعار جديد في SamMikrotik"
        val deepLink = data["deepLinkTarget"]?.takeIf { it.isNotBlank() }
            ?: notifType.defaultDeepLink
        val referenceId = data["referenceId"].orEmpty()
        val notificationId = data["notificationId"]?.takeIf { it.isNotBlank() }
            ?: remoteMessage.messageId
            ?: java.util.UUID.randomUUID().toString()

        val appNotification = AppNotification(
            id = notificationId,
            recipientUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty(),
            senderUid = data["senderUid"].orEmpty(),
            networkId = data["networkId"].orEmpty(),
            title = title,
            body = body,
            type = notifType.name,
            deepLinkTarget = deepLink,
            referenceId = referenceId,
            isRead = false,
            createdAtEpochMs = System.currentTimeMillis()
        )

        NotificationRepository(applicationContext).recordAndDispatchIncomingPush(appNotification)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SamMikrotikFCM"
    }
}
