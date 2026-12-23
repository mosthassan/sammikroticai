package com.example.data.notifications

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Unified Notification Repository supporting:
 * 1. Firestore real-time SnapshotListener on `users/{uid}/notifications`
 * 2. Instant System Tray dispatch for newly arriving unread notifications (no Cloud Functions required)
 * 3. FCM Token persistence under `users/{uid}/fcmTokens`
 * 4. Offline-first local cache + low-stock smart alerting (< 15 cards threshold)
 */
class NotificationRepository(private val context: Context) {

    companion object {
        private const val TAG = "NotificationRepository"
        private const val PREFS_NAME = "sammikrotik_notifications_prefs"
        private const val KEY_LOCAL_NOTIFICATIONS = "cached_notifications_json"
        private const val KEY_DISPATCHED_IDS = "dispatched_tray_ids"
        private const val KEY_PENDING_FCM_TOKEN = "pending_fcm_token"
        private const val KEY_LOW_STOCK_SENT_PREFIX = "low_stock_alert_"
        const val DEFAULT_LOW_STOCK_THRESHOLD = 15
        private val trayDispatchLock = Any()

        /**
         * Strictly resolves the exclusive recipient UID for POS orders and complaints:
         * - If the POS merchant is assigned to a specific field agent (`assignedAgentUid` / `assignedAgentId`),
         *   routes exclusively to that agent.
         * - Otherwise routes exclusively to the Network Owner (`networkOwnerUid`).
         * Never broadcasts to all network members.
         */
        fun resolvePosNotificationRecipient(
            assignedAgentUid: String?,
            assignedAgentId: String?,
            networkOwnerUid: String
        ): String {
            return assignedAgentUid?.trim()?.takeIf { it.isNotBlank() }
                ?: assignedAgentId?.trim()?.takeIf { it.isNotBlank() }
                ?: networkOwnerUid.trim()
        }
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _notifications = MutableStateFlow<List<AppNotification>>(loadCachedNotifications())
    val notifications: StateFlow<List<AppNotification>> = _notifications.asStateFlow()

    private val _unreadCount = MutableStateFlow(_notifications.value.count { !it.isRead })
    val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

    private var listenerRegistration: ListenerRegistration? = null
    private var activeListeningUid: String? = null
    private var initialSnapshotProcessed = false

    private val firestore: FirebaseFirestore?
        get() = try {
            com.example.core.firebase.FirebaseInitializer.ensureInitialized(appContext)
            if (FirebaseApp.getApps(appContext).isNotEmpty()) {
                val dbIdRes = appContext.resources.getIdentifier(
                    "firestore_database_id",
                    "string",
                    appContext.packageName
                )
                val dbId = if (dbIdRes != 0) runCatching { appContext.getString(dbIdRes) }.getOrNull() else null
                if (!dbId.isNullOrBlank() && dbId != "(default)") {
                    FirebaseFirestore.getInstance(FirebaseApp.getInstance(), dbId)
                } else {
                    FirebaseFirestore.getInstance()
                }
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Firestore unavailable: ${e.message}")
            null
        }

    private val prefsChangeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == KEY_LOCAL_NOTIFICATIONS) {
            val reloaded = loadCachedNotifications()
            _notifications.value = reloaded
            _unreadCount.value = reloaded.count { !it.isRead }
        }
    }

    init {
        LocalNotificationDispatcher.ensureNotificationChannels(appContext)
        prefs.registerOnSharedPreferenceChangeListener(prefsChangeListener)
    }

