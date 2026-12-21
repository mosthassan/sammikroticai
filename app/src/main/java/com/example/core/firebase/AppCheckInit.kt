package com.example.core.firebase

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "AppCheckInit"

object AppCheckDiagnostics {
    @Volatile
    var providerLabel: String = "UNINITIALIZED"
        internal set

    @Volatile
    var initError: String? = null
        internal set

    fun readLocalDebugTokenHint(context: Context): String? {
        return AppCheckProviderInstaller.readLocalDebugTokenHint(context)
    }
}

/**
 * Configures Firebase App Check before Compose UI or ViewModels initialize Firebase services.
 * Uses build-type specific [AppCheckProviderInstaller] so `firebase-appcheck-debug` is strictly
 * excluded from release builds.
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

        val label = AppCheckProviderInstaller.install(context, app, intent)
        AppCheckDiagnostics.providerLabel = label
        AppCheckDiagnostics.initError = null
    } catch (e: Exception) {
        AppCheckDiagnostics.providerLabel = "INIT_ERROR"
        AppCheckDiagnostics.initError = e.message
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
