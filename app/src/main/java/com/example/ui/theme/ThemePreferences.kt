package com.example.ui.theme

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class AppThemeMode(
    val storageKey: String,
    val titleAr: String,
    val subtitleAr: String,
    val badgeAr: String,
    val isDark: Boolean
) {
    SAM_DARK(
        storageKey = "sam_dark",
        titleAr = "هوية SAM الرسمية (داكن)",
        subtitleAr = "الوضع الليلي الفاخر بخلفية كحلية عميقة وتدرجات السماوي والأخضر",
        badgeAr = "افتراضي",
        isDark = true
    ),
    SAM_LIGHT(
        storageKey = "sam_light",
        titleAr = "هوية SAM الرسمية (فاتح)",
        subtitleAr = "الوضع النهاري النظيف ببطاقات بيضاء مريحة للاستخدام الميداني وتحت الشمس",
        badgeAr = "نهاري",
        isDark = false
    ),
    CLASSIC_DARK(
        storageKey = "classic_dark",
        titleAr = "المظهر الكلاسيكي السابق",
        subtitleAr = "الثيم السيبراني العميق السابق لمن اعتاد على الألوان الكلاسيكية",
        badgeAr = "كلاسيكي",
        isDark = true
    );

    companion object {
        fun fromStorageKey(key: String?): AppThemeMode {
            return entries.firstOrNull { it.storageKey == key } ?: SAM_DARK
        }
    }
}

private val Context.samThemeDataStore by preferencesDataStore(name = "sam_theme_preferences")

class ThemePreferencesRepository(private val context: Context) {

    private val appContext = context.applicationContext
    private val themeKey = stringPreferencesKey("selected_app_theme_mode")
    private val bootCachePrefs by lazy {
        appContext.getSharedPreferences(BOOT_CACHE_PREFS, Context.MODE_PRIVATE)
    }

    val themeModeFlow: Flow<AppThemeMode> = appContext.samThemeDataStore.data.map { prefs ->
        val mode = AppThemeMode.fromStorageKey(prefs[themeKey])
        mode
    }

    fun getInitialThemeMode(): AppThemeMode {
        val cached = bootCachePrefs.getString(KEY_BOOT_CACHE_THEME, null)
        return AppThemeMode.fromStorageKey(cached)
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        SamThemeController.applyMode(mode)
        bootCachePrefs.edit().putString(KEY_BOOT_CACHE_THEME, mode.storageKey).apply()
        appContext.samThemeDataStore.edit { prefs ->
            prefs[themeKey] = mode.storageKey
        }
    }

    companion object {
        private const val BOOT_CACHE_PREFS = "sam_theme_boot_cache"
        private const val KEY_BOOT_CACHE_THEME = "selected_app_theme_mode"
    }
}