    private fun loadCachedNotifications(): List<AppNotification> {
        return try {
            val raw = prefs.getString(KEY_LOCAL_NOTIFICATIONS, null) ?: return emptyList()
            val array = JSONArray(raw)
            val list = mutableListOf<AppNotification>()
            for (i in 0 until array.length()) {
                AppNotification.fromJson(array.optJSONObject(i))?.let { list.add(it) }
            }
            list.sortedByDescending { it.createdAtEpochMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveCachedNotifications(list: List<AppNotification>) {
        val sorted = list.sortedByDescending { it.createdAtEpochMs }.take(150)
        val array = JSONArray()
        sorted.forEach { array.put(it.toJson()) }
        prefs.edit().putString(KEY_LOCAL_NOTIFICATIONS, array.toString()).apply()
        _notifications.value = sorted
        _unreadCount.value = sorted.count { !it.isRead }
    }

    /**
     * Stops the active Firestore notification listener and wipes all cached local notifications
     * so a subsequent tenant account never sees notifications from the previous user.
     */
    fun clearLocalCacheAndStop() {
        runCatching {
            listenerRegistration?.remove()
            listenerRegistration = null
            activeListeningUid = null
            initialSnapshotProcessed = false
        }
        runCatching { prefs.edit().clear().commit() }
        _notifications.value = emptyList()
        _unreadCount.value = 0
    }

    private fun getDispatchedIds(): MutableSet<String> {
        return prefs.getStringSet(KEY_DISPATCHED_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
    }

    private fun markDispatchedToTrayLocked(id: String) {
        val current = getDispatchedIds()
        current.add(id)
        val trimmed = if (current.size > 300) current.toList().takeLast(200).toSet() else current
        prefs.edit().putStringSet(KEY_DISPATCHED_IDS, trimmed).commit()
    }

    private fun dispatchIfNewUnread(notification: AppNotification) {
        if (notification.isRead) return
        val shouldShow = synchronized(trayDispatchLock) {
            val dispatched = getDispatchedIds()
            if (notification.id in dispatched) {
                false
            } else {
                markDispatchedToTrayLocked(notification.id)
                true
            }
        }
        if (shouldShow) {
            LocalNotificationDispatcher.showNotification(appContext, notification)
        }
    }

    /**
     * Records an incoming FCM push notification into local cache (if absent) and dispatches it
     * through the shared `dispatched_tray_ids` deduplication lock so a foreground Firestore
     * SnapshotListener observing the same `notification.id` never emits a duplicate system tray alert.
     */
    fun recordAndDispatchIncomingPush(notification: AppNotification) {
        val normalized = notification.copy(
            id = notification.id.ifBlank { UUID.randomUUID().toString() },
            createdAtEpochMs = if (notification.createdAtEpochMs > 0L) {
                notification.createdAtEpochMs
            } else {
                System.currentTimeMillis()
            }
        )
        val existing = loadCachedNotifications()
        if (existing.none { it.id == normalized.id }) {
            saveCachedNotifications(listOf(normalized) + existing)
        }
        dispatchIfNewUnread(normalized)
    }

    fun cachePendingFcmToken(token: String) {
        if (token.isNotBlank()) {
            prefs.edit().putString(KEY_PENDING_FCM_TOKEN, token.trim()).apply()
        }
    }

    suspend fun saveFcmToken(uid: String, token: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanUid = uid.trim()
        val cleanToken = token.trim()
        if (cleanUid.isBlank() || cleanToken.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("UID or FCM token is blank"))
        }
        cachePendingFcmToken(cleanToken)
        val db = firestore ?: return@withContext Result.success(Unit)
        return@withContext try {
            val tokenDocId = cleanToken.hashCode().toUInt().toString(16)
            val payload = mapOf(
                "token" to cleanToken,
                "platform" to "ANDROID",
                "updatedAtEpochMs" to System.currentTimeMillis()
            )
            db.collection("users")
                .document(cleanUid)
                .collection("fcmTokens")
                .document(tokenDocId)
                .set(payload, SetOptions.merge())
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "saveFcmToken failed: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun syncCurrentFcmToken(uid: String) {
        if (uid.isBlank()) return
        val pending = prefs.getString(KEY_PENDING_FCM_TOKEN, null)
        if (!pending.isNullOrBlank()) {
            saveFcmToken(uid, pending)
        }
        runCatching {
            val token = FirebaseMessaging.getInstance().token.await()
            if (!token.isNullOrBlank()) {
                saveFcmToken(uid, token)
            }
        }.onFailure {
            Log.d(TAG, "FCM token fetch skipped/unavailable: ${it.message}")
        }
    }

    /**
     * Attaches a real-time Firestore SnapshotListener to `users/{uid}/notifications`.
     * Immediately triggers a System Tray notification whenever a new unread notification arrives.
     */
    fun startRealtimeListener(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isBlank()) return
        if (activeListeningUid == cleanUid && listenerRegistration != null) return

        stopRealtimeListener()
        activeListeningUid = cleanUid
        initialSnapshotProcessed = false

        val db = firestore ?: return
        try {
            listenerRegistration = db.collection("users")
                .document(cleanUid)
                .collection("notifications")
                .orderBy("createdAtEpochMs", Query.Direction.DESCENDING)
                .limit(100)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "Notification SnapshotListener error: ${error.message}")
                        return@addSnapshotListener
                    }
                    if (snapshot == null) return@addSnapshotListener

                    val remoteItems = snapshot.documents.map { doc ->
                        AppNotification.fromMap(doc.id, doc.data.orEmpty())
                    }

                    // Merge remote with any local-only notifications
                    val mergedById = _notifications.value.associateBy { it.id }.toMutableMap()
                    remoteItems.forEach { item ->
                        mergedById[item.id] = item
                    }
                    saveCachedNotifications(mergedById.values.toList())

                    // Dispatch system tray alert for any newly added unread notification
                    if (initialSnapshotProcessed) {
                        snapshot.documentChanges.forEach { change ->
                            if (change.type == com.google.firebase.firestore.DocumentChange.Type.ADDED) {
                                val notif = AppNotification.fromMap(change.document.id, change.document.data)
                                dispatchIfNewUnread(notif)
                            }
                        }
                    } else {
                        initialSnapshotProcessed = true
                        remoteItems.filter { !it.isRead }.take(3).forEach { notif ->
                            dispatchIfNewUnread(notif)
                        }
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "Failed attaching notification listener: ${e.message}")
        }
    }

    fun stopRealtimeListener() {
        runCatching { listenerRegistration?.remove() }
        listenerRegistration = null
        activeListeningUid = null
        initialSnapshotProcessed = false
    }

    /**
     * Sends a notification to [targetUid]'s Firestore `users/{targetUid}/notifications` collection.
     * Also updates local store and dispatches system tray if targeting the current user or local-only.
     */
    suspend fun sendNotification(
        targetUid: String,
        notification: AppNotification,
        dispatchLocallyIfSelf: Boolean = true
    ): Result<AppNotification> = withContext(Dispatchers.IO) {
        val cleanTarget = targetUid.trim()
        val normalized = notification.copy(
            id = notification.id.ifBlank { UUID.randomUUID().toString() },
            recipientUid = cleanTarget.ifBlank { notification.recipientUid },
            isRead = false,
            createdAtEpochMs = if (notification.createdAtEpochMs > 0L) notification.createdAtEpochMs else System.currentTimeMillis()
        )

        val isSelfOrLocalOnly = cleanTarget.isBlank() ||
            (activeListeningUid != null && cleanTarget == activeListeningUid) ||
            (activeListeningUid == null && dispatchLocallyIfSelf && (normalized.senderUid.isBlank() || normalized.senderUid == cleanTarget))
        if (isSelfOrLocalOnly) {
            val updated = listOf(normalized) + _notifications.value.filterNot { it.id == normalized.id }
            saveCachedNotifications(updated)
            if (dispatchLocallyIfSelf) {
                dispatchIfNewUnread(normalized)
            }
        }

        val db = firestore
        if (db == null || cleanTarget.isBlank()) {
            return@withContext Result.success(normalized)
        }

        return@withContext try {
            db.collection("users")
                .document(cleanTarget)
                .collection("notifications")
                .document(normalized.id)
                .set(normalized.toFirestoreMap())
                .await()
            Result.success(normalized)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sendNotification Firestore write warning: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun markAsRead(uid: String, notificationId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (notificationId.isBlank()) return@withContext Result.success(Unit)
        val updated = _notifications.value.map { n ->
            if (n.id == notificationId) n.copy(isRead = true) else n
        }
        saveCachedNotifications(updated)

        val db = firestore
        val cleanUid = uid.trim()
        if (db == null || cleanUid.isBlank()) return@withContext Result.success(Unit)

        return@withContext try {
            db.collection("users")
                .document(cleanUid)
                .collection("notifications")
                .document(notificationId)
                .update("isRead", true)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "markAsRead Firestore update warning: ${e.message}")
            Result.failure(e)
        }
    }

    suspend fun markAllAsRead(uid: String): Result<Unit> = withContext(Dispatchers.IO) {
        val unreadNotifications = _notifications.value.filter { !it.isRead }
        if (unreadNotifications.isEmpty()) return@withContext Result.success(Unit)

        val updated = _notifications.value.map { it.copy(isRead = true) }
        saveCachedNotifications(updated)

        val db = firestore
        val cleanUid = uid.trim()
        if (db == null || cleanUid.isBlank()) return@withContext Result.success(Unit)

        // Exclude local-only alerts that were never written to Firestore
        val cloudUnreadIds = unreadNotifications
            .filter { notif ->
                notif.id.isNotBlank() &&
                    notif.recipientUid.isNotBlank() &&
                    !notif.id.startsWith("local_") &&
                    !notif.id.startsWith("outage_") &&
                    !notif.id.startsWith("low_stock_") &&
                    !notif.id.startsWith("watchdog_") &&
                    !notif.id.startsWith("rf_watchdog_") &&
                    !notif.id.startsWith("net_")
            }
            .map { it.id }
            .distinct()
        if (cloudUnreadIds.isEmpty()) return@withContext Result.success(Unit)

        return@withContext try {
            cloudUnreadIds.chunked(400).forEach { chunk ->
                try {
                    val batch = db.batch()
                    chunk.forEach { id ->
                        val ref = db.collection("users")
                            .document(cleanUid)
                            .collection("notifications")
                            .document(id)
                        batch.update(ref, "isRead", true)
                    }
                    batch.commit().await()
                } catch (batchErr: com.google.firebase.firestore.FirebaseFirestoreException) {
                    if (batchErr.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND) {
                        // One or more cached IDs do not exist in Firestore; update existing docs individually
                        chunk.forEach { id ->
                            runCatching {
                                db.collection("users")
                                    .document(cleanUid)
                                    .collection("notifications")
                                    .document(id)
                                    .update("isRead", true)
                                    .await()
                            }
                        }
                    } else {
                        throw batchErr
                    }
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "markAllAsRead Firestore batch warning: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Smart Inventory Alert: inspects card package stock balances and emits a
     * "تنبيه انخفاض مخزون الكروت" notification whenever any package drops below [threshold] (default 15).
     * Deduplicated per package per calendar day so repeated sales do not spam the user.
     */
    suspend fun checkLowStockAndNotify(
        ownerUid: String,
        networkId: String,
        packagesWithStock: List<Pair<String, Int>>,
        threshold: Int = DEFAULT_LOW_STOCK_THRESHOLD
    ): List<AppNotification> {
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val emitted = mutableListOf<AppNotification>()

        for ((packageName, stockCount) in packagesWithStock) {
            if (packageName.isBlank()) continue
            if (stockCount < threshold) {
                val dedupeKey = "${KEY_LOW_STOCK_SENT_PREFIX}${packageName.trim().lowercase(Locale.ROOT)}_$dayKey"
                if (!prefs.getBoolean(dedupeKey, false)) {
                    val notif = AppNotification(
                        recipientUid = ownerUid,
                        senderUid = ownerUid,
                        networkId = networkId,
                        title = "تنبيه انخفاض مخزون الكروت",
                        body = "انخفض رصيد باقة ($packageName) إلى $stockCount كرت فقط (أقل من الحد الأدنى $threshold كرت). يُنصح بتغذية المخزون قريباً.",
                        type = NotificationType.LOW_STOCK.name,
                        deepLinkTarget = NotificationChannels.DEEP_LINK_CARDS_STOCK,
                        referenceId = packageName
                    )
                    sendNotification(ownerUid, notif, dispatchLocallyIfSelf = true)
                    prefs.edit().putBoolean(dedupeKey, true).apply()
                    emitted.add(notif)
                }
            }
        }
        return emitted
    }

    suspend fun dispatchLocalDeviceAlert(
        title: String,
        body: String,
        isRecovery: Boolean,
        deviceKey: String
    ): Result<AppNotification> {
        val type = if (isRecovery) NotificationType.DEVICE_RECOVERY else NotificationType.DEVICE_OUTAGE
        val notification = AppNotification(
            id = "net_${type.name.lowercase(Locale.ROOT)}_${deviceKey.hashCode()}_${System.currentTimeMillis()}",
            recipientUid = activeListeningUid.orEmpty(),
            senderUid = "",
            networkId = "",
            title = title,
            body = body,
            type = type.name,
            deepLinkTarget = NotificationChannels.DEEP_LINK_DEVICE_MONITOR,
            referenceId = deviceKey
        )
        return sendNotification(
            targetUid = "",
            notification = notification,
            dispatchLocallyIfSelf = true
        )
    }

    suspend fun dispatchLocalRfAlert(
        title: String,
        body: String,
        isRecovery: Boolean,
        deviceReferenceId: String
    ): Result<AppNotification> {
        val type = if (isRecovery) {
            NotificationType.DEVICE_RF_RECOVERED
        } else {
            NotificationType.DEVICE_RF_DEGRADATION
        }
        val notification = AppNotification(
            id = "rf_watchdog_${type.name.lowercase(Locale.ROOT)}_${deviceReferenceId.hashCode()}_${System.currentTimeMillis()}",
            recipientUid = activeListeningUid.orEmpty(),
            senderUid = "",
            networkId = "",
            title = title,
            body = body,
            type = type.name,
            deepLinkTarget = NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE,
            referenceId = deviceReferenceId
        )
        return sendNotification(
            targetUid = "",
            notification = notification,
            dispatchLocallyIfSelf = true
        )
    }
}
