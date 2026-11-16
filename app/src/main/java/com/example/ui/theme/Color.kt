package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

// ==========================================
// Official SAM MikroTik Brand Identity Constants
// (Technology Executive + Vibrant Logo Swoosh Green)
// ==========================================
val SamPrimaryBlue = Color(0xFF0B2D6B)      // Deep Royal Blue
val SamSecondaryBlue = Color(0xFF2E6FD8)    // Technical Blue
val SamAccentCyan = Color(0xFF00AEEF)       // Luminous Cyan
val SamAccentGreen = Color(0xFF65B32E)      // Logo Swoosh Vibrant Green

val SamDarkBackground = Color(0xFF0F172A)   // SAM Dark Canvas
val SamDarkSurface = Color(0xFF1E293B)      // SAM Dark Card Surface
val SamDarkElevated = Color(0xFF243247)     // SAM Dark Elevated Card
val SamDarkBorder = Color(0xFF334155)       // SAM Dark Border

val SamLightBackground = Color(0xFFF8FAFC)  // SAM Light Clean Canvas
val SamLightSurface = Color(0xFFFFFFFF)     // SAM Light Card Surface
val SamLightTextPrimary = Color(0xFF1F2937) // SAM Light Primary Text
val SamLightTextSecondary = Color(0xFF4B5563)

@Immutable
data class SamPalette(
    val canvas: Color,
    val surface: Color,
    val cardElevated: Color,
    val cardHighlight: Color,
    val border: Color,
    val borderGlow: Color,
    val borderSubtle: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val textTertiary: Color,
    val mikroTikCyan: Color,
    val mikroTikCyanGlow: Color,
    val mikroTikNavy: Color,
    val mikroTikNavyLight: Color,
    val mikroTikPrimary: Color,
    val mikroTikPrimaryDark: Color,
    val mikroTikTeal: Color,
    val statusOnline: Color,
    val statusOnlineBg: Color,
    val statusWarning: Color,
    val statusWarningBg: Color,
    val statusOffline: Color,
    val statusOfflineBg: Color,
    val statusDistributed: Color,
    val receiptGreen: Color,
    val paymentRed: Color,
    val investmentGold: Color,
    val assetPurple: Color,
    val equityBlue: Color,
    val aiGeminiPurple: Color,
    val aiGeminiBlue: Color,
    val brandCyanOnPrimary: Color,
    val brandCyanContainer: Color,
    val brandCyanOnContainer: Color,
    val brandBlueContainer: Color,
    val brandBlueOnContainer: Color
)

/**
 * Default Official SAM MikroTik Dark Palette (Executive Technology Navy + Cyan + Logo Green).
 */
val SamExecutiveDarkPalette = SamPalette(
    canvas = SamDarkBackground,
    surface = SamDarkSurface,
    cardElevated = SamDarkElevated,
    cardHighlight = Color(0xFF283A56),
    border = SamDarkBorder,
    borderGlow = SamAccentCyan,
    borderSubtle = Color(0xFF273549),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    textTertiary = Color(0xFF64748B),
    mikroTikCyan = SamAccentCyan,
    mikroTikCyanGlow = Color(0xFF38BDF8),
    mikroTikNavy = SamPrimaryBlue,
    mikroTikNavyLight = Color(0xFF163D82),
    mikroTikPrimary = SamSecondaryBlue,
    mikroTikPrimaryDark = SamPrimaryBlue,
    mikroTikTeal = Color(0xFF0D9488),
    statusOnline = SamAccentGreen,
    statusOnlineBg = Color(0xFF143318),
    statusWarning = Color(0xFFF59E0B),
    statusWarningBg = Color(0xFF451A03),
    statusOffline = Color(0xFFF43F5E),
    statusOfflineBg = Color(0xFF4C0519),
    statusDistributed = SamSecondaryBlue,
    receiptGreen = SamAccentGreen,
    paymentRed = Color(0xFFF43F5E),
    investmentGold = Color(0xFFFBBF24),
    assetPurple = Color(0xFFA78BFA),
    equityBlue = SamSecondaryBlue,
    aiGeminiPurple = Color(0xFFA855F7),
    aiGeminiBlue = SamAccentCyan,
    brandCyanOnPrimary = Color(0xFF041428),
    brandCyanContainer = SamPrimaryBlue,
    brandCyanOnContainer = Color(0xFFE0F2FE),
    brandBlueContainer = SamPrimaryBlue,
    brandBlueOnContainer = Color(0xFFDBEAFE)
)

/**
 * Official SAM MikroTik Clean Light Palette (Sun-friendly White Cards + Deep Royal Blue + Dark Slate Text).
 */
