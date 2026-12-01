package com.example.util

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WhatsAppDispatcherRoutingTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        WhatsAppDispatcher.packageInstalledOverrideForTests = null
        WhatsAppDispatcher.setUiPickerHostAttached(false)
        WhatsAppDispatcher.setPreferredTarget(app, WhatsAppDispatchTarget.ASK_EVERY_TIME)
        WhatsAppDispatcher.pendingRequest.value?.let { WhatsAppDispatcher.cancelPendingRequest(it) }
    }

    @After
    fun tearDown() {
        WhatsAppDispatcher.packageInstalledOverrideForTests = null
        WhatsAppDispatcher.setUiPickerHostAttached(false)
        WhatsAppDispatcher.pendingRequest.value?.let { WhatsAppDispatcher.cancelPendingRequest(it) }
    }

    @Test
    fun `dual whatsapp installed with default ASK_EVERY_TIME shows picker instead of forcing com_whatsapp`() {
        val installed = InstalledWhatsAppApps(hasOfficial = true, hasBusiness = true)

        val decision = WhatsAppRoutingPolicy.resolveRoute(
            savedPreference = WhatsAppDispatchTarget.ASK_EVERY_TIME,
            installed = installed,
            forcePicker = false,
            hasUiPickerHost = true
        )

        assertTrue("Expected ShowPicker when both apps installed", decision is WhatsAppRouteDecision.ShowPicker)
        val picker = decision as WhatsAppRouteDecision.ShowPicker
        assertTrue(picker.installed.hasOfficial)
        assertTrue(picker.installed.hasBusiness)
    }

    @Test
    fun `dual whatsapp installed without UI picker host falls back to SYSTEM_SHARE rather than hijacking official`() {
        val installed = InstalledWhatsAppApps(hasOfficial = true, hasBusiness = true)

        val decision = WhatsAppRoutingPolicy.resolveRoute(
            savedPreference = WhatsAppDispatchTarget.ASK_EVERY_TIME,
            installed = installed,
            forcePicker = false,
            hasUiPickerHost = false
        )

        assertEquals(
            WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.SYSTEM_SHARE),
            decision
        )
    }

    @Test
    fun `saved WHATSAPP_BUSINESS preference routes directly to business when installed`() {
        val installed = InstalledWhatsAppApps(hasOfficial = true, hasBusiness = true)

        val decision = WhatsAppRoutingPolicy.resolveRoute(
            savedPreference = WhatsAppDispatchTarget.WHATSAPP_BUSINESS,
            installed = installed,
            forcePicker = false,
            hasUiPickerHost = true
        )

        assertEquals(
            WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.WHATSAPP_BUSINESS),
            decision
        )
    }

    @Test
    fun `saved WHATSAPP_BUSINESS gracefully falls back to picker if business was uninstalled`() {
        val installed = InstalledWhatsAppApps(hasOfficial = true, hasBusiness = false)

        val decision = WhatsAppRoutingPolicy.resolveRoute(
            savedPreference = WhatsAppDispatchTarget.WHATSAPP_BUSINESS,
            installed = installed,
            forcePicker = false,
            hasUiPickerHost = true
        )

        assertTrue(decision is WhatsAppRouteDecision.ShowPicker)
    }

    @Test
    fun `forcePicker always opens picker even when a saved preference exists`() {
        val installed = InstalledWhatsAppApps(hasOfficial = true, hasBusiness = true)

        val decision = WhatsAppRoutingPolicy.resolveRoute(
            savedPreference = WhatsAppDispatchTarget.WHATSAPP_OFFICIAL,
            installed = installed,
            forcePicker = true,
            hasUiPickerHost = true
        )

        assertTrue(decision is WhatsAppRouteDecision.ShowPicker)
    }

    @Test
    fun `sendTextMessage emits picker request and invokes onCancelled when dismissed`() {
        WhatsAppDispatcher.setUiPickerHostAttached(true)
        WhatsAppDispatcher.packageInstalledOverrideForTests = { true }

        var cancelledCalled = false
        var dispatchedTarget: WhatsAppDispatchTarget? = null

        WhatsAppDispatcher.sendTextMessage(
            context = app,
            phoneNumber = "777123456",
            message = "Voucher 99887766",
            pickerTitleAr = "اختر تطبيق إرسال الكرت",
            pickerSubtitleAr = "فئة 200 • 99887766",
            onDispatched = { dispatchedTarget = it },
            onCancelled = { cancelledCalled = true }
        )

        val req = WhatsAppDispatcher.pendingRequest.value
        assertNotNull("Picker request must be emitted when host is attached", req)
        assertTrue(req!!.installedApps.hasBothWhatsApps)
        assertEquals("اختر تطبيق إرسال الكرت", req.titleAr)

        // Dismiss without sending
        WhatsAppDispatcher.cancelPendingRequest(req)

        assertNull(WhatsAppDispatcher.pendingRequest.value)
        assertTrue("onCancelled must fire when picker is dismissed", cancelledCalled)
        assertNull("onDispatched must NOT fire when dismissed", dispatchedTarget)
    }

    @Test
    fun `completing picker with COPY_ONLY invokes onDispatched and never overwrites persistent preference`() {
        WhatsAppDispatcher.setUiPickerHostAttached(true)
        WhatsAppDispatcher.packageInstalledOverrideForTests = { true }
        WhatsAppDispatcher.setPreferredTarget(app, WhatsAppDispatchTarget.ASK_EVERY_TIME)

        var dispatchedTarget: WhatsAppDispatchTarget? = null
        WhatsAppDispatcher.sendTextMessage(
            context = app,
            phoneNumber = "",
            message = "الكرت: 55443322",
            onDispatched = { dispatchedTarget = it }
        )

        val req = WhatsAppDispatcher.pendingRequest.value
        assertNotNull(req)

        WhatsAppDispatcher.completePendingRequest(
            context = app,
            request = req!!,
            selectedTarget = WhatsAppDispatchTarget.COPY_ONLY,
            rememberChoice = true
        )

        assertNull(WhatsAppDispatcher.pendingRequest.value)
        assertEquals(WhatsAppDispatchTarget.COPY_ONLY, dispatchedTarget)
        // COPY_ONLY is not a persistable default so ASK_EVERY_TIME remains intact
        assertEquals(WhatsAppDispatchTarget.ASK_EVERY_TIME, WhatsAppDispatcher.getPreferredTarget(app))
    }

    @Test
    fun `setPreferredTarget persists choice and updates reactive flow`() {
        WhatsAppDispatcher.setPreferredTarget(app, WhatsAppDispatchTarget.WHATSAPP_BUSINESS)
        assertEquals(WhatsAppDispatchTarget.WHATSAPP_BUSINESS, WhatsAppDispatcher.preferredTargetFlow.value)
        assertEquals(WhatsAppDispatchTarget.WHATSAPP_BUSINESS, WhatsAppDispatcher.getPreferredTarget(app))

        WhatsAppDispatcher.setPreferredTarget(app, WhatsAppDispatchTarget.ASK_EVERY_TIME)
        assertEquals(WhatsAppDispatchTarget.ASK_EVERY_TIME, WhatsAppDispatcher.preferredTargetFlow.value)
        assertFalse(WhatsAppDispatchTarget.COPY_ONLY in WhatsAppDispatchTarget.persistablePreferences)
    }
}
