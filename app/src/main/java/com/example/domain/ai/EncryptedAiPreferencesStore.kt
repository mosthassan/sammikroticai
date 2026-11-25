package com.example.domain.ai

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Encrypted preference store for optional advanced AI settings using AES-256-SIV/GCM.
 * Standard app AI flows use Firebase AI Logic + App Check without requiring any user API keys.
 */
class EncryptedAiPreferencesStore(context: Context) {

    private val appContext = context.applicationContext ?: context

    private val prefs: SharedPreferences by lazy {
        createEncryptedPrefs() ?: appContext.getSharedPreferences(FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    private fun createEncryptedPrefs(): SharedPreferences? {
        return try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                ENCRYPTED_PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.w(TAG, "EncryptedSharedPreferences unavailable in current environment: ${e.message}")
            null
        }
    }

    fun loadSettings(): AiSettings {
        val provider = AiProvider.fromId(prefs.getString(KEY_PROVIDER, AiProvider.GEMINI.id))
        val rawModel = prefs.getString(KEY_MODEL, provider.defaultModel).orEmpty().ifBlank { provider.defaultModel }
        val rawFallback = prefs.getString(KEY_FALLBACK_MODEL, provider.defaultFallbackModel).orEmpty().ifBlank { provider.defaultFallbackModel }

        val resolvedModel = if (provider == AiProvider.GEMINI && FirebaseAiModelPolicy.isDeprecatedModel(rawModel)) {
            provider.defaultModel
        } else {
            rawModel
        }
        val resolvedFallback = if (provider == AiProvider.GEMINI && FirebaseAiModelPolicy.isDeprecatedModel(rawFallback)) {
            provider.defaultFallbackModel
        } else {
            rawFallback
        }

        return AiSettings(
            provider = provider,
            apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
            model = resolvedModel,
            fallbackModel = resolvedFallback,
            customBaseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty()
        )
    }

    fun saveSettings(settings: AiSettings) {
        prefs.edit()
            .putString(KEY_PROVIDER, settings.provider.id)
            .putString(KEY_API_KEY, settings.cleanApiKey)
            .putString(KEY_MODEL, settings.cleanModel.ifBlank { settings.provider.defaultModel })
            .putString(KEY_FALLBACK_MODEL, settings.cleanFallbackModel.ifBlank { settings.provider.defaultFallbackModel })
            .putString(KEY_BASE_URL, settings.customBaseUrl.trim())
            .apply()
    }

    fun clearApiKey() {
        prefs.edit().remove(KEY_API_KEY).apply()
    }

    companion object {
        private const val TAG = "EncryptedAiPrefs"
        private const val ENCRYPTED_PREFS_FILE = "sam_ai_encrypted_prefs"
        private const val FALLBACK_PREFS = "sam_ai_prefs_fallback"
        private const val KEY_PROVIDER = "ai_provider"
        private const val KEY_API_KEY = "ai_api_key"
        private const val KEY_MODEL = "ai_model"
        private const val KEY_FALLBACK_MODEL = "ai_fallback_model"
        private const val KEY_BASE_URL = "ai_base_url"
    }
}
