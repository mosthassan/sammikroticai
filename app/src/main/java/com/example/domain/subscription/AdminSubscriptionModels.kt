package com.example.domain.subscription

import androidx.annotation.Keep

/**
 * R8-safe plan filter for the Super Admin Active Subscribers directory.
 */
@Keep
enum class AdminSubscriberPlanFilter(val labelArabic: String) {
    ALL("الكل"),
    PRO_MAX("Pro Max"),
    PRO("Pro"),
    INACTIVE("متوقف/منتهي");

    fun matches(record: AdminSubscriberRecord): Boolean = when (this) {
        ALL -> true
        PRO_MAX -> record.isCurrentlyValid && record.tier == SubscriptionTier.ENTERPRISE
        PRO -> record.isCurrentlyValid && record.tier == SubscriptionTier.PRO
        INACTIVE -> !record.isCurrentlyValid
    }
}

/**
 * R8-safe DTO returned after direct or request-approved cloud subscription activation.
 */
@Keep
data class CloudSubscriptionActivationResult(
    val resolvedUid: String,
    val resolvedEmail: String = "",
    val tier: SubscriptionTier,
    val isActive: Boolean,
    val expirationEpochMs: Long,
    val customerName: String = "",
    val extendedFromExisting: Boolean = false
)

/**
 * R8-safe DTO representing an entry in the Super Admin Active Subscribers list
 * (`admin_active_subscriptions/{uid}` enriched with `users/{uid}` heartbeat).
 */
@Keep
data class AdminSubscriberRecord(
    val uid: String,
    val email: String = "",
    val customerName: String = "",
    val networkName: String = "",
    val ownerDisplayName: String = "",
    val tier: SubscriptionTier = SubscriptionTier.FREE,
    val isActive: Boolean = false,
    val expirationEpochMs: Long = -1L,
    val updatedAtEpochMs: Long = 0L,
    val activatedBy: String = "",
    val source: String = "",
    val phoneLastPlan: String = "",
    val phoneLastActiveAtMs: Long = 0L,
    val phoneAppVersion: String = "",
    val phoneDeviceModel: String = ""
) {
    val isCurrentlyValid: Boolean
        get() = isActive && tier.isPaidTier &&
            (expirationEpochMs <= 0L || expirationEpochMs > System.currentTimeMillis())

    val isSyncedOnPhone: Boolean
        get() {
            if (!isCurrentlyValid) return true
            val normalizedPhone = phoneLastPlan.trim().uppercase()
            return when (tier) {
                SubscriptionTier.ENTERPRISE -> normalizedPhone == "ENTERPRISE" || normalizedPhone == "PRO_MAX"
                SubscriptionTier.PRO -> normalizedPhone == "PRO" || normalizedPhone == "ENTERPRISE"
                SubscriptionTier.FREE -> true
            }
        }

    fun matchesSearch(query: String): Boolean {
        val clean = query.trim()
        if (clean.isEmpty()) return true
        return networkName.contains(clean, ignoreCase = true) ||
            ownerDisplayName.contains(clean, ignoreCase = true) ||
            customerName.contains(clean, ignoreCase = true) ||
            email.contains(clean, ignoreCase = true) ||
            uid.contains(clean, ignoreCase = true)
    }
}

/**
 * R8-safe DTO returned when the Super Admin inspects a specific customer by email or UID,
 * comparing Cloud Subscription (`users/{uid}/subscription/status`), Phone Heartbeat (`users/{uid}`),
 * and any redeemed Reseller Activation Vouchers.
 */
@Keep
data class AdminCustomerInspectionResult(
    val resolvedUid: String,
    val resolvedEmail: String = "",
    val cloudTier: SubscriptionTier = SubscriptionTier.FREE,
    val cloudIsActive: Boolean = false,
    val cloudExpirationEpochMs: Long = -1L,
    val cloudCustomerName: String = "",
    val networkName: String = "",
    val ownerDisplayName: String = "",
    val cloudUpdatedAtEpochMs: Long = 0L,
    val cloudActivatedBy: String = "",
    val cloudSource: String = "",
    val hasCloudSubscriptionDoc: Boolean = false,
    val phoneCurrentPlan: String = "",
    val phoneLastActiveAtMs: Long = 0L,
    val phoneAppVersion: String = "",
    val phoneDeviceModel: String = "",
    val hasHeartbeatDoc: Boolean = false,
    val redeemedVouchers: List<ActivationVoucher> = emptyList()
) {
    val isCloudSubscriptionCurrentlyActive: Boolean
        get() = hasCloudSubscriptionDoc &&
            cloudIsActive &&
            cloudTier.isPaidTier &&
            (cloudExpirationEpochMs <= 0L || cloudExpirationEpochMs > System.currentTimeMillis())

    val isPhoneInSyncWithCloud: Boolean
        get() {
            if (!isCloudSubscriptionCurrentlyActive) return true
            val normalizedPhone = phoneCurrentPlan.trim().uppercase()
            return when (cloudTier) {
                SubscriptionTier.ENTERPRISE -> normalizedPhone == "ENTERPRISE" || normalizedPhone == "PRO_MAX"
                SubscriptionTier.PRO -> normalizedPhone == "PRO" || normalizedPhone == "ENTERPRISE"
                SubscriptionTier.FREE -> true
            }
        }
}
