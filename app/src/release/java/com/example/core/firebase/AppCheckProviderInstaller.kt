package com.example.core.firebase

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckReleaseInstaller"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

internal object AppCheckProviderInstaller {

    @Suppress("UNUSED_PARAMETER")
    fun install(context: Context, app: FirebaseApp, intent: Intent?): String {
        val resId = context.resources.getIdentifier(RECAPTCHA_SITE_KEY_RES, "string", context.packageName)
        val siteKey = if (resId != 0) {
            runCatching { context.getString(resId) }.getOrNull().orEmpty().trim()
        } else {
            ""
        }

        return if (siteKey.isNotBlank()) {
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                RecaptchaAppCheckProviderFactory.getInstance(siteKey)
            )
            Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            "RECAPTCHA"
        } else {
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                PlayIntegrityAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "PlayIntegrityAppCheckProviderFactory installed for release build.")
            "PLAY_INTEGRITY"
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun readLocalDebugTokenHint(context: Context): String? = null
}
