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
    TRIAL_7D("تجريبي (7 أيام)"),
    INACTIVE("متوقف/منتهي");

    fun matches(record: AdminSubscriberRecord): Boolean = when (this) {
        ALL -> true
        PRO_MAX -> record.isCurrentlyValid && record.tier == SubscriptionTier.ENTERPRISE
        PRO -> record.isCurrentlyValid && record.tier == SubscriptionTier.PRO
        TRIAL_7D -> record.isCurrentlyValid && record.isTrialAccount
        INACTIVE -> !record.isCurrentlyValid
    }
}

/**
 * Typed exception raised when Super Admin attempts to grant a 7-day Pro Max trial to a customer
 * who has already received one previously, allowing the UI to request explicit re-confirmation.
 */
class RepeatTrialConfirmationRequiredException(
    val trialCount: Int,
    val lastTrialGrantedAtMs: Long,
    message: String
) : IllegalStateException(message)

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
    val extendedFromExisting: Boolean = false,
    val isTrial: Boolean = false,
    val trialCount: Int = 0,
    val lastTrialGrantedAtMs: Long = 0L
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
    val phoneDeviceModel: String = "",
    val boundDeviceIds: List<String> = emptyList(),
    val boundDeviceModels: Map<String, String> = emptyMap(),
    val maxDevices: Int = 1,
    val lastTransferAtEpochMs: Long = 0L,
    val isTrial: Boolean = false,
    val trialCount: Int = 0,
    val lastTrialGrantedAtMs: Long = 0L
) {
    val isTrialAccount: Boolean
        get() = isTrial || source.equals("ADMIN_TRIAL_7D", ignoreCase = true)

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
    val redeemedVouchers: List<ActivationVoucher> = emptyList(),
    val boundDeviceIds: List<String> = emptyList(),
    val boundDeviceModels: Map<String, String> = emptyMap(),
    val maxDevices: Int = 1,
    val lastTransferAtEpochMs: Long = 0L,
    val cloudIsTrial: Boolean = false,
    val cloudTrialCount: Int = 0,
    val cloudLastTrialGrantedAtMs: Long = 0L
) {
    val isCloudTrialAccount: Boolean
        get() = cloudIsTrial || cloudSource.equals("ADMIN_TRIAL_7D", ignoreCase = true)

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

/**
 * R8-safe DTO representing `users/{uid}/subscription/device_binding`.
 */
@Keep
data class SubscriptionDeviceBinding(
    val boundDeviceIds: List<String> = emptyList(),
    val boundDeviceModels: Map<String, String> = emptyMap(),
    val maxDevices: Int = 1,
    val boundAtEpochMs: Long = 0L,
    val lastTransferAtEpochMs: Long = 0L,
    val transferCount: Int = 0,
    val updatedAtEpochMs: Long = 0L
)

/**
 * UI state surfaced in SubscriptionScreen when the current device is blocked by the
 * subscription device-binding lock.
 */
@Keep
data class DeviceLockConflictState(
    val boundDeviceModels: List<String> = emptyList(),
    val boundDeviceCount: Int = 1,
    val maxDevices: Int = 1,
    val canSelfTransferNow: Boolean = false,
    val remainingCooldownDays: Int = 0,
    val messageArabic: String = ""
)

sealed interface DeviceBindingDecision {
    data object Allowed : DeviceBindingDecision
    data object NeedsInitialOrSlotBind : DeviceBindingDecision
    data class Blocked(val conflict: DeviceLockConflictState) : DeviceBindingDecision
    data class VerificationError(val messageArabic: String) : DeviceBindingDecision
}

/**
 * Pure policy helper for Subscription Device-Bound Lock evaluation.
 * - Default maxDevices = 1 for both Pro and Pro Max.
 * - Self-transfer cooldown = 30 days (2,592,000,000 ms) from max(boundAt, lastTransferAt).
 * - Super Admin accounts are exempt.
 */
object DeviceBindingPolicy {
    const val TRANSFER_COOLDOWN_MS = 30L * 24L * 60L * 60L * 1000L

    fun evaluate(
        binding: SubscriptionDeviceBinding?,
        currentDeviceId: String,
        userEmail: String?,
        nowEpochMs: Long = System.currentTimeMillis()
    ): DeviceBindingDecision {
        if (AdminAuthPolicy.isAdmin(userEmail)) return DeviceBindingDecision.Allowed
        val cleanId = currentDeviceId.trim().uppercase(java.util.Locale.US)
        if (cleanId.isBlank()) return DeviceBindingDecision.Allowed

        val ids = binding?.boundDeviceIds
            ?.map { it.trim().uppercase(java.util.Locale.US) }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
        val maxAllowed = (binding?.maxDevices ?: 1).coerceAtLeast(1)

        if (ids.contains(cleanId)) return DeviceBindingDecision.Allowed
        if (ids.size < maxAllowed) return DeviceBindingDecision.NeedsInitialOrSlotBind

        val boundAt = binding?.boundAtEpochMs ?: 0L
        val lastTransfer = binding?.lastTransferAtEpochMs ?: 0L
        val cooldownAnchor = maxOf(boundAt, lastTransfer)
        val elapsed = nowEpochMs - cooldownAnchor
        val canTransfer = cooldownAnchor <= 0L || elapsed >= TRANSFER_COOLDOWN_MS
        val remainingDays = if (canTransfer) {
            0
        } else {
            val remainingMs = (TRANSFER_COOLDOWN_MS - elapsed).coerceAtLeast(0L)
            ((remainingMs + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(1)
        }
        val models = ids.map { id ->
            binding?.boundDeviceModels?.get(id)?.takeIf { it.isNotBlank() } ?: id.take(8)
        }
        val msg = if (canTransfer) {
            "هذا الاشتراك مرتبط حالياً بجهاز آخر (${models.joinToString("، ")}). يمكنك نقل الاشتراك إلى هذا الجهاز الآن (يُسمح بالنقل مرة واحدة كل 30 يوماً)."
        } else {
            "هذا الاشتراك مرتبط حالياً بجهاز آخر (${models.joinToString("، ")}). يمكنك نقل الاشتراك إلى هذا الجهاز بعد $remainingDays يوم."
        }
        return DeviceBindingDecision.Blocked(
            DeviceLockConflictState(
                boundDeviceModels = models,
                boundDeviceCount = ids.size,
                maxDevices = maxAllowed,
                canSelfTransferNow = canTransfer,
                remainingCooldownDays = remainingDays,
                messageArabic = msg
            )
        )
    }
}

