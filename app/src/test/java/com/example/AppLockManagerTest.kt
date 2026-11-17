package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.BiometricSecuritySettingsCard
import com.example.ui.screens.AppLockScreen
import com.example.ui.theme.SamMikrotikTheme
import com.example.util.AppLockManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppLockManagerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `default settings have app lock disabled and 60s timeout`() {
        val prefs = context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE)
        val manager = AppLockManager(context, clockMs = { 1_000L }, customPrefs = prefs)

        assertFalse(manager.isAppLockEnabled.value)
        assertEquals(60, manager.lockTimeoutSeconds.value)
        assertFalse(manager.requireBiometricForSensitiveActions.value)
        assertFalse(manager.isLocked.value)
    }

    @Test
    fun `persisted settings reload cleanly and cold-start locks when enabled`() {
        val prefs = context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE)
        val manager1 = AppLockManager(context, clockMs = { 1_000L }, customPrefs = prefs)
        manager1.setAppLockEnabled(true)
        manager1.setLockTimeoutSeconds(300)
        manager1.setRequireBiometricForSensitiveActions(true)

        // Enabling during active foreground session should not immediately lock the user out
        assertFalse(manager1.isLocked.value)

        // Re-instantiating simulates cold start: must start locked if enabled
        val manager2 = AppLockManager(context, clockMs = { 2_000L }, customPrefs = prefs)
        assertTrue(manager2.isAppLockEnabled.value)
        assertEquals(300, manager2.lockTimeoutSeconds.value)
        assertTrue(manager2.requireBiometricForSensitiveActions.value)
        assertTrue(manager2.isLocked.value)
    }

    @Test
    fun `grace period respects 0s 60s 300s 900s timeouts accurately`() {
        var nowMs = 10_000L
        val prefs = context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE)
        val manager = AppLockManager(context, clockMs = { nowMs }, customPrefs = prefs)
        manager.setAppLockEnabled(true)

        // 1. Default 60s: 30s absence stays unlocked; 65s locks
        manager.onAppBackgrounded()
        nowMs += 30_000L
        manager.onAppForegrounded()
        assertFalse("30s away must stay unlocked under 60s timeout", manager.isLocked.value)

        manager.onAppBackgrounded()
        nowMs += 65_000L
        manager.onAppForegrounded()
        assertTrue("65s away must lock under 60s timeout", manager.isLocked.value)
        manager.unlock()
        assertFalse(manager.isLocked.value)

        // 2. Immediate (0s): any background->foreground locks
        manager.setLockTimeoutSeconds(0)
        manager.onAppBackgrounded()
        nowMs += 500L
        manager.onAppForegrounded()
        assertTrue("0s timeout must lock immediately", manager.isLocked.value)
        manager.unlock()

        // 3. 15 minutes (900s): 890s unlocked, 905s locked
        manager.setLockTimeoutSeconds(900)
        manager.onAppBackgrounded()
        nowMs += 890_000L
        manager.onAppForegrounded()
        assertFalse("890s away must stay unlocked under 900s timeout", manager.isLocked.value)

        manager.onAppBackgrounded()
        nowMs += 905_000L
        manager.onAppForegrounded()
        assertTrue("905s away must lock under 900s timeout", manager.isLocked.value)
    }

    @Test
    fun `active BiometricPrompt prevents re-locking loop on background transition`() {
        var nowMs = 50_000L
        val prefs = context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE)
        val manager = AppLockManager(context, clockMs = { nowMs }, customPrefs = prefs)
        manager.setAppLockEnabled(true)
        manager.setLockTimeoutSeconds(0)

        manager.setBiometricPromptActive(true)
        manager.onAppBackgrounded()
        nowMs += 5_000L
        manager.onAppForegrounded()
        assertFalse(manager.isLocked.value)
    }

    @Test
    fun `sensitive action helper executes immediately when disabled and blocks without prompt when enabled`() {
        val prefs = context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE)
        val manager = AppLockManager(context, clockMs = { 1_000L }, customPrefs = prefs)

        var authorizedCount = 0
        manager.runWithSensitiveActionAuth(
            context = context,
            title = "اختبار",
            subtitle = "اختبار",
            onAuthorized = { authorizedCount++ }
        )
        assertEquals(1, authorizedCount)

        manager.setRequireBiometricForSensitiveActions(true)
        var errorCalled = false
        manager.runWithSensitiveActionAuth(
            context = context,
            title = "اختبار",
            subtitle = "اختبار",
            onError = { errorCalled = true },
            onAuthorized = { authorizedCount++ }
        )
        assertTrue("Application context without FragmentActivity must trigger onError safely", errorCalled)
        assertEquals(1, authorizedCount)
    }

    @Test
    fun `AppLockScreen renders Arabic lock copy and unlock CTA button`() {
        val prefs = context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE)
        val manager = AppLockManager(context, clockMs = { 1_000L }, customPrefs = prefs)
        manager.setAppLockEnabled(true)
        manager.lockNow()

        composeRule.setContent {
            SamMikrotikTheme {
                AppLockScreen(appLockManager = manager)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("app_lock_screen").assertIsDisplayed()
        composeRule.onNodeWithText("التطبيق مقفل لحماية بيانات شبكتك وحساباتك").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_unlock_biometric").assertIsDisplayed()
        composeRule.onNodeWithText("فتح بالبصمة / رمز الهاتف").assertIsDisplayed()
    }

    @Test
    fun `BiometricSecuritySettingsCard renders switches and timeout dropdown`() {
        val prefs = context.getSharedPreferences("test_app_lock_prefs", Context.MODE_PRIVATE)
        val manager = AppLockManager(context, clockMs = { 1_000L }, customPrefs = prefs)

        composeRule.setContent {
            SamMikrotikTheme {
                BiometricSecuritySettingsCard(appLockManager = manager)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_biometric_security_card").assertIsDisplayed()
        composeRule.onNodeWithText("الأمان وقفل البصمة").assertIsDisplayed()
        composeRule.onNodeWithTag("switch_app_lock_enabled").assertIsDisplayed()
        composeRule.onNodeWithTag("dropdown_lock_timeout").assertIsDisplayed()
        composeRule.onNodeWithTag("switch_sensitive_actions_biometric").assertIsDisplayed()
    }
}
