package com.example.core.firebase

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

object AppCheckDiagnostics {
    @Volatile
    var providerLabel: String = "UNINITIALIZED"
        internal set

    @Volatile
    var initError: String? = null
        internal set

    fun readLocalDebugTokenHint(context: Context): String? {
        if (!BuildConfig.DEBUG) return null
        return runCatching {
            val app = FirebaseApp.getApps(context).firstOrNull() ?: return@runCatching null
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX${app.persistenceKey}",
                Context.MODE_PRIVATE
            )
            prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}

/**
 * Configures Firebase App Check before Compose UI or ViewModels initialize Firebase services.
 * - Debug builds: synchronously persists launch-intent debug token (if provided) and installs DebugAppCheckProviderFactory.
 * - Release builds: installs RecaptchaAppCheckProviderFactory if `recaptcha_site_key` is configured,
 *   otherwise installs PlayIntegrityAppCheckProviderFactory for Google Play integrity attestation.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        val app = FirebaseInitializer.ensureInitialized(context)
            ?: if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            } else {
                FirebaseApp.getInstance()
            }

        if (app == null) {
            AppCheckDiagnostics.providerLabel = "NO_FIREBASE_APP"
            Log.e(TAG, "FirebaseApp unavailable; skipping App Check setup.")
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = app.persistenceKey
                val prefs = context.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret persisted synchronously.")
            } else {
                Log.d(TAG, "No debug token found in launch intent; installing DebugAppCheckProviderFactory.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            AppCheckDiagnostics.providerLabel = "DEBUG"
            AppCheckDiagnostics.initError = null
        } else {
            val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
            val siteKey = if (resId != 0) {
                runCatching { context.getString(resId) }.getOrNull().orEmpty().trim()
            } else {
                ""
            }

            if (siteKey.isNotBlank()) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                AppCheckDiagnostics.providerLabel = "RECAPTCHA"
                AppCheckDiagnostics.initError = null
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    PlayIntegrityAppCheckProviderFactory.getInstance()
                )
                AppCheckDiagnostics.providerLabel = "PLAY_INTEGRITY"
                AppCheckDiagnostics.initError = null
                Log.d(TAG, "PlayIntegrityAppCheckProviderFactory installed for release build.")
            }
        }
    } catch (e: Exception) {
        AppCheckDiagnostics.providerLabel = "INIT_ERROR"
        AppCheckDiagnostics.initError = e.message
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
