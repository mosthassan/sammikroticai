package com.example.sam

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.BrandCyanPrimary
import com.example.ui.theme.CairoFontFamily
import com.example.ui.theme.ClassicDarkPalette
import com.example.ui.theme.CyberDarkCanvas
import com.example.ui.theme.CyberDarkSurface
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.InterNumericStyle
import com.example.ui.theme.SamAccentCyan
import com.example.ui.theme.SamAccentGreen
import com.example.ui.theme.SamExecutiveDarkPalette
import com.example.ui.theme.SamExecutiveLightPalette
import com.example.ui.theme.SamPrimaryBlue
import com.example.ui.theme.SamSecondaryBlue
import com.example.ui.theme.SamThemeController
import com.example.ui.theme.StatusOnline
import com.example.ui.theme.TextPrimaryDark
import com.example.ui.theme.ThemePreferencesRepository
import com.example.ui.theme.Typography
import com.example.ui.theme.colorSchemeForMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class SamThemeAndBrandTest {

    @After
    fun resetThemeController() {
        SamThemeController.applyMode(AppThemeMode.SAM_DARK)
    }

    @Test
    fun officialSamBrandConstantsMatchIdentitySpec() {
        assertEquals(Color(0xFF0B2D6B), SamPrimaryBlue)
        assertEquals(Color(0xFF2E6FD8), SamSecondaryBlue)
        assertEquals(Color(0xFF00AEEF), SamAccentCyan)
        assertEquals(Color(0xFF65B32E), SamAccentGreen)
    }

    @Test
    fun palettesAndReactiveGettersSwitchCleanlyAcrossAllThreeModes() {
        // Default SAM Dark (#0F172A canvas, #1E293B surface)
        SamThemeController.applyMode(AppThemeMode.SAM_DARK)
        assertEquals(SamExecutiveDarkPalette, SamThemeController.palette)
        assertEquals(Color(0xFF0F172A), CyberDarkCanvas)
        assertEquals(Color(0xFF1E293B), CyberDarkSurface)
        assertEquals(SamAccentCyan, BrandCyanPrimary)
        assertEquals(SamAccentGreen, StatusOnline)
        assertTrue(AppThemeMode.SAM_DARK.isDark)

        // SAM Light (#F8FAFC canvas, #FFFFFF surface, #1F2937 primary text)
        SamThemeController.applyMode(AppThemeMode.SAM_LIGHT)
        assertEquals(SamExecutiveLightPalette, SamThemeController.palette)
        assertEquals(Color(0xFFF8FAFC), CyberDarkCanvas)
        assertEquals(Color(0xFFFFFFFF), CyberDarkSurface)
        assertEquals(Color(0xFF1F2937), TextPrimaryDark)
        assertFalse(AppThemeMode.SAM_LIGHT.isDark)

        // Classic Dark (#090D16 canvas, #111827 surface, #00D4E6 cyan)
        SamThemeController.applyMode(AppThemeMode.CLASSIC_DARK)
        assertEquals(ClassicDarkPalette, SamThemeController.palette)
        assertEquals(Color(0xFF090D16), CyberDarkCanvas)
        assertEquals(Color(0xFF111827), CyberDarkSurface)
        assertEquals(Color(0xFF00D4E6), BrandCyanPrimary)
        assertTrue(AppThemeMode.CLASSIC_DARK.isDark)

        // Material ColorScheme alignment check
        assertEquals(Color(0xFF0F172A), colorSchemeForMode(AppThemeMode.SAM_DARK).background)
        assertEquals(Color(0xFFF8FAFC), colorSchemeForMode(AppThemeMode.SAM_LIGHT).background)
        assertEquals(Color(0xFF090D16), colorSchemeForMode(AppThemeMode.CLASSIC_DARK).background)
    }

    @Test
    fun themePreferencesPersistAndRestoreSelectedThemeViaDataStore() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val repo = ThemePreferencesRepository(context)

        // Initially defaults to SAM_DARK
        assertEquals(AppThemeMode.SAM_DARK, repo.getInitialThemeMode())
        assertEquals(AppThemeMode.SAM_DARK, repo.themeModeFlow.first())

        // Switch to SAM_LIGHT
        repo.setThemeMode(AppThemeMode.SAM_LIGHT)
        assertEquals(AppThemeMode.SAM_LIGHT, repo.getInitialThemeMode())
        assertEquals(AppThemeMode.SAM_LIGHT, repo.themeModeFlow.first())
        assertEquals(Color(0xFFF8FAFC), CyberDarkCanvas)

        // Switch to CLASSIC_DARK
        repo.setThemeMode(AppThemeMode.CLASSIC_DARK)
        assertEquals(AppThemeMode.CLASSIC_DARK, repo.getInitialThemeMode())
        assertEquals(AppThemeMode.CLASSIC_DARK, repo.themeModeFlow.first())
        assertEquals(Color(0xFF090D16), CyberDarkCanvas)

        // Switch back to SAM_DARK
        repo.setThemeMode(AppThemeMode.SAM_DARK)
        assertEquals(AppThemeMode.SAM_DARK, repo.getInitialThemeMode())
        assertEquals(AppThemeMode.SAM_DARK, repo.themeModeFlow.first())
    }

    @Test
    fun typographyConfiguresCairoAndInterFontFamilies() {
        assertEquals(CairoFontFamily, Typography.headlineMedium.fontFamily)
        assertEquals(CairoFontFamily, Typography.bodyLarge.fontFamily)
        assertEquals(InterFontFamily, InterNumericStyle.fontFamily)
        assertEquals("tnum", InterNumericStyle.fontFeatureSettings)
    }

    @Test
    fun appBrandReflectsSamMikrotikOfficialTagline() {
        assertEquals("SAM MikroTik", com.example.AppBrand.NAME)
        assertEquals("منصة إدارة متكاملة لشركات ومزودي خدمات الإنترنت", com.example.AppBrand.TAGLINE)
    }
}
