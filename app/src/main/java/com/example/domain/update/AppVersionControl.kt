package com.example.domain.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.Keep

/**
 * Remote Force Update configuration loaded from Firestore document `app_config/version_control`.
 */
@Keep
data class AppVersionControlConfig(
    val minRequiredVersionCode: Long = 0L,
    val latestVersionCode: Long = 0L,
    val forceUpdateEnabled: Boolean = false,
    val updateTitle: String = DEFAULT_TITLE_AR,
    val updateMessage: String = DEFAULT_MESSAGE_AR,
    val playStoreUrl: String = DEFAULT_MARKET_URL,
    val lastSyncedAtEpochMs: Long = 0L
) {
    /**
     * Returns true ONLY when force update is explicitly enabled AND [currentVersionCode]
     * is strictly below a positive [minRequiredVersionCode].
     */
    fun isForceUpdateRequired(currentVersionCode: Long): Boolean {
        return forceUpdateEnabled &&
            minRequiredVersionCode > 0L &&
            currentVersionCode < minRequiredVersionCode
    }

    /**
     * Returns true when a newer Play Store release exists without strictly blocking usage.
     */
    fun isOptionalUpdateAvailable(currentVersionCode: Long): Boolean {
        return !isForceUpdateRequired(currentVersionCode) &&
            latestVersionCode > currentVersionCode
    }

    fun toMap(): Map<String, Any> = mapOf(
        FIELD_MIN_REQUIRED_VERSION_CODE to minRequiredVersionCode,
        FIELD_LATEST_VERSION_CODE to latestVersionCode,
        FIELD_FORCE_UPDATE_ENABLED to forceUpdateEnabled,
        FIELD_UPDATE_TITLE to updateTitle,
        FIELD_UPDATE_MESSAGE to updateMessage,
        FIELD_PLAY_STORE_URL to playStoreUrl,
        FIELD_LAST_SYNCED_AT to lastSyncedAtEpochMs
    )

    companion object {
        const val COLLECTION_NAME = "app_config"
        const val DOCUMENT_ID = "version_control"
        const val DOCUMENT_PATH = "$COLLECTION_NAME/$DOCUMENT_ID"

        const val DEFAULT_PACKAGE_NAME = "com.samtecai.sammikrotic"
        const val DEFAULT_MARKET_URL = "market://details?id=$DEFAULT_PACKAGE_NAME"
        const val DEFAULT_WEB_PLAY_URL = "https://play.google.com/store/apps/details?id=$DEFAULT_PACKAGE_NAME"

        const val DEFAULT_TITLE_AR = "تحديث مهم مطلوب"
        const val DEFAULT_MESSAGE_AR =
            "يتوفر إصدار جديد من تطبيق SamMikrotik يتضمن تحسينات أساسية وتحديثات أمنية. يرجى التحديث الآن للمتابعة."

        const val FIELD_MIN_REQUIRED_VERSION_CODE = "minRequiredVersionCode"
        const val FIELD_LATEST_VERSION_CODE = "latestVersionCode"
        const val FIELD_FORCE_UPDATE_ENABLED = "forceUpdateEnabled"
        const val FIELD_UPDATE_TITLE = "updateTitle"
        const val FIELD_UPDATE_MESSAGE = "updateMessage"
        const val FIELD_PLAY_STORE_URL = "playStoreUrl"
        const val FIELD_LAST_SYNCED_AT = "lastSyncedAtEpochMs"

        fun fromMap(
            map: Map<String, Any?>,
            syncedAtEpochMs: Long = System.currentTimeMillis()
        ): AppVersionControlConfig {
            val minCode = parseLong(map[FIELD_MIN_REQUIRED_VERSION_CODE])
            val latestCode = parseLong(map[FIELD_LATEST_VERSION_CODE])
            val forceEnabled = parseBoolean(map[FIELD_FORCE_UPDATE_ENABLED])
            val title = (map[FIELD_UPDATE_TITLE] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_TITLE_AR
            val message = (map[FIELD_UPDATE_MESSAGE] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_MESSAGE_AR
            val rawUrl = (map[FIELD_PLAY_STORE_URL] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_MARKET_URL
            val safeUrl = if (isAllowedStoreUrl(rawUrl)) rawUrl else DEFAULT_MARKET_URL

            return AppVersionControlConfig(
                minRequiredVersionCode = minCode.coerceAtLeast(0L),
                latestVersionCode = latestCode.coerceAtLeast(0L),
                forceUpdateEnabled = forceEnabled,
                updateTitle = title,
                updateMessage = message,
                playStoreUrl = safeUrl,
                lastSyncedAtEpochMs = syncedAtEpochMs
            )
        }

        fun isAllowedStoreUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return false
            if (uri.userInfo != null) return false
            val scheme = uri.scheme?.lowercase(java.util.Locale.US) ?: return false
            val host = uri.host?.lowercase(java.util.Locale.US) ?: return false
            val path = uri.path.orEmpty()
            val id = uri.getQueryParameter("id")?.trim().orEmpty()
            if (id != DEFAULT_PACKAGE_NAME) return false
            return when (scheme) {
                "market" -> host == "details" && path.isEmpty() && uri.port == -1
                "https" -> host == "play.google.com" &&
                    path == "/store/apps/details" &&
                    (uri.port == -1 || uri.port == 443)
                else -> false
            }
        }

        private fun parseLong(raw: Any?): Long = when (raw) {
            is Long -> raw
            is Int -> raw.toLong()
            is Double -> raw.toLong()
            is Float -> raw.toLong()
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull() ?: 0L
            else -> 0L
        }

        private fun parseBoolean(raw: Any?): Boolean = when (raw) {
            is Boolean -> raw
            is String -> raw.trim().equals("true", ignoreCase = true) || raw.trim() == "1"
            is Number -> raw.toInt() != 0
            else -> false
        }
    }
}

/**
 * Safely launches Google Play Store (preferring `market://` intent with automatic HTTPS fallback).
 */
object AppStoreLauncher {

    /**
     * Returns ordered candidate URLs to open (never allowing unsafe intent schemes).
     */
    fun resolveStoreLaunchChain(configuredUrl: String): List<String> {
        val clean = configuredUrl.trim()
        val primary = if (clean.isNotEmpty() && AppVersionControlConfig.isAllowedStoreUrl(clean)) {
            clean
        } else {
            AppVersionControlConfig.DEFAULT_MARKET_URL
        }
        val candidates = mutableListOf(primary)
        if (!primary.equals(AppVersionControlConfig.DEFAULT_WEB_PLAY_URL, ignoreCase = true)) {
            candidates.add(AppVersionControlConfig.DEFAULT_WEB_PLAY_URL)
        }
        return candidates
    }

    fun openStore(context: Context, configuredUrl: String): Boolean {
        val candidates = resolveStoreLaunchChain(configuredUrl)
        for (url in candidates) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Fall through to HTTPS Play Store URL
            } catch (_: Exception) {
                // Fall through to HTTPS Play Store URL
            }
        }
        Toast.makeText(
            context,
            "تعذر فتح متجر Google Play تلقائياً. يرجى البحث عن SamMikrotik وتحديثه.",
            Toast.LENGTH_LONG
        ).show()
        return false
    }
}
