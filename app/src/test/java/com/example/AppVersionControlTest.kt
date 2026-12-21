package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.update.AppVersionControlManager
import com.example.domain.update.AppStoreLauncher
import com.example.domain.update.AppVersionControlConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppVersionControlTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("sammikrotik_version_control_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `isForceUpdateRequired enforces version strictly when enabled`() {
        val disabled = AppVersionControlConfig(
            minRequiredVersionCode = 25L,
            latestVersionCode = 30L,
            forceUpdateEnabled = false
        )
        assertFalse(disabled.isForceUpdateRequired(18L))
        assertTrue(disabled.isOptionalUpdateAvailable(18L))

        val enabledNeedsUpdate = disabled.copy(forceUpdateEnabled = true)
        assertTrue(enabledNeedsUpdate.isForceUpdateRequired(18L))
        assertTrue(enabledNeedsUpdate.isForceUpdateRequired(24L))
        assertFalse(enabledNeedsUpdate.isForceUpdateRequired(25L))
        assertFalse(enabledNeedsUpdate.isForceUpdateRequired(30L))
        assertFalse(enabledNeedsUpdate.isOptionalUpdateAvailable(18L))
        assertTrue(enabledNeedsUpdate.isOptionalUpdateAvailable(25L))

        val zeroMin = AppVersionControlConfig(
            minRequiredVersionCode = 0L,
            forceUpdateEnabled = true
        )
        assertFalse(zeroMin.isForceUpdateRequired(1L))
    }

    @Test
    fun `fromMap parses Int, Long, Double, String types and guards unsafe URLs`() {
        val parsed = AppVersionControlConfig.fromMap(
            mapOf(
                "minRequiredVersionCode" to 20,
                "latestVersionCode" to 22.0,
                "forceUpdateEnabled" to "true",
                "updateTitle" to "تحديث أمني عاجل",
                "updateMessage" to "يرجى التحديث الآن.",
                "playStoreUrl" to "javascript:alert(1)"
            ),
            syncedAtEpochMs = 1_234L
        )
        assertEquals(20L, parsed.minRequiredVersionCode)
        assertEquals(22L, parsed.latestVersionCode)
        assertTrue(parsed.forceUpdateEnabled)
        assertEquals("تحديث أمني عاجل", parsed.updateTitle)
        assertEquals("يرجى التحديث الآن.", parsed.updateMessage)
        assertEquals(AppVersionControlConfig.DEFAULT_MARKET_URL, parsed.playStoreUrl)
        assertEquals(1_234L, parsed.lastSyncedAtEpochMs)
    }

    @Test
    fun `AppStoreLauncher always provides HTTPS fallback after market intent`() {
        val chain = AppStoreLauncher.resolveStoreLaunchChain(AppVersionControlConfig.DEFAULT_MARKET_URL)
        assertEquals(2, chain.size)
        assertEquals(AppVersionControlConfig.DEFAULT_MARKET_URL, chain[0])
        assertEquals(AppVersionControlConfig.DEFAULT_WEB_PLAY_URL, chain[1])

        val unsafeChain = AppStoreLauncher.resolveStoreLaunchChain("intent://evil")
        assertEquals(AppVersionControlConfig.DEFAULT_MARKET_URL, unsafeChain[0])
        assertEquals(AppVersionControlConfig.DEFAULT_WEB_PLAY_URL, unsafeChain[1])
    }

    @Test
    fun `manager caches config locally and never blocks healthy version when offline`() = runTest {
        var now = 1_000L
        var result: AppVersionControlManager.RemoteFetchResult =
            AppVersionControlManager.RemoteFetchResult.Error(IllegalStateException("offline"))

        val manager = AppVersionControlManager(
            context = context,
            clockMs = { now },
            remoteFetcher = { result }
        )

        // Offline initial fetch -> stays unblocked
        val offlineCfg = manager.refreshFromCloud()
        assertFalse(offlineCfg.isForceUpdateRequired(18L))

        // Cloud enables force update for minRequiredVersionCode = 20
        now += 10_000L
        result = AppVersionControlManager.RemoteFetchResult.Found(
            mapOf(
                "minRequiredVersionCode" to 20L,
                "latestVersionCode" to 21L,
                "forceUpdateEnabled" to true,
                "updateTitle" to "إصدار إلزامي",
                "updateMessage" to "حدّث التطبيق للاستمرار."
            )
        )
        val fetched = manager.refreshFromCloud()
        assertTrue(fetched.isForceUpdateRequired(18L))

        // Fresh manager instance reads cached config immediately with zero network wait
        val offlineReloadedManager = AppVersionControlManager(
            context = context,
            clockMs = { now + 5_000L },
            remoteFetcher = { AppVersionControlManager.RemoteFetchResult.Error(IllegalStateException("no net")) }
        )
        assertTrue(offlineReloadedManager.isForceUpdateRequired(18L))
        assertEquals("إصدار إلزامي", offlineReloadedManager.config.value.updateTitle)
        assertTrue(offlineReloadedManager.refreshFromCloud().isForceUpdateRequired(18L))

        // Admin disables force update by removing doc -> blocker clears cleanly
        result = AppVersionControlManager.RemoteFetchResult.Missing
        val cleared = manager.refreshFromCloud()
        assertFalse(cleared.isForceUpdateRequired(18L))
    }

    @Test
    fun `refreshIfStale respects throttle unless forced`() = runTest {
        var now = 10_000L
        var calls = 0
        val manager = AppVersionControlManager(
            context = context,
            clockMs = { now },
            remoteFetcher = {
                calls++
                AppVersionControlManager.RemoteFetchResult.Found(
                    mapOf("minRequiredVersionCode" to 10L, "forceUpdateEnabled" to false)
                )
            }
        )

        manager.refreshIfStale(minIntervalMs = 60_000L)
        assertEquals(1, calls)

        // Within throttle window -> skipped
        now += 15_000L
        manager.refreshIfStale(minIntervalMs = 60_000L)
        assertEquals(1, calls)

        // Force bypasses throttle
        manager.refreshIfStale(minIntervalMs = 60_000L, force = true)
        assertEquals(2, calls)

        // After throttle expires -> fetches again
        now += 60_001L
        manager.refreshIfStale(minIntervalMs = 60_000L)
        assertEquals(3, calls)
    }

    @Test
    fun `isAllowedStoreUrl strictly blocks open redirects and wrong package IDs`() {
        assertTrue(AppVersionControlConfig.isAllowedStoreUrl("market://details?id=com.samtecai.sammikrotic"))
        assertTrue(AppVersionControlConfig.isAllowedStoreUrl("https://play.google.com/store/apps/details?id=com.samtecai.sammikrotic"))

        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("https://evil.example/fake.apk"))
        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("https://play.google.com/store/apps/details?id=com.evil.clone"))
        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("https://user@play.google.com/store/apps/details?id=com.samtecai.sammikrotic"))
        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("https://play.google.com:8443/store/apps/details?id=com.samtecai.sammikrotic"))
        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("market://details?id=com.other.app"))
        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("market://search?q=com.samtecai.sammikrotic"))
        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("http://play.google.com/store/apps/details?id=com.samtecai.sammikrotic"))
        assertFalse(AppVersionControlConfig.isAllowedStoreUrl("javascript:alert(1)"))

        val sanitized = AppVersionControlConfig.fromMap(
            mapOf("playStoreUrl" to "https://evil.example/phishing")
        )
        assertEquals(AppVersionControlConfig.DEFAULT_MARKET_URL, sanitized.playStoreUrl)
    }
}

