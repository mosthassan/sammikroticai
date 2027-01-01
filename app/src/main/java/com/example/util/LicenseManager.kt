package com.example.util

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.LicenseTokenPayload
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.subscription.SubscriptionStatus
import com.example.domain.subscription.SubscriptionTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.time.LocalDate
import java.util.UUID

/**
 * High-security License Manager supporting:
 * - Offline RSA-2048 cryptographically signed tokens
 * - Cloud subscription sync with 7-day offline grace period (`EXPIRED_GRACE_PERIOD`)
 * - 7-day one-time Pro Trial bound to hardwareDeviceId
 * - 48-hour emergency invoice extension for field continuity
 * - 24-hour temporary Pro unlock upon manual transfer receipt submission
 * - Monotonic `lastVerifiedEpochMs` anti-clock-rollback guard
 * - 3 free Wi-Fi Spectrum scans on Free tier
 * - EncryptedSharedPreferences persistence
 */
class LicenseManager(private val context: Context) {

    companion object {
        private const val PREFS_FILE = "sammikrotik_secure_license_prefs"
        private const val FALLBACK_PREFS_FILE = "sammikrotik_license_prefs_fallback"

        private const val KEY_ACTIVATION_KEY = "activation_key"
        private const val KEY_PAYLOAD_JSON = "payload_json"
        private const val KEY_TIER = "tier"
        private const val KEY_EXPIRY_MS = "expiry_ms"
        private const val KEY_DEVICE_ID = "hardware_device_id"
        private const val KEY_CUSTOMER_NAME = "customer_name"
        private const val KEY_ISSUED_AT = "issued_at_ms"
        private const val KEY_IS_CLOUD_TRIAL = "is_cloud_trial"
        private const val KEY_CLOUD_SOURCE = "cloud_source"

        private const val KEY_TRIAL_USED_BINDING = "trial_used_binding"
        private const val KEY_TRIAL_EXPIRY_MS = "trial_expiry_ms"
        private const val KEY_EMERGENCY_EXPIRY_MS = "emergency_expiry_ms"
        private const val KEY_EMERGENCY_MONTH_TAG = "emergency_month_tag"
        private const val KEY_TEMP_RECEIPT_EXPIRY_MS = "temp_receipt_expiry_ms"
        private const val KEY_TEMP_RECEIPT_TIER = "temp_receipt_tier"
        private const val KEY_TEMP_RECEIPT_LAST_GRANTED_MS = "temp_receipt_last_granted_ms"
        private const val KEY_SPECTRUM_SCANS_USED = "free_spectrum_scans_used"
        private const val KEY_LAST_VERIFIED_EPOCH_MS = "last_verified_epoch_ms"
        private const val KEY_CACHED_SUB_SETTINGS = "cached_subscription_settings_json"

        private const val DAY_MS = 24L * 60L * 60L * 1000L
        private const val HOUR_MS = 60L * 60L * 1000L
        private const val TEMP_RECEIPT_COOLDOWN_DAYS = 30L
        private const val CLOCK_SKEW_TOLERANCE_MS = 120_000L // 2 minutes

        // Rotated Embedded Public Key (X.509 SubjectPublicKeyInfo Base64)
        // Hardened: Private key is stored strictly on secure owner offline vault/cloud authority.
        const val PUBLIC_KEY_BASE64 =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAlalzCzzIEGf8zmlwME26" +
            "Kz48konrtG/E+EYMIb/yLtiMkvMkygaZkZM6lnnFYBJRWs5yNa1EXqy+0RoTXMh0" +
            "RPaQK03ycqsp6lcsAG+0singND7rCIqtj/vb7rkxwEKAAs3aoVU8S9cV6dElbi5y" +
            "Rf9pIjxmhsGw7mHb20VFL+jLedzOJwujNGxe9bozGpCe4lZwYVKWNI7QTj/hIsBZ" +
            "isk4x73vy9qzntp4KheJu5FYjr67ktgFiL0CsNZXRzD7qQs3D2AGU58D8ijn8Cnh" +
            "RLUKGm5qd3JTgIm1A64wf0xCIEp/DlH+G4UxJAWZ+wc4Re8+1BcS7/mfdlxZKOuZ" +
            "MQIDAQAB"

        @Volatile
        private var instance: LicenseManager? = null

        fun getInstance(context: Context): LicenseManager {
            val appCtx = context.applicationContext
            val existing = instance
            if (existing != null && existing.context === appCtx) {
                return existing
            }
            return synchronized(this) {
                val cur = instance
                if (cur != null && cur.context === appCtx) {
                    cur
                } else {
                    LicenseManager(appCtx).also { instance = it }
                }
            }
        }
    }

