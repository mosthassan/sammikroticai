package com.example.util

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

enum class LockTimeoutOption(val seconds: Int, val labelAr: String) {
    IMMEDIATE(0, "فوري (عند الخروج من التطبيق)"),
    ONE_MINUTE(60, "بعد دقيقة واحدة (افتراضي)"),
    FIVE_MINUTES(300, "بعد 5 دقائق"),
    FIFTEEN_MINUTES(900, "بعد 15 دقيقة");

    companion object {
        fun fromSeconds(seconds: Int): LockTimeoutOption =
            entries.find { it.seconds == seconds } ?: ONE_MINUTE
    }
}

/**
 * Smart Biometric & Device Credential App Lock state manager.
 *
 * - Stores lock preferences securely in [EncryptedSharedPreferences] (AES-256-SIV / AES-256-GCM).
 * - Monitors app background/foreground transitions via [ProcessLifecycleOwner] (`ON_STOP` / `ON_START`).
 * - Applies configurable grace period (`0`, `60`, `300`, `900` seconds) before locking.
 * - Supports sensitive-action biometric gating (viewing router passwords & exporting backups).
 */
class AppLockManager @VisibleForTesting internal constructor(
    context: Context,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    customPrefs: SharedPreferences? = null
) : LifecycleEventObserver {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var _usingEncryptedStorage: Boolean = customPrefs != null
    val isUsingEncryptedStorage: Boolean
        get() = _usingEncryptedStorage

    private val prefs: SharedPreferences by lazy {
        customPrefs ?: initEncryptedPrefs(appContext)
    }

    private val _isAppLockEnabled = MutableStateFlow(loadAppLockEnabled())
    val isAppLockEnabled: StateFlow<Boolean> = _isAppLockEnabled.asStateFlow()

    private val _lockTimeoutSeconds = MutableStateFlow(loadLockTimeoutSeconds())
    val lockTimeoutSeconds: StateFlow<Int> = _lockTimeoutSeconds.asStateFlow()

    private val _requireBiometricForSensitiveActions = MutableStateFlow(loadRequireSensitiveActions())
    val requireBiometricForSensitiveActions: StateFlow<Boolean> =
        _requireBiometricForSensitiveActions.asStateFlow()

    // Lock immediately on cold start if App Lock is already enabled
    private val _isLocked = MutableStateFlow(_isAppLockEnabled.value)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    @Volatile
    private var backgroundedAtMs: Long? = null

    private val isBiometricPromptActive = AtomicBoolean(false)
    private val lifecycleRegistered = AtomicBoolean(false)

    private fun openEncryptedPrefs(ctx: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(ctx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val encrypted = EncryptedSharedPreferences.create(
            ctx,
            ENCRYPTED_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        // Probe decryption health so corrupted KeyStore entries are detected immediately
        encrypted.getBoolean(KEY_APP_LOCK_ENABLED, false)
        return encrypted
    }

    private fun initEncryptedPrefs(ctx: Context): SharedPreferences {
        return try {
            val prefs = openEncryptedPrefs(ctx)
            _usingEncryptedStorage = true
            prefs
        } catch (_: Throwable) {
            // One-time recovery if KeyStore entry was invalidated during backup/restore or OS update
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    ctx.deleteSharedPreferences(ENCRYPTED_PREFS_NAME)
                } else {
                    java.io.File(ctx.applicationInfo.dataDir, "shared_prefs/$ENCRYPTED_PREFS_NAME.xml").delete()
                }
            }
            try {
                val recovered = openEncryptedPrefs(ctx)
                _usingEncryptedStorage = true
                recovered
            } catch (_: Throwable) {
                _usingEncryptedStorage = false
                ctx.getSharedPreferences(FALLBACK_PREFS_NAME, Context.MODE_PRIVATE)
            }
        }
    }

    private fun loadAppLockEnabled(): Boolean =
        runCatching { prefs.getBoolean(KEY_APP_LOCK_ENABLED, false) }.getOrDefault(false)

    private fun loadLockTimeoutSeconds(): Int = runCatching {
        val raw = prefs.getInt(KEY_LOCK_TIMEOUT_SECONDS, DEFAULT_TIMEOUT_SECONDS)
        if (raw in VALID_TIMEOUTS_SECONDS) raw else DEFAULT_TIMEOUT_SECONDS
    }.getOrDefault(DEFAULT_TIMEOUT_SECONDS)

    private fun loadRequireSensitiveActions(): Boolean =
        runCatching { prefs.getBoolean(KEY_REQUIRE_SENSITIVE_ACTIONS, false) }.getOrDefault(false)

    fun registerLifecycleObserver() {
        if (lifecycleRegistered.compareAndSet(false, true)) {
            runCatching {
                ProcessLifecycleOwner.get().lifecycle.addObserver(this)
            }.onFailure {
                lifecycleRegistered.set(false)
            }
        }
    }

    override fun onStateChanged(source: androidx.lifecycle.LifecycleOwner, event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_STOP -> onAppBackgrounded()
            Lifecycle.Event.ON_START -> onAppForegrounded()
            else -> Unit
        }
    }

    fun onAppBackgrounded() {
        if (!_isAppLockEnabled.value) return
        if (isBiometricPromptActive.get()) return
        if (backgroundedAtMs == null) {
            backgroundedAtMs = clockMs()
        }
    }

    fun onAppForegrounded() {
        val bgAt = backgroundedAtMs
        backgroundedAtMs = null
        if (!_isAppLockEnabled.value) {
            _isLocked.value = false
            return
        }
        if (isBiometricPromptActive.get()) return
        if (bgAt == null) return

        val elapsedSeconds = ((clockMs() - bgAt) / 1000L).coerceAtLeast(0L)
        val timeout = _lockTimeoutSeconds.value
        if (timeout <= 0 || elapsedSeconds >= timeout.toLong()) {
            _isLocked.value = true
        }
    }

    fun setAppLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, enabled).apply()
        _isAppLockEnabled.value = enabled
        backgroundedAtMs = null
        if (!enabled) {
            _isLocked.value = false
        }
    }

    fun setLockTimeoutSeconds(seconds: Int) {
        val normalized = if (seconds in VALID_TIMEOUTS_SECONDS) seconds else DEFAULT_TIMEOUT_SECONDS
        prefs.edit().putInt(KEY_LOCK_TIMEOUT_SECONDS, normalized).apply()
        _lockTimeoutSeconds.value = normalized
    }

    fun setRequireBiometricForSensitiveActions(required: Boolean) {
        prefs.edit().putBoolean(KEY_REQUIRE_SENSITIVE_ACTIONS, required).apply()
        _requireBiometricForSensitiveActions.value = required
    }

    fun unlock() {
        backgroundedAtMs = null
        isBiometricPromptActive.set(false)
        _isLocked.value = false
    }

    fun lockNow() {
        if (_isAppLockEnabled.value) {
            backgroundedAtMs = null
            _isLocked.value = true
        }
    }

    fun setBiometricPromptActive(active: Boolean) {
        isBiometricPromptActive.set(active)
    }

    fun checkBiometricCapability(ctx: Context = appContext): Int {
        return runCatching {
            BiometricManager.from(ctx).canAuthenticate(ALLOWED_AUTHENTICATORS)
        }.getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
    }

    fun isDeviceAuthenticationAvailable(ctx: Context = appContext): Boolean {
        return checkBiometricCapability(ctx) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun unavailableReasonArabic(status: Int): String = when (status) {
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
            "لم يتم تسجيل بصمة أو رمز قفل شاشة على هذا الجهاز. فعّل قفل الشاشة أو البصمة من إعدادات الهاتف أولاً."
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
            "هذا الجهاز لا يدعم المستشعر الحيوي أو قفل الشاشة الآمن."
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
            "مستشعر البصمة غير متاح حالياً، حاول مرة أخرى لاحقاً."
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
            "يتطلب مستشعر الأمان تحديثاً أمنياً للنظام."
        else ->
            "تعذر التحقق من توفر البصمة أو رمز قفل الهاتف على هذا الجهاز."
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit = {}
    ) {
        val capability = checkBiometricCapability(activity)
        if (capability != BiometricManager.BIOMETRIC_SUCCESS) {
            onError(unavailableReasonArabic(capability))
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        isBiometricPromptActive.set(true)

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                isBiometricPromptActive.set(false)
                backgroundedAtMs = null
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                isBiometricPromptActive.set(false)
                val msg = when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED ->
                        "تم إلغاء المصادقة — يمكنك المحاولة مرة أخرى."
                    BiometricPrompt.ERROR_LOCKOUT,
                    BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                        "تم إيقاف المحاولات مؤقتاً لكثرة المحاولات الخاطئة، استخدم رمز قفل الهاتف."
                    else ->
                        errString.toString().ifBlank { "تعذر إتمام المصادقة، حاول مجدداً." }
                }
                onError(msg)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // System prompt remains open for retry
            }
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
            .setConfirmationRequired(false)
            .build()

        try {
            BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
        } catch (t: Throwable) {
            isBiometricPromptActive.set(false)
            onError(t.localizedMessage ?: "تعذر فتح نافذة المصادقة الحيوية")
        }
    }

    /**
     * Gates sensitive operations (viewing router passwords / exporting backups) behind biometric
     * or device credential verification when [requireBiometricForSensitiveActions] is enabled.
     */
    fun runWithSensitiveActionAuth(
        context: Context,
        title: String,
        subtitle: String,
        onError: (String) -> Unit = {},
        onAuthorized: () -> Unit
    ) {
        if (!_requireBiometricForSensitiveActions.value) {
            onAuthorized()
            return
        }
        val activity = context.findActivity() as? FragmentActivity
        if (activity == null) {
            onError("تعذر فتح نافذة المصادقة الحيوية في السياق الحالي")
            return
        }
        authenticate(
            activity = activity,
            title = title,
            subtitle = subtitle,
            onSuccess = onAuthorized,
            onError = onError
        )
    }

    companion object {
        const val ENCRYPTED_PREFS_NAME = "sammikrotik_app_lock_secure_prefs"
        private const val FALLBACK_PREFS_NAME = "sammikrotik_app_lock_fallback_prefs"
        private const val KEY_APP_LOCK_ENABLED = "is_app_lock_enabled"
        private const val KEY_LOCK_TIMEOUT_SECONDS = "lock_timeout_seconds"
        private const val KEY_REQUIRE_SENSITIVE_ACTIONS = "require_biometric_sensitive_actions"

        const val DEFAULT_TIMEOUT_SECONDS = 60
        val VALID_TIMEOUTS_SECONDS = setOf(0, 60, 300, 900)

        const val ALLOWED_AUTHENTICATORS =
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL

        @Volatile
        private var instance: AppLockManager? = null

        fun getInstance(context: Context): AppLockManager {
            return instance ?: synchronized(this) {
                instance ?: AppLockManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
