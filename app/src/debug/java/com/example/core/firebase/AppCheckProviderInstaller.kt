package com.example.core.firebase

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

private const val TAG = "AppCheckDebugInstaller"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

internal object AppCheckProviderInstaller {

    fun install(context: Context, app: FirebaseApp, intent: Intent?): String {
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
        return "DEBUG"
    }

    fun readLocalDebugTokenHint(context: Context): String? {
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