val SamExecutiveLightPalette = SamPalette(
    canvas = SamLightBackground,
    surface = SamLightSurface,
    cardElevated = SamLightSurface,
    cardHighlight = Color(0xFFEFF6FF),
    border = Color(0xFFCBD5E1),
    borderGlow = SamSecondaryBlue,
    borderSubtle = Color(0xFFE2E8F0),
    textPrimary = SamLightTextPrimary,
    textSecondary = SamLightTextSecondary,
    textMuted = Color(0xFF6B7280),
    textTertiary = Color(0xFF9CA3AF),
    mikroTikCyan = Color(0xFF0284C7),
    mikroTikCyanGlow = SamAccentCyan,
    mikroTikNavy = Color(0xFFEFF6FF),
    mikroTikNavyLight = Color(0xFFDBEAFE),
    mikroTikPrimary = SamSecondaryBlue,
    mikroTikPrimaryDark = SamPrimaryBlue,
    mikroTikTeal = Color(0xFF0F766E),
    statusOnline = Color(0xFF3E8E12),
    statusOnlineBg = Color(0xFFDCFCE7),
    statusWarning = Color(0xFFB45309),
    statusWarningBg = Color(0xFFFEF3C7),
    statusOffline = Color(0xFFDC2626),
    statusOfflineBg = Color(0xFFFEE2E2),
    statusDistributed = SamSecondaryBlue,
    receiptGreen = Color(0xFF3E8E12),
    paymentRed = Color(0xFFDC2626),
    investmentGold = Color(0xFFB45309),
    assetPurple = Color(0xFF7C3AED),
    equityBlue = SamPrimaryBlue,
    aiGeminiPurple = Color(0xFF7C3AED),
    aiGeminiBlue = Color(0xFF0284C7),
    brandCyanOnPrimary = Color(0xFFFFFFFF),
    brandCyanContainer = Color(0xFFE0F2FE),
    brandCyanOnContainer = SamPrimaryBlue,
    brandBlueContainer = Color(0xFFDBEAFE),
    brandBlueOnContainer = SamPrimaryBlue
)

/**
 * Legacy Classic Dark Palette preserved verbatim for existing users who prefer it.
 */
val ClassicDarkPalette = SamPalette(
    canvas = Color(0xFF090D16),
    surface = Color(0xFF111827),
    cardElevated = Color(0xFF162032),
    cardHighlight = Color(0xFF1E2D47),
    border = Color(0xFF263756),
    borderGlow = Color(0xFF38BDF8),
    borderSubtle = Color(0xFF1E293B),
    textPrimary = Color(0xFFF9FAFB),
    textSecondary = Color(0xFF9CA3AF),
    textMuted = Color(0xFF6B7280),
    textTertiary = Color(0xFF4B5563),
    mikroTikCyan = Color(0xFF00D4E6),
    mikroTikCyanGlow = Color(0xFF38BDF8),
    mikroTikNavy = Color(0xFF0B1426),
    mikroTikNavyLight = Color(0xFF142442),
    mikroTikPrimary = Color(0xFF0284C7),
    mikroTikPrimaryDark = Color(0xFF0369A1),
    mikroTikTeal = Color(0xFF0D9488),
    statusOnline = Color(0xFF10B981),
    statusOnlineBg = Color(0xFF064E3B),
    statusWarning = Color(0xFFF59E0B),
    statusWarningBg = Color(0xFF78350F),
    statusOffline = Color(0xFFF43F5E),
    statusOfflineBg = Color(0xFF881337),
    statusDistributed = Color(0xFF3B82F6),
    receiptGreen = Color(0xFF10B981),
    paymentRed = Color(0xFFF43F5E),
    investmentGold = Color(0xFFFBBF24),
    assetPurple = Color(0xFF8B5CF6),
    equityBlue = Color(0xFF3B82F6),
    aiGeminiPurple = Color(0xFFA855F7),
    aiGeminiBlue = Color(0xFF38BDF8),
    brandCyanOnPrimary = Color(0xFF070B14),
    brandCyanContainer = Color(0xFF0C243C),
    brandCyanOnContainer = Color(0xFFBAE6FD),
    brandBlueContainer = Color(0xFF1E3A8A),
    brandBlueOnContainer = Color(0xFFDBEAFE)
)

object SamThemeController {
    var activeMode: AppThemeMode by mutableStateOf(AppThemeMode.SAM_DARK)
    var palette: SamPalette by mutableStateOf(SamExecutiveDarkPalette)

    fun paletteFor(mode: AppThemeMode): SamPalette = when (mode) {
        AppThemeMode.SAM_DARK -> SamExecutiveDarkPalette
        AppThemeMode.SAM_LIGHT -> SamExecutiveLightPalette
        AppThemeMode.CLASSIC_DARK -> ClassicDarkPalette
    }

    fun applyMode(mode: AppThemeMode) {
        if (activeMode != mode || palette != paletteFor(mode)) {
            activeMode = mode
            palette = paletteFor(mode)
        }
    }
}

// ==========================================
// Snapshot-Backed Reactive Semantic Palette Getters
// Automatically recompose every screen on live Theme Switch
// ==========================================
val CyberDarkCanvas: Color get() = SamThemeController.palette.canvas
val CyberDarkSurface: Color get() = SamThemeController.palette.surface
val CyberDarkCardElevated: Color get() = SamThemeController.palette.cardElevated
val CyberCardHighlight: Color get() = SamThemeController.palette.cardHighlight
val CyberBorder: Color get() = SamThemeController.palette.border
val CyberBorderGlow: Color get() = SamThemeController.palette.borderGlow
val CyberBorderSubtle: Color get() = SamThemeController.palette.borderSubtle

