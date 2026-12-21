package com.example

import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.remote.RemoteAccessProvisioner
import com.example.data.reseller.ResellerEmailUidResolver
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.subscription.AdminCustomerInspectionResult
import com.example.domain.subscription.AdminSubscriberRecord
import com.example.domain.subscription.DeviceBindingDecision
import com.example.domain.subscription.DeviceBindingPolicy
import com.example.domain.subscription.SubscriptionDeviceBinding
import com.example.domain.subscription.SubscriptionTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase33DeviceBindingAndHotfixTest {

    @Test
    fun generateFreshCloudRouterId_neverReturnsDefaultCollision() {
        val ids = (1..20).map { RemoteAccessProvisioner.generateFreshCloudRouterId() }
        assertTrue(ids.all { it.startsWith("rtr_") && it.length == 20 })
        assertTrue(ids.none { it == "default-router-1" })
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun resellerEmailUidResolver_rejectsLegacySanitizedEmailIds() {
        assertTrue(ResellerEmailUidResolver.isLegacySanitizedEmailId("ahmed_at_gmail_com"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("ahmed_at_gmail_com"))
        assertTrue(ResellerEmailUidResolver.isValidFirebaseAuthUid("k9A2xPq8LmN4zR7vT1wY3bC5dE6f"))

        val extracted = ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(
            data = mapOf("uid" to "ahmed_at_gmail_com")
        )
        assertTrue(extracted is ResellerEmailUidResolver.UidCandidate.LocalPlaceholderOnly)
    }

    @Test
    fun deviceBindingPolicy_enforcesOneDeviceCooldownTwoSlotsAndAdminExemption() {
        val now = 1_750_000_000_000L
        val oneDayMs = 24L * 60L * 60L * 1000L

        // Initial bind when null
        val initial = DeviceBindingPolicy.evaluate(null, "DEV-A", "owner@isp.com", now)
        assertEquals(DeviceBindingDecision.NeedsInitialOrSlotBind, initial)

        // Matching device allowed
        val boundOne = SubscriptionDeviceBinding(
            boundDeviceIds = listOf("DEV-A"),
            boundDeviceModels = mapOf("DEV-A" to "Pixel 8"),
            maxDevices = 1,
            lastTransferAtEpochMs = now - (5 * oneDayMs)
        )
        assertEquals(
            DeviceBindingDecision.Allowed,
            DeviceBindingPolicy.evaluate(boundOne, "dev-a", "owner@isp.com", now)
        )

        // Second device blocked during 30-day cooldown
        val blockedCooldown = DeviceBindingPolicy.evaluate(boundOne, "DEV-B", "owner@isp.com", now)
        assertTrue(blockedCooldown is DeviceBindingDecision.Blocked)
        blockedCooldown as DeviceBindingDecision.Blocked
        assertFalse(blockedCooldown.conflict.canSelfTransferNow)
        assertEquals(25, blockedCooldown.conflict.remainingCooldownDays)

        // Second device still blocked after 30 days, but self-transfer enabled
        val after30 = boundOne.copy(lastTransferAtEpochMs = now - (31 * oneDayMs))
        val blockedCanTransfer = DeviceBindingPolicy.evaluate(after30, "DEV-B", "owner@isp.com", now)
        assertTrue(blockedCanTransfer is DeviceBindingDecision.Blocked)
        assertTrue((blockedCanTransfer as DeviceBindingDecision.Blocked).conflict.canSelfTransferNow)

        // Admin raised maxDevices to 2 -> slot bind allowed
        val twoSlots = boundOne.copy(maxDevices = 2)
        assertEquals(
            DeviceBindingDecision.NeedsInitialOrSlotBind,
            DeviceBindingPolicy.evaluate(twoSlots, "DEV-B", "owner@isp.com", now)
        )

        // Super Admin is always exempt
        assertTrue(AdminAuthPolicy.isAdmin("mosthassan.ye@gmail.com"))
        assertEquals(
            DeviceBindingDecision.Allowed,
            DeviceBindingPolicy.evaluate(boundOne, "DEV-ADMIN", "mosthassan.ye@gmail.com", now)
        )
    }

    @Test
    fun subscriberAndInspectionModels_keepDeviceBindingMetadataAndSupportPassTransient() {
        val sub = AdminSubscriberRecord(
            uid = "u-1",
            networkName = "شبكة النور",
            tier = SubscriptionTier.ENTERPRISE,
            isActive = true,
            boundDeviceIds = listOf("DEV-1"),
            boundDeviceModels = mapOf("DEV-1" to "Samsung S24"),
            maxDevices = 2
        )
        assertEquals(1, sub.boundDeviceIds.size)
        assertEquals(2, sub.maxDevices)

        val inspected = AdminCustomerInspectionResult(
            resolvedUid = "u-1",
            networkName = "شبكة النور",
            boundDeviceIds = listOf("DEV-1"),
            maxDevices = 1
        )
        assertEquals("Samsung S24", sub.boundDeviceModels["DEV-1"])
        assertEquals(1, inspected.maxDevices)

        val ephemeral = RouterConnectionProfile(
            id = "p-1",
            name = "Main",
            connectionType = RouterConnectionType.CLOUD,
            host = "rtr_1234567890abcdef",
            username = "admin",
            password = "secret",
            isRememberPassword = false,
            cloudSupportPass = "ENG-ABCD-1234"
        )
        assertEquals("ENG-ABCD-1234", ephemeral.cloudSupportPass)
        assertEquals("secret", ephemeral.password)
    }
}
