package com.example.subscription

import com.example.data.auth.AppUserRole
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.SubscriptionLimits
import com.example.ui.components.NetworkConsultationTopic
import com.example.ui.components.buildNetworkConsultationWhatsAppMessage
import com.example.ui.components.shouldShowNetworkConsultationCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Focused verification suite for «خبير شبكتك تحت الطلب» (NetworkConsultationCard):
 * 1) Privacy-safe WhatsApp message builder (clean Arabic format, zero IP/MAC/credentials).
 * 2) Backward compatibility of DynamicSubscriptionConfig when consultation fields are missing.
 * 3) Strict RBAC visibility (NETWORK_OWNER only + consultationEnabled flag).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkConsultationCardTest {

    @Test
    fun buildMessage_containsCleanArabicSummary_andNeverLeaksIpOrMacOrSecrets() {
        val message = buildNetworkConsultationWhatsAppMessage(
            topic = NetworkConsultationTopic.STARLINK_LOAD_BALANCING,
            networkName = "شبكة النور 192.168.88.1 AA:BB:CC:DD:EE:FF",
            devicesCount = 14,
            planLabelAr = "Pro Max"
        )

        assertTrue(message.contains(NetworkConsultationTopic.STARLINK_LOAD_BALANCING.titleAr))
        assertTrue(message.contains("شبكة النور"))
        assertTrue(message.contains("14"))
        assertTrue(message.contains("Pro Max"))

        // Strict privacy guard: no IP addresses, MAC addresses, or credential labels
        assertFalse("IP address must be stripped", message.contains("192.168.88.1"))
        assertFalse("MAC address must be stripped", message.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(message.contains("password", ignoreCase = true))
        assertFalse(message.contains("username", ignoreCase = true))
        assertFalse(message.contains("كلمة المرور"))
    }

    @Test
    fun buildMessage_handlesBlankNetworkAndNegativeDevicesGracefully() {
        val message = buildNetworkConsultationWhatsAppMessage(
            topic = NetworkConsultationTopic.MIKROTIK_CONFIG_SECURITY,
            networkName = "   ",
            devicesCount = -3,
            planLabelAr = ""
        )

        assertTrue(message.contains(NetworkConsultationTopic.MIKROTIK_CONFIG_SECURITY.titleAr))
        assertFalse("Blank network name line should be omitted", message.contains("اسم الشبكة:"))
        assertTrue(message.contains("عدد الأجهزة المسجلة: 0"))
        assertTrue(message.contains("الباقة المجانية"))
    }

    @Test
    fun dynamicSubscriptionConfig_isBackwardCompatibleWhenConsultationFieldsAreAbsent() {
        // Legacy Firestore map missing consultationEnabled & consultationWhatsAppNumber
        val legacyMap = mapOf<String, Any?>(
            "pro3mSar" to 35L,
            "pro12mSar" to 95L,
            "resellerCommissionMinPercent" to 18,
            "resellerCommissionMaxPercent" to 28
        )
        val parsedFromMap = DynamicSubscriptionConfig.fromMap(legacyMap)
        assertTrue(parsedFromMap.consultationEnabled)
        assertEquals(SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER, parsedFromMap.consultationWhatsAppNumber)
        assertEquals(18, parsedFromMap.resellerCommissionMinPercent)
        assertEquals(28, parsedFromMap.resellerCommissionMaxPercent)
        assertEquals(35L, parsedFromMap.pro3mSar)

        // Legacy JSON string missing consultation fields
        val legacyJson = """{"pro3mSar":31,"enterprise12mSar":199,"resellerCommissionMinPercent":22,"resellerCommissionMaxPercent":32}"""
        val parsedFromJson = DynamicSubscriptionConfig.fromJsonString(legacyJson)
        assertTrue(parsedFromJson.consultationEnabled)
        assertEquals(SubscriptionLimits.ACTIVATION_WHATSAPP_NUMBER, parsedFromJson.consultationWhatsAppNumber)
        assertEquals(22, parsedFromJson.resellerCommissionMinPercent)
        assertEquals(32, parsedFromJson.resellerCommissionMaxPercent)

        // Round-trip preserves custom consultation config AND reseller commission fields
        val custom = DynamicSubscriptionConfig(
            resellerCommissionMinPercent = 21,
            resellerCommissionMaxPercent = 29,
            consultationEnabled = false,
            consultationWhatsAppNumber = "967771122334"
        )
        val roundTripJson = DynamicSubscriptionConfig.fromJsonString(custom.toJsonString())
        assertFalse(roundTripJson.consultationEnabled)
        assertEquals("967771122334", roundTripJson.consultationWhatsAppNumber)
        assertEquals(21, roundTripJson.resellerCommissionMinPercent)
        assertEquals(29, roundTripJson.resellerCommissionMaxPercent)

        val roundTripMap = DynamicSubscriptionConfig.fromMap(custom.toMap())
        assertFalse(roundTripMap.consultationEnabled)
        assertEquals("967771122334", roundTripMap.consultationWhatsAppNumber)
        assertEquals(21, roundTripMap.resellerCommissionMinPercent)
        assertEquals(29, roundTripMap.resellerCommissionMaxPercent)
    }

    @Test
    fun consultationCardVisibility_strictlyEnforcesNetworkOwnerRbacAndToggle() {
        val enabledConfig = DynamicSubscriptionConfig(consultationEnabled = true)
        val disabledConfig = DynamicSubscriptionConfig(consultationEnabled = false)

        assertTrue(shouldShowNetworkConsultationCard(AppUserRole.NETWORK_OWNER, enabledConfig))
        assertFalse(shouldShowNetworkConsultationCard(AppUserRole.NETWORK_OWNER, disabledConfig))
        assertFalse(shouldShowNetworkConsultationCard(AppUserRole.DISTRIBUTOR_AGENT, enabledConfig))
        assertFalse(shouldShowNetworkConsultationCard(AppUserRole.POS_MERCHANT, enabledConfig))
        assertFalse(shouldShowNetworkConsultationCard(AppUserRole.DISTRIBUTOR_AGENT, disabledConfig))
        assertFalse(shouldShowNetworkConsultationCard(AppUserRole.POS_MERCHANT, disabledConfig))
    }

    @Test
    fun consultationTopics_exposeExactlySixExpectedServices() {
        assertEquals(6, NetworkConsultationTopic.entries.size)
    }
}