    private val rsaPublicKey: PublicKey by lazy {
        val keyBytes = Base64.decode(PUBLIC_KEY_BASE64, Base64.DEFAULT)
        val spec = X509EncodedKeySpec(keyBytes)
        KeyFactory.getInstance("RSA").generatePublic(spec)
    }

    private val prefs: SharedPreferences by lazy {
        initPreferences()
    }

    val hardwareDeviceId: String by lazy {
        resolveHardwareDeviceId()
    }

    private val _subscriptionStatus = MutableStateFlow(
        runCatching { loadInitialStatus() }.getOrElse {
            SubscriptionStatus(
                tier = SubscriptionTier.FREE,
                hardwareDeviceId = runCatching { hardwareDeviceId }.getOrDefault("SAM-RECOVERY"),
                hasUsedTrial = false,
                freeSpectrumScansRemaining = SubscriptionLimits.FREE_MAX_SPECTRUM_SCANS
            )
        }
    )
    val subscriptionStatus: StateFlow<SubscriptionStatus> = _subscriptionStatus.asStateFlow()

    private fun initPreferences(): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            val encrypted = EncryptedSharedPreferences.create(
                context,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            // Probe readability so KeyStore invalidation on APK upgrade falls back gracefully
            encrypted.getLong(KEY_LAST_VERIFIED_EPOCH_MS, 0L)
            encrypted
        } catch (_: Throwable) {
            // Safe fallback for unit tests or corrupted KeyStore entries after APK upgrade
            context.getSharedPreferences(FALLBACK_PREFS_FILE, Context.MODE_PRIVATE)
        }
    }

    @SuppressLint("HardwareIds")
    private fun resolveHardwareDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) {
            return existing
        }

        var id = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Exception) {
            null
        }

        if (id.isNullOrBlank() || id == "9774d56d682e549c") {
            id = UUID.randomUUID().toString().replace("-", "").take(16)
        }

        val formatted = "SAM-" + id.uppercase().take(12).chunked(4).joinToString("-")
        prefs.edit().putString(KEY_DEVICE_ID, formatted).apply()
        return formatted
    }

    private fun currentMonthTag(): String {
        val today = LocalDate.now()
        return "${today.year}-${today.monthValue}"
    }

    /**
     * Records a monotonic timestamp to prevent clock-rollback tampering.
     * Returns pair(effectiveNowMs, clockTamperingDetected).
     */
    @Synchronized
    fun recordVerifiedTimestamp(candidateNowMs: Long = System.currentTimeMillis()): Pair<Long, Boolean> {
        val storedLast = prefs.getLong(KEY_LAST_VERIFIED_EPOCH_MS, 0L)
        return if (storedLast > 0L && candidateNowMs + CLOCK_SKEW_TOLERANCE_MS < storedLast) {
            // Clock was rolled back! Clamp to storedLast so expired trials/grace cannot be reopened.
            storedLast to true
        } else {
            val monotonicNow = maxOf(candidateNowMs, storedLast)
            if (monotonicNow > storedLast) {
                prefs.edit().putLong(KEY_LAST_VERIFIED_EPOCH_MS, monotonicNow).apply()
            }
            monotonicNow to false
        }
    }

    private fun hasUsedTrialInternal(): Boolean {
        val storedBinding = prefs.getString(KEY_TRIAL_USED_BINDING, null)
        return !storedBinding.isNullOrBlank() && storedBinding == hardwareDeviceId
    }

    private fun hasUsedEmergencyExtensionThisMonthInternal(): Boolean {
        return prefs.getString(KEY_EMERGENCY_MONTH_TAG, null) == currentMonthTag()
    }

    private fun remainingSpectrumScansInternal(): Int {
        val used = prefs.getInt(KEY_SPECTRUM_SCANS_USED, 0).coerceAtLeast(0)
        return (SubscriptionLimits.FREE_MAX_SPECTRUM_SCANS - used).coerceAtLeast(0)
    }

    private fun loadInitialStatus(): SubscriptionStatus {
        val (effectiveNow, clockTampered) = recordVerifiedTimestamp()

        if (AdminAuthPolicy.isAdmin(currentUserEmail)) {
            return SubscriptionStatus(
                tier = SubscriptionTier.ENTERPRISE,
                isActive = true,
                isPro = true,
                expirationEpochMs = null,
                activationKey = "ADMIN_ENTERPRISE",
                hardwareDeviceId = hardwareDeviceId,
                customerName = currentUserEmail,
                hasUsedTrial = true,
                hasUsedEmergencyExtensionThisMonth = false,
                freeSpectrumScansRemaining = SubscriptionLimits.FREE_MAX_SPECTRUM_SCANS,
                lastVerifiedEpochMs = effectiveNow,
                clockTamperingDetected = clockTampered
            )
        }

        val key = prefs.getString(KEY_ACTIVATION_KEY, null)
        val tierStr = prefs.getString(KEY_TIER, SubscriptionTier.FREE.name)
        val expiry = prefs.getLong(KEY_EXPIRY_MS, -1L)
        val customerName = prefs.getString(KEY_CUSTOMER_NAME, null)
        val issuedAt = prefs.getLong(KEY_ISSUED_AT, -1L)

        val savedTier = runCatching { SubscriptionTier.valueOf(tierStr ?: "") }.getOrDefault(SubscriptionTier.FREE)
        val hasUsedTrial = hasUsedTrialInternal()
        val usedEmergencyMonth = hasUsedEmergencyExtensionThisMonthInternal()
        val emergencyEnd = prefs.getLong(KEY_EMERGENCY_EXPIRY_MS, -1L).takeIf { it > 0L }
        val isEmergencyActive = emergencyEnd != null && effectiveNow <= emergencyEnd
        val remainingScans = remainingSpectrumScansInternal()

        // 1. Check active paid license (offline RSA or cloud)
        val isCloudTrial = prefs.getBoolean(KEY_IS_CLOUD_TRIAL, false) ||
            prefs.getString(KEY_CLOUD_SOURCE, null).equals("ADMIN_TRIAL_7D", ignoreCase = true)
        if (savedTier.isPaidTier) {
            val isLifetime = expiry <= 0L && !isCloudTrial
            if (isLifetime || (expiry > 0L && effectiveNow <= expiry)) {
                return SubscriptionStatus(
                    tier = savedTier,
                    isActive = true,
                    isPro = true,
                    expirationEpochMs = if (expiry > 0L) expiry else null,
                    activationKey = key,
                    hardwareDeviceId = hardwareDeviceId,
                    issuedAtEpochMs = if (issuedAt > 0L) issuedAt else null,
                    customerName = customerName,
                    isTrial = isCloudTrial,
                    isEmergencyExtensionActive = isEmergencyActive,
                    emergencyExtensionEndsAtMs = emergencyEnd,
                    hasUsedTrial = hasUsedTrial || isCloudTrial,
                    hasUsedEmergencyExtensionThisMonth = usedEmergencyMonth,
                    freeSpectrumScansRemaining = remainingScans,
                    lastVerifiedEpochMs = effectiveNow,
                    clockTamperingDetected = clockTampered
                )
            } else if (!isCloudTrial && expiry > 0L) {
                // Expired non-trial paid license -> check 7-day offline grace period (EXPIRED_GRACE_PERIOD)
                // Strictly disabled for 7-day Admin Trials (must expire at exact 7-day boundary).
                val graceEnd = expiry + (SubscriptionLimits.OFFLINE_GRACE_DAYS * DAY_MS)
                if (!clockTampered && effectiveNow <= graceEnd) {
                    return SubscriptionStatus(
                        tier = savedTier,
                        isActive = true,
                        isPro = true,
                        expirationEpochMs = expiry,
                        activationKey = "EXPIRED_GRACE_PERIOD",
                        hardwareDeviceId = hardwareDeviceId,
                        issuedAtEpochMs = if (issuedAt > 0L) issuedAt else null,
                        customerName = customerName,
                        isGracePeriod = true,
                        gracePeriodEndsAtMs = graceEnd,
                        isEmergencyExtensionActive = isEmergencyActive,
                        emergencyExtensionEndsAtMs = emergencyEnd,
                        hasUsedTrial = hasUsedTrial,
                        hasUsedEmergencyExtensionThisMonth = usedEmergencyMonth,
                        freeSpectrumScansRemaining = remainingScans,
                        lastVerifiedEpochMs = effectiveNow,
                        clockTamperingDetected = false
                    )
                }
            }
        }

        // 2. Check 24-hour temporary Pro activation from uploaded transfer receipt
        val tempEnd = prefs.getLong(KEY_TEMP_RECEIPT_EXPIRY_MS, -1L).takeIf { it > 0L }
        val tempTierName = prefs.getString(KEY_TEMP_RECEIPT_TIER, SubscriptionTier.PRO.name)
        val tempTier = runCatching { SubscriptionTier.valueOf(tempTierName ?: "") }
            .getOrDefault(SubscriptionTier.PRO)
            .let { if (it.isPaidTier) it else SubscriptionTier.PRO }
        if (!clockTampered && tempEnd != null && effectiveNow <= tempEnd) {
            return SubscriptionStatus(
                tier = tempTier,
                isActive = true,
                isPro = true,
                expirationEpochMs = tempEnd,
                activationKey = "TEMP_RECEIPT_24H",
                hardwareDeviceId = hardwareDeviceId,
                customerName = customerName,
                isTempReceiptActive = true,
                tempReceiptEndsAtMs = tempEnd,
                isEmergencyExtensionActive = isEmergencyActive,
                emergencyExtensionEndsAtMs = emergencyEnd,
                hasUsedTrial = hasUsedTrial,
                hasUsedEmergencyExtensionThisMonth = usedEmergencyMonth,
                freeSpectrumScansRemaining = remainingScans,
                lastVerifiedEpochMs = effectiveNow,
                clockTamperingDetected = false
            )
        }

        // 3. Check 7-day Pro Trial
        val trialEnd = prefs.getLong(KEY_TRIAL_EXPIRY_MS, -1L).takeIf { it > 0L }
        if (!clockTampered && trialEnd != null && effectiveNow <= trialEnd) {
            return SubscriptionStatus(
                tier = SubscriptionTier.PRO,
                isActive = true,
                isPro = true,
                expirationEpochMs = trialEnd,
                activationKey = "PRO_TRIAL_7D",
                hardwareDeviceId = hardwareDeviceId,
                customerName = "تجربة مجانية 7 أيام",
                isTrial = true,
                isEmergencyExtensionActive = isEmergencyActive,
                emergencyExtensionEndsAtMs = emergencyEnd,
                hasUsedTrial = true,
                hasUsedEmergencyExtensionThisMonth = usedEmergencyMonth,
                freeSpectrumScansRemaining = remainingScans,
                lastVerifiedEpochMs = effectiveNow,
                clockTamperingDetected = false
            )
        }

        // 4. Default Free Tier
        return SubscriptionStatus(
            tier = SubscriptionTier.FREE,
            isActive = true,
            isPro = false,
            expirationEpochMs = null,
            activationKey = null,
            hardwareDeviceId = hardwareDeviceId,
            customerName = customerName,
            isEmergencyExtensionActive = isEmergencyActive,
            emergencyExtensionEndsAtMs = emergencyEnd,
            hasUsedTrial = hasUsedTrial,
            hasUsedEmergencyExtensionThisMonth = usedEmergencyMonth,
            freeSpectrumScansRemaining = remainingScans,
            lastVerifiedEpochMs = effectiveNow,
            clockTamperingDetected = clockTampered
        )
    }

    private fun refreshStatus() {
        _subscriptionStatus.value = loadInitialStatus()
    }

    /**
     * Activates an offline digital license key (RSA-2048 signed).
     * Token format: <Base64Payload>.<Base64Signature>
     */
    @Synchronized
    fun activateLicenseKey(token: String): Result<SubscriptionStatus> {
        return runCatching {
            val cleanToken = token.trim().replace("\n", "").replace("\r", "")
            if (cleanToken.isBlank()) {
                throw IllegalArgumentException("يرجى إدخال رمز تفعيل صالح.")
            }

            val parts = cleanToken.split(".")
            if (parts.size != 2) {
                throw IllegalArgumentException("تنسيق رمز التفعيل غير صحيح. يجب أن يتكون من مقطعين مشفرين.")
            }

            val payloadBase64 = parts[0]
            val signatureBase64 = parts[1]

            val payloadBytes = try {
                Base64.decode(payloadBase64, Base64.DEFAULT)
            } catch (_: Exception) {
                throw IllegalArgumentException("فشل قراءة بيانات الترخيص المشفرة.")
            }

            val signatureBytes = try {
                Base64.decode(signatureBase64, Base64.DEFAULT)
            } catch (_: Exception) {
                throw IllegalArgumentException("فشل قراءة التوقيع الرقمي.")
            }

            val payloadJson = String(payloadBytes, Charsets.UTF_8)

            // 1. Cryptographic Signature Verification
            val sigVerifier = Signature.getInstance("SHA256withRSA")
            sigVerifier.initVerify(rsaPublicKey)
            sigVerifier.update(payloadBytes)
            val isValidSignature = sigVerifier.verify(signatureBytes)

            if (!isValidSignature) {
                throw SecurityException("التوقيع الرقمي للترخيص غير صالح أو تم التلاعب به!")
            }

            // 2. Parse Payload
            val payload = LicenseTokenPayload.fromJsonString(payloadJson)

            // 3. Hardware Fingerprint Verification
            val tokenDeviceId = payload.deviceId.trim()
            val myDeviceId = hardwareDeviceId.trim()
            val isWildcard = tokenDeviceId == "*" || tokenDeviceId.equals("ALL", ignoreCase = true)

            if (!isWildcard && !tokenDeviceId.equals(myDeviceId, ignoreCase = true)) {
                throw SecurityException("رمز التفعيل هذا مخصص لجهاز آخر ($tokenDeviceId) ولا يطابق هذا الجهاز ($myDeviceId).")
            }

            // 4. Expiration Verification (using monotonic clock)
            val (now, _) = recordVerifiedTimestamp()
            if (payload.expirationEpochMs != null && payload.expirationEpochMs > 0L && now > payload.expirationEpochMs) {
                throw IllegalStateException("رمز التفعيل هذا منتهي الصلاحية بتاريخ سابق.")
            }

            // 5. Save Valid License
            prefs.edit()
                .putString(KEY_ACTIVATION_KEY, cleanToken)
                .putString(KEY_PAYLOAD_JSON, payloadJson)
                .putString(KEY_TIER, payload.tier.name)
                .putLong(KEY_EXPIRY_MS, payload.expirationEpochMs ?: -1L)
                .putString(KEY_CUSTOMER_NAME, payload.customerName)
                .putLong(KEY_ISSUED_AT, payload.issuedAtEpochMs)
                .putBoolean(KEY_IS_CLOUD_TRIAL, false)
                .putString(KEY_CLOUD_SOURCE, "OFFLINE_RSA")
                .apply()

            refreshStatus()
            _subscriptionStatus.value
        }
    }

    /**
     * Deactivates paid/trial/temp licenses and reverts to Free tier.
     */
    @Synchronized
    fun deactivateLicense() {
        prefs.edit()
            .remove(KEY_ACTIVATION_KEY)
            .remove(KEY_PAYLOAD_JSON)
            .putString(KEY_TIER, SubscriptionTier.FREE.name)
            .remove(KEY_EXPIRY_MS)
            .remove(KEY_CUSTOMER_NAME)
            .remove(KEY_ISSUED_AT)
            .remove(KEY_IS_CLOUD_TRIAL)
            .remove(KEY_CLOUD_SOURCE)
            .remove(KEY_TRIAL_EXPIRY_MS)
            .remove(KEY_TEMP_RECEIPT_EXPIRY_MS)
            .remove(KEY_TEMP_RECEIPT_TIER)
            .remove(KEY_EMERGENCY_EXPIRY_MS)
            .apply()

        refreshStatus()
    }

    /**
     * Resets one-time test state (only for Robolectric/unit test isolation).
     */
    @Synchronized
    fun resetAllForTesting() {
        prefs.edit().clear().apply()
        refreshStatus()
    }

    /**
     * Synchronize online subscription status from Firebase Firestore.
     * Supports 7-day offline grace period for standard paid subscriptions,
     * while enforcing ZERO extra grace period for 7-day Admin Trials (`isTrial` / `ADMIN_TRIAL_7D`).
     */
    @Synchronized
    fun applyCloudSubscription(
        tierName: String,
        expirationEpochMs: Long?,
        customerName: String? = null,
        isActive: Boolean? = null,
        isTrial: Boolean = false,
        source: String = ""
    ) {
        val tier = runCatching { SubscriptionTier.valueOf(tierName.trim().uppercase()) }
            .getOrDefault(SubscriptionTier.FREE)
        val (now, clockTampered) = recordVerifiedTimestamp()

        if (isActive == false || !tier.isPaidTier) {
            deactivateLicense()
            return
        }

        val cleanSource = source.trim()
        val effectiveTrial = isTrial || cleanSource.equals("ADMIN_TRIAL_7D", ignoreCase = true)
        val normalizedExpiry = if (expirationEpochMs != null && expirationEpochMs > 0L) expirationEpochMs else -1L
        val graceEnd = if (!effectiveTrial && normalizedExpiry > 0L) {
            normalizedExpiry + (SubscriptionLimits.OFFLINE_GRACE_DAYS * DAY_MS)
        } else {
            normalizedExpiry
        }
        val withinGrace = !effectiveTrial && normalizedExpiry > 0L && !clockTampered && now <= graceEnd

        if (normalizedExpiry > 0L && now > normalizedExpiry && !withinGrace) {
            deactivateLicense()
            return
        }

        prefs.edit()
            .putString(KEY_ACTIVATION_KEY, if (effectiveTrial) "ADMIN_TRIAL_7D" else "CLOUD_MANAGED")
            .putString(KEY_TIER, tier.name)
            .putLong(KEY_EXPIRY_MS, normalizedExpiry)
            .putString(KEY_CUSTOMER_NAME, customerName ?: "")
            .putBoolean(KEY_IS_CLOUD_TRIAL, effectiveTrial)
            .putString(KEY_CLOUD_SOURCE, cleanSource)
            .remove(KEY_TEMP_RECEIPT_EXPIRY_MS)
            .remove(KEY_TEMP_RECEIPT_TIER)
            .apply()

        refreshStatus()
    }

    /**
     * Activates the subscription immediately from a verified single-use reseller ActivationVoucher.
     * Supports cumulative extension when renewing an active non-trial paid subscription of the same tier.
     */
    @Synchronized
    fun activateFromResellerVoucher(
        voucher: com.example.domain.subscription.ActivationVoucher
    ): Result<SubscriptionStatus> {
        return runCatching {
            val (now, clockTampered) = recordVerifiedTimestamp()
            if (clockTampered) {
                throw SecurityException("تم رصد تعديل في تاريخ الجهاز. يرجى ضبط الوقت التلقائي ثم إعادة المحاولة.")
            }
            if (!voucher.tier.isPaidTier) {
                throw IllegalArgumentException("باقة كود التفعيل غير صالحة.")
            }
            val months = voucher.durationMonths.coerceAtLeast(1)
            val baseTime = (voucher.usedAtEpochMs ?: 0L).takeIf { it > 0L } ?: now
            val existingTier = runCatching {
                SubscriptionTier.valueOf(prefs.getString(KEY_TIER, SubscriptionTier.FREE.name) ?: "")
            }.getOrDefault(SubscriptionTier.FREE)
            val existingExpiry = prefs.getLong(KEY_EXPIRY_MS, -1L)
            val existingIsTrial = prefs.getBoolean(KEY_IS_CLOUD_TRIAL, false) ||
                prefs.getString(KEY_CLOUD_SOURCE, null).equals("ADMIN_TRIAL_7D", ignoreCase = true)

            val shouldExtendCumulatively = !existingIsTrial &&
                existingTier.isPaidTier &&
                existingTier == voucher.tier &&
                existingExpiry > baseTime
            val anchorMs = if (shouldExtendCumulatively) existingExpiry else baseTime
            val expiryMs = anchorMs + (months.toLong() * 30L * DAY_MS)

            prefs.edit()
                .putString(KEY_ACTIVATION_KEY, "VOUCHER:${voucher.voucherCode}")
                .putString(KEY_TIER, voucher.tier.name)
                .putLong(KEY_EXPIRY_MS, expiryMs)
                .putLong(KEY_ISSUED_AT, baseTime)
                .putBoolean(KEY_IS_CLOUD_TRIAL, false)
                .putString(KEY_CLOUD_SOURCE, "RESELLER_VOUCHER")
                .putString(
                    KEY_CUSTOMER_NAME,
                    voucher.issuedByResellerName.takeIf { it.isNotBlank() }?.let { "وكيل: $it" } ?: "كود وكيل معتمد"
                )
                .remove(KEY_TEMP_RECEIPT_EXPIRY_MS)
                .remove(KEY_TEMP_RECEIPT_TIER)
                .apply()
            refreshStatus()
            _subscriptionStatus.value
        }
    }

    /**
     * Starts a 7-day Pro Trial once per device hardware fingerprint.
     */
    @Synchronized
    fun startProTrial(): Result<SubscriptionStatus> {
        return runCatching {
            if (isPro()) {
                throw IllegalStateException("اشتراكك الاحترافي مفعّل بالفعل.")
            }
            if (hasUsedTrialInternal()) {
                throw IllegalStateException("تم استخدام الفترة التجريبية المجانية مسبقاً على هذا الجهاز.")
            }
            val (now, clockTampered) = recordVerifiedTimestamp()
            if (clockTampered) {
                throw SecurityException("تم رصد تعديل في تاريخ الجهاز. يرجى ضبط الوقت التلقائي ثم إعادة المحاولة.")
            }
            val trialEnd = now + (SubscriptionLimits.PRO_TRIAL_DAYS * DAY_MS)
            prefs.edit()
                .putString(KEY_TRIAL_USED_BINDING, hardwareDeviceId)
                .putLong(KEY_TRIAL_EXPIRY_MS, trialEnd)
                .apply()
            refreshStatus()
            _subscriptionStatus.value
        }
    }

    /**
     * Grants a one-time 48-hour emergency invoicing extension when Free tier hits 150 invoices mid-work.
     */
    @Synchronized
    fun activateEmergencyExtension(): Result<SubscriptionStatus> {
        return runCatching {
            val (now, clockTampered) = recordVerifiedTimestamp()
            if (clockTampered) {
                throw SecurityException("يرجى ضبط وقت الجهاز الصحيح لتفعيل تمديد الطوارئ.")
            }
            if (hasUsedEmergencyExtensionThisMonthInternal()) {
                throw IllegalStateException("تم استخدام تمديد الطوارئ (48 ساعة) لهذا الشهر مسبقاً.")
            }
            val emergencyEnd = now + (SubscriptionLimits.EMERGENCY_EXTENSION_HOURS * HOUR_MS)
            prefs.edit()
                .putLong(KEY_EMERGENCY_EXPIRY_MS, emergencyEnd)
                .putString(KEY_EMERGENCY_MONTH_TAG, currentMonthTag())
                .apply()
            refreshStatus()
            _subscriptionStatus.value
        }
    }

    /**
     * Returns true if 24-hour temporary receipt access is eligible (max once every 30 days).
     */
    @Synchronized
    fun canGrantTemporaryReceiptAccess(): Boolean {
        val (now, clockTampered) = recordVerifiedTimestamp()
        if (clockTampered) return false
        val lastGranted = prefs.getLong(KEY_TEMP_RECEIPT_LAST_GRANTED_MS, 0L)
        if (lastGranted <= 0L) return true
        return (now - lastGranted) >= (TEMP_RECEIPT_COOLDOWN_DAYS * DAY_MS)
    }

    /**
     * Grants 24-hour instant temporary paid access upon manual transfer receipt submission,
     * strictly enforcing the 30-day cooldown guard to prevent infinite free renewals.
     */
    @Synchronized
    fun tryActivateTemporaryReceiptAccess(
        requestedTier: SubscriptionTier = SubscriptionTier.PRO
    ): Result<SubscriptionStatus> {
        val (now, clockTampered) = recordVerifiedTimestamp()
        if (clockTampered) {
            return Result.failure(
                SecurityException("تم رصد تعديل في تاريخ الجهاز. يرجى ضبط الوقت التلقائي ثم إعادة المحاولة.")
            )
        }
        val lastGranted = prefs.getLong(KEY_TEMP_RECEIPT_LAST_GRANTED_MS, 0L)
        val cooldownMs = TEMP_RECEIPT_COOLDOWN_DAYS * DAY_MS
        if (lastGranted > 0L && (now - lastGranted) < cooldownMs) {
            val remainingDays = (((cooldownMs - (now - lastGranted)) + DAY_MS - 1L) / DAY_MS).coerceAtLeast(1L)
            return Result.failure(
                IllegalStateException("تم استخدام التفعيل المؤقت (24 ساعة) مؤخراً. يمكنك التقديم مرة أخرى خلال $remainingDays يوم، وسيتم اعتماد طلبك فور مراجعة الإدارة.")
            )
        }
        val status = activateTemporaryReceiptAccess(requestedTier)
        return Result.success(status)
    }

    /**
     * Grants 24-hour instant temporary paid access upon manual transfer receipt submission.
     */
    @Synchronized
    fun activateTemporaryReceiptAccess(requestedTier: SubscriptionTier = SubscriptionTier.PRO): SubscriptionStatus {
        val targetTier = if (requestedTier.isPaidTier) requestedTier else SubscriptionTier.PRO
        val (now, _) = recordVerifiedTimestamp()
        val tempEnd = now + (SubscriptionLimits.TEMP_RECEIPT_HOURS * HOUR_MS)
        prefs.edit()
            .putLong(KEY_TEMP_RECEIPT_EXPIRY_MS, tempEnd)
            .putString(KEY_TEMP_RECEIPT_TIER, targetTier.name)
            .putLong(KEY_TEMP_RECEIPT_LAST_GRANTED_MS, now)
            .apply()
        refreshStatus()
        return _subscriptionStatus.value
    }

    /**
     * Consumes one free Wi-Fi Spectrum scan when on Free tier.
     * Returns true if scan is permitted, false if free quota (3) is exhausted.
     */
    @Synchronized
    fun consumeFreeSpectrumScan(): Boolean {
        if (isPro()) return true
        val remaining = remainingSpectrumScansInternal()
        if (remaining <= 0) {
            refreshStatus()
            return false
        }
        val currentUsed = prefs.getInt(KEY_SPECTRUM_SCANS_USED, 0).coerceAtLeast(0)
        prefs.edit().putInt(KEY_SPECTRUM_SCANS_USED, currentUsed + 1).apply()
        refreshStatus()
        return true
    }

    fun remainingFreeSpectrumScans(): Int {
        if (isPro()) return Int.MAX_VALUE
        return remainingSpectrumScansInternal()
    }

    fun saveCachedSubscriptionSettings(config: DynamicSubscriptionConfig) {
        prefs.edit().putString(KEY_CACHED_SUB_SETTINGS, config.toJsonString()).apply()
    }

    fun loadCachedSubscriptionSettings(): DynamicSubscriptionConfig {
        val raw = prefs.getString(KEY_CACHED_SUB_SETTINGS, null)
        return DynamicSubscriptionConfig.fromJsonString(raw)
    }

    var currentUserEmail: String? = null
        set(value) {
            field = value
            refreshStatus()
        }

    /**
     * Checks if current subscription unlocks Pro+ capabilities (PRO, ENTERPRISE, active Trial,
     * active 24h Temp Receipt, or 7-day Offline Grace Period).
     */
    fun isPro(): Boolean {
        if (AppIntegrityGuard.isCompromised()) {
            return false
        }
        if (AdminAuthPolicy.isAdmin(currentUserEmail)) {
            return true
        }
        val current = _subscriptionStatus.value
        return current.isPro && !current.isExpired
    }

    fun isEnterprise(): Boolean {
        if (AppIntegrityGuard.isCompromised()) {
            return false
        }
        if (AdminAuthPolicy.isAdmin(currentUserEmail)) return true
        val current = _subscriptionStatus.value
        return current.isPro && !current.isExpired && current.tier == SubscriptionTier.ENTERPRISE
    }

    /**
     * Remote cloud router pairing & tunnel access is strictly exclusive to
     * الباقة الشاملة Pro Max (SubscriptionTier.ENTERPRISE).
     */
    fun hasRemoteRouterAccess(): Boolean = isEnterprise()

    fun hasWatermark(): Boolean {
        return !isPro()
    }

    /**
     * Monthly invoice creation limit check (Sales + Purchases in current calendar month).
     * Allows bypassing 150 cap if 48h emergency extension is active.
     */
    fun canCreateInvoice(currentMonthlyInvoicesCount: Int): Boolean {
        if (isPro()) return true
        val status = loadInitialStatus()
        _subscriptionStatus.value = status
        return currentMonthlyInvoicesCount < status.entitlements.maxMonthlyInvoices
    }

    /**
     * Network devices creation limit check (3 on Free, unlimited on Pro/Enterprise).
     */
    fun canCreateDevice(currentDevicesCount: Int): Boolean {
        if (isPro()) return true
        return currentDevicesCount < SubscriptionLimits.FREE_MAX_DEVICES
    }

    /**
     * Distributor agent limit check (1 on Free, 10 on Pro, unlimited on Enterprise).
     */
    fun canCreateAgent(currentAgentsCount: Int): Boolean {
        if (AdminAuthPolicy.isAdmin(currentUserEmail)) return true
        val status = loadInitialStatus()
        _subscriptionStatus.value = status
        return currentAgentsCount < status.entitlements.maxAgents
    }

    /**
     * Wi-Fi Spectrum full unlock check (true on Pro/Enterprise/Trial/Grace, or if free teaser scans remain).
     */
    fun isWifiSpectrumAllowed(): Boolean {
        return isPro()
    }

    fun canPerformWifiSpectrumScan(): Boolean {
        return isPro() || remainingFreeSpectrumScans() > 0
    }
}
