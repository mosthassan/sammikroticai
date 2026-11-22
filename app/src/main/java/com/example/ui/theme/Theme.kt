package com.example.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowCompat

val LocalAppThemeMode = compositionLocalOf { AppThemeMode.SAM_DARK }
val LocalSamPalette = compositionLocalOf { SamExecutiveDarkPalette }

private val SamExecutiveDarkColorScheme = darkColorScheme(
    primary = SamAccentCyan,
    onPrimary = Color(0xFF041428),
    primaryContainer = SamPrimaryBlue,
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = SamSecondaryBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF163D82),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = SamAccentGreen,
    onTertiary = Color(0xFF071A06),
    background = SamDarkBackground,
    onBackground = Color(0xFFF8FAFC),
    surface = SamDarkSurface,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = SamDarkElevated,
    onSurfaceVariant = Color(0xFFCBD5E1),
    outline = SamDarkBorder,
    outlineVariant = Color(0xFF273549),
    error = Color(0xFFF43F5E),
    onError = Color.White,
    errorContainer = Color(0xFF4C0519),
    onErrorContainer = Color(0xFFFFD1DC)
)

private val SamExecutiveLightColorScheme = lightColorScheme(
    primary = SamPrimaryBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = SamPrimaryBlue,
    secondary = SamSecondaryBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = SamPrimaryBlue,
    tertiary = Color(0xFF3E8E12),
    onTertiary = Color.White,
    background = SamLightBackground,
    onBackground = SamLightTextPrimary,
    surface = SamLightSurface,
    onSurface = SamLightTextPrimary,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = SamLightTextSecondary,
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val ClassicDarkColorScheme = darkColorScheme(
    primary = Color(0xFF00D4E6),
    onPrimary = Color(0xFF090D16),
    primaryContainer = Color(0xFF0C243C),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF132A4A),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFF10B981),
    onTertiary = Color(0xFF052E16),
    background = Color(0xFF090D16),
    onBackground = Color(0xFFF9FAFB),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFF9FAFB),
    surfaceVariant = Color(0xFF162032),
    onSurfaceVariant = Color(0xFF9CA3AF),
    outline = Color(0xFF263756),
    outlineVariant = Color(0xFF1E293B),
    error = Color(0xFFF43F5E),
    onError = Color.White,
    errorContainer = Color(0xFF4C0519),
    onErrorContainer = Color(0xFFFFD1DC)
)

fun colorSchemeForMode(mode: AppThemeMode): ColorScheme = when (mode) {
    AppThemeMode.SAM_DARK -> SamExecutiveDarkColorScheme
    AppThemeMode.SAM_LIGHT -> SamExecutiveLightColorScheme
    AppThemeMode.CLASSIC_DARK -> ClassicDarkColorScheme
}

@Composable
fun SamMikrotikTheme(
    themeMode: AppThemeMode? = null,
    darkTheme: Boolean = true,
    layoutDirection: LayoutDirection = LayoutDirection.Rtl,
    content: @Composable () -> Unit
) {
    val resolvedMode = themeMode ?: if (darkTheme) AppThemeMode.SAM_DARK else AppThemeMode.SAM_LIGHT
    val resolvedPalette = SamThemeController.paletteFor(resolvedMode)
    SamThemeController.applyMode(resolvedMode)

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(view, resolvedMode.isDark) {
            val componentActivity = view.context.findComponentActivity()
            if (componentActivity != null) {
                val barStyle = if (resolvedMode.isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                componentActivity.enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }
            val window = (componentActivity ?: view.context.findActivity())?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !resolvedMode.isDark
                controller.isAppearanceLightNavigationBars = !resolvedMode.isDark
            }
        }
    }

    val colorScheme = colorSchemeForMode(resolvedMode)

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalAppThemeMode provides resolvedMode,
        LocalSamPalette provides resolvedPalette
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