// Brand & MikroTik Core Accents
val MikroTikCyan: Color get() = SamThemeController.palette.mikroTikCyan
val MikroTikCyanGlow: Color get() = SamThemeController.palette.mikroTikCyanGlow
val MikroTikNavy: Color get() = SamThemeController.palette.mikroTikNavy
val MikroTikNavyLight: Color get() = SamThemeController.palette.mikroTikNavyLight
val MikroTikPrimary: Color get() = SamThemeController.palette.mikroTikPrimary
val MikroTikPrimaryDark: Color get() = SamThemeController.palette.mikroTikPrimaryDark
val MikroTikTeal: Color get() = SamThemeController.palette.mikroTikTeal
val MikroTikLightBg = SamLightBackground
val MikroTikLightSurface = SamLightSurface
val MikroTikDarkBg: Color get() = CyberDarkCanvas
val MikroTikDarkSurface: Color get() = CyberDarkSurface

// Status & Real-time Telemetry
val StatusOnline: Color get() = SamThemeController.palette.statusOnline
val StatusOnlineBg: Color get() = SamThemeController.palette.statusOnlineBg
val StatusWarning: Color get() = SamThemeController.palette.statusWarning
val StatusWarningBg: Color get() = SamThemeController.palette.statusWarningBg
val StatusOffline: Color get() = SamThemeController.palette.statusOffline
val StatusOfflineBg: Color get() = SamThemeController.palette.statusOfflineBg
val StatusDistributed: Color get() = SamThemeController.palette.statusDistributed

// Financial & Ledger Tokens
val ReceiptGreen: Color get() = SamThemeController.palette.receiptGreen
val PaymentRed: Color get() = SamThemeController.palette.paymentRed
val InvestmentGold: Color get() = SamThemeController.palette.investmentGold
val AssetPurple: Color get() = SamThemeController.palette.assetPurple
val EquityBlue: Color get() = SamThemeController.palette.equityBlue

// Social & Integrations
val WhatsAppGreen = Color(0xFF25D366)
val WhatsAppDarkGreen = Color(0xFF075E54)

// AI & Intelligence Accents
val AiGeminiPurple: Color get() = SamThemeController.palette.aiGeminiPurple
val AiGeminiBlue: Color get() = SamThemeController.palette.aiGeminiBlue
val AiGeminiGradientStart = Color(0xFF8B5CF6)
val AiGeminiGradientEnd = Color(0xFF06B6D4)

// High-contrast Typography Tokens
val TextPrimaryDark: Color get() = SamThemeController.palette.textPrimary
val TextSecondaryDark: Color get() = SamThemeController.palette.textSecondary
val TextMutedDark: Color get() = SamThemeController.palette.textMuted
val TextTertiaryDark: Color get() = SamThemeController.palette.textTertiary

// Compatibility Tokens
val BrandCyanPrimary: Color get() = MikroTikCyan
val BrandCyanOnPrimary: Color get() = SamThemeController.palette.brandCyanOnPrimary
val BrandCyanContainer: Color get() = SamThemeController.palette.brandCyanContainer
val BrandCyanOnContainer: Color get() = SamThemeController.palette.brandCyanOnContainer

val BrandBlueSecondary: Color get() = MikroTikPrimary
val BrandBlueOnSecondary = Color(0xFFFFFFFF)
val BrandBlueContainer: Color get() = SamThemeController.palette.brandBlueContainer
val BrandBlueOnContainer: Color get() = SamThemeController.palette.brandBlueOnContainer

val SemanticIncomeGreen: Color get() = StatusOnline
val SemanticIncomeGreenDark: Color get() = StatusOnlineBg
val SemanticIncomeGreenLight = Color(0xFFD1FAE5)

val SemanticExpenseRed: Color get() = PaymentRed
val SemanticExpenseRedDark: Color get() = StatusOfflineBg
val SemanticExpenseRedLight = Color(0xFFFEE2E2)

val SemanticWarningAmber: Color get() = StatusWarning
val SemanticWarningAmberDark: Color get() = StatusWarningBg
val SemanticWarningAmberLight = Color(0xFFFEF3C7)

val DarkBackground: Color get() = CyberDarkCanvas
val DarkSurface: Color get() = CyberDarkSurface
val DarkSurfaceVariant: Color get() = CyberDarkCardElevated
val DarkSurfaceBorder: Color get() = CyberBorder
val DarkOnBackground: Color get() = TextPrimaryDark
val DarkOnSurface: Color get() = TextPrimaryDark
val DarkOnSurfaceVariant: Color get() = TextSecondaryDark

val LightBackground = SamLightBackground
val LightSurface = SamLightSurface
val LightSurfaceVariant = Color(0xFFF1F5F9)
val LightSurfaceBorder = Color(0xFFCBD5E1)
val LightOnBackground = SamLightTextPrimary
val LightOnSurface = SamLightTextPrimary
val LightOnSurfaceVariant = SamLightTextSecondary
