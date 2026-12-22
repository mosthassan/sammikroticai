package com.example.data.notifications

import androidx.annotation.Keep
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import org.json.JSONObject
import java.util.UUID

object NotificationChannels {
    const val CHANNEL_POS_ORDERS = "pos_orders"
    const val CHANNEL_COMPLAINTS_SUPPORT = "complaints_support"
    const val CHANNEL_FINANCIAL_ALERTS = "financial_alerts"
    const val CHANNEL_NETWORK_OUTAGES = "network_outages"

    const val EXTRA_DEEP_LINK_TARGET = "extra_deep_link_target"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    const val EXTRA_REFERENCE_ID = "extra_reference_id"

    const val DEEP_LINK_POS_INBOX_ORDERS = "pos_inbox_orders"
    const val DEEP_LINK_POS_INBOX_TICKETS = "pos_inbox_tickets"
    const val DEEP_LINK_CARDS_STOCK = "cards_stock"
    const val DEEP_LINK_SUBSCRIPTION = "subscription"
    const val DEEP_LINK_NOTIFICATIONS = "notifications"
    const val DEEP_LINK_DEVICE_MONITOR = "device_monitor"
    const val DEEP_LINK_SPECTRUM_DEVICE = "spectrum_device"
    const val DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS = "admin_subscription_requests"
}

enum class NotificationType(
    val channelId: String,
    val labelAr: String,
    val defaultDeepLink: String
) {
    POS_ORDER(
        channelId = NotificationChannels.CHANNEL_POS_ORDERS,
        labelAr = "طلب كروت جديد",
        defaultDeepLink = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS
    ),
    COMPLAINT(
        channelId = NotificationChannels.CHANNEL_COMPLAINTS_SUPPORT,
        labelAr = "شكوى ودعم فني",
        defaultDeepLink = NotificationChannels.DEEP_LINK_POS_INBOX_TICKETS
    ),
    VOUCHER_APPROVED(
        channelId = NotificationChannels.CHANNEL_POS_ORDERS,
        labelAr = "اعتماد وإيداع كروت",
        defaultDeepLink = NotificationChannels.DEEP_LINK_POS_INBOX_ORDERS
    ),
    SUBSCRIPTION_ALERT(
        channelId = NotificationChannels.CHANNEL_FINANCIAL_ALERTS,
        labelAr = "تنبيه اشتراك",
        defaultDeepLink = NotificationChannels.DEEP_LINK_SUBSCRIPTION
    ),
    LOW_STOCK(
        channelId = NotificationChannels.CHANNEL_FINANCIAL_ALERTS,
        labelAr = "انخفاض مخزون الكروت",
        defaultDeepLink = NotificationChannels.DEEP_LINK_CARDS_STOCK
    ),
    FINANCIAL_ALERT(
        channelId = NotificationChannels.CHANNEL_FINANCIAL_ALERTS,
        labelAr = "تنبيه مالي",
        defaultDeepLink = NotificationChannels.DEEP_LINK_NOTIFICATIONS
    ),
    DEVICE_OUTAGE(
        channelId = NotificationChannels.CHANNEL_NETWORK_OUTAGES,
        labelAr = "انقطاع جهاز شبكة",
        defaultDeepLink = NotificationChannels.DEEP_LINK_DEVICE_MONITOR
    ),
    DEVICE_RECOVERY(
        channelId = NotificationChannels.CHANNEL_NETWORK_OUTAGES,
        labelAr = "عودة جهاز شبكة للعمل",
        defaultDeepLink = NotificationChannels.DEEP_LINK_DEVICE_MONITOR
    ),
    DEVICE_RF_DEGRADATION(
        channelId = NotificationChannels.CHANNEL_NETWORK_OUTAGES,
        labelAr = "تشويش وتدهور رابط لاسلكي",
        defaultDeepLink = NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE
    ),
    DEVICE_RF_RECOVERED(
        channelId = NotificationChannels.CHANNEL_NETWORK_OUTAGES,
        labelAr = "استقرار رابط لاسلكي",
        defaultDeepLink = NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE
    );

    companion object {
        fun fromRaw(raw: String?): NotificationType {
            if (raw.isNullOrBlank()) return FINANCIAL_ALERT
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                ?: FINANCIAL_ALERT
        }
    }
}

@Keep
@IgnoreExtraProperties
data class AppNotification(
    val id: String = UUID.randomUUID().toString(),
    val recipientUid: String = "",
    val senderUid: String = "",
    val networkId: String = "",
    val title: String = "",
    val body: String = "",
    val type: String = NotificationType.FINANCIAL_ALERT.name,
    val deepLinkTarget: String = NotificationChannels.DEEP_LINK_NOTIFICATIONS,
    val referenceId: String = "",
    @get:PropertyName("isRead")
    @PropertyName("isRead")
    val isRead: Boolean = false,
    val createdAtEpochMs: Long = System.currentTimeMillis()
) {
    fun notificationType(): NotificationType = NotificationType.fromRaw(type)

    fun resolvedChannelId(): String = notificationType().channelId

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "recipientUid" to recipientUid,
        "senderUid" to senderUid,
        "networkId" to networkId,
        "title" to title,
        "body" to body,
        "type" to type,
        "deepLinkTarget" to deepLinkTarget,
        "referenceId" to referenceId,
        "isRead" to isRead,
        "createdAtEpochMs" to createdAtEpochMs
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("recipientUid", recipientUid)
        put("senderUid", senderUid)
        put("networkId", networkId)
        put("title", title)
        put("body", body)
        put("type", type)
        put("deepLinkTarget", deepLinkTarget)
        put("referenceId", referenceId)
        put("isRead", isRead)
        put("createdAtEpochMs", createdAtEpochMs)
    }

    companion object {
        fun fromMap(docId: String, data: Map<String, Any?>): AppNotification {
            val rawType = data["type"]?.toString()
            val resolvedType = NotificationType.fromRaw(rawType)
            return AppNotification(
                id = docId.ifBlank { data["id"]?.toString().orEmpty().ifBlank { UUID.randomUUID().toString() } },
                recipientUid = data["recipientUid"]?.toString().orEmpty(),
                senderUid = data["senderUid"]?.toString().orEmpty(),
                networkId = data["networkId"]?.toString().orEmpty(),
                title = data["title"]?.toString().orEmpty(),
                body = data["body"]?.toString().orEmpty(),
                type = resolvedType.name,
                deepLinkTarget = data["deepLinkTarget"]?.toString().orEmpty().ifBlank { resolvedType.defaultDeepLink },
                referenceId = data["referenceId"]?.toString().orEmpty(),
                isRead = (data["isRead"] as? Boolean) ?: false,
                createdAtEpochMs = (data["createdAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
            )
        }

        fun fromJson(obj: JSONObject?): AppNotification? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            if (id.isBlank() || title.isBlank()) return null
            val resolvedType = NotificationType.fromRaw(obj.optString("type", ""))
            return AppNotification(
                id = id,
                recipientUid = obj.optString("recipientUid", ""),
                senderUid = obj.optString("senderUid", ""),
                networkId = obj.optString("networkId", ""),
                title = title,
                body = obj.optString("body", ""),
                type = resolvedType.name,
                deepLinkTarget = obj.optString("deepLinkTarget", "").ifBlank { resolvedType.defaultDeepLink },
                referenceId = obj.optString("referenceId", ""),
                isRead = obj.optBoolean("isRead", false),
                createdAtEpochMs = obj.optLong("createdAtEpochMs", System.currentTimeMillis())
            )
        }
    }
}
