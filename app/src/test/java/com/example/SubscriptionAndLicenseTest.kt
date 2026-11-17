package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.domain.subscription.LicenseTokenPayload
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.subscription.SubscriptionTier
import com.example.util.LicenseManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import android.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SubscriptionAndLicenseTest {

    private lateinit var context: Context
    private lateinit var licenseManager: LicenseManager
    private lateinit var privateKey: PrivateKey

    // Private key matching the rotated public key in LicenseManager.kt (for testing key generation in JVM tests)
    private val testPrivateKeyBase64 =
        "MIIEvwIBADANBgkqhkiG9w0BAQEFAASCBKkwggSlAgEAAoIBAQCVqXMLPMgQZ/zO" +
        "aXAwTborPjySieu0b8T4Rgwhv/Iu2IyS8yTKBpmRkzqWecVgElFaznI1rURerL7R" +
        "GhNcyHRE9pArTfJyqynqVywAb7SyKeA0PusIiq2P+9vuuTHAQoACzdqhVTxL1xXp" +
        "0SVuLnJF/2kiPGaGwbDuYdvbRUUv6Mt53M4nC6M0bF71ujMakJ7iVnBhUpY0jtBO" +
        "P+EiwFmKyTjHve/L2rOe2ngqF4m7kViOvruS2AWIvQKw1ldHMPupCzcPYAZTnwPy" +
        "KOfwKeFEtQoabmp3clOAibUDrjB/TEIgSn8OUf4bhTEkBZn7BzhF7z7UFxLv+Z92" +
        "XFko65kxAgMBAAECggEAR2wyhu5e29WEhE01SRgO/IwbBCPl5JpiecmUCJc90LVv" +
        "gMGgkPlNWHfWwfEjDJIxWRCk2JDzy+rMtaWoD+Np+W9hpgjw52BgBIHNcffdWBk7" +
        "8jMEn3LvGYOsleSzpXkW9j+fUtcGi3r97jPtlQN9bYJSfhAtLapJ8bmp3p7UQeQw" +
        "OLA+h6SqsFwxnZy0IMZESTlE2qXEXNYHxMmTJKcuF0jLqOw7I2Rr4Dxxkw011OP+" +
        "kiT/iPFKbnsIOZo6iTnt0WpF3cbrL8aBR9TGPu9x4D9g4iYbufb3NKvCxAe97gQR" +
        "uAQeO3C6ZUx/2IH2DKP2Fj1gaojz6Qi1rkyYJ4B5MQKBgQC/oT03gfENbUGPEjk0" +
        "0xJRhpz6PDKCFio3ti5ojNYHR5xjuHwXIBQ4YpoRKAxpDlfJ+BauAW7P8aKe2vYU" +
        "gzUWAZKN7tuZRjIYMa+inHVa6K/syrfCAIh3rm67cnImc6rAWlZvD0nMaCw2nAEH" +
        "GFLltPNxrpcjLfRhfqgP7VcP3wKBgQDH70a0JTE4+3afnTDDoOOHJmCFRZ2Mnbwj" +
        "0UFfD/QvxCZseLdR2P5w+2wYsjs/1CN+fsq+lNeNAovY6UVtudSdsgNbPIEUG0LO" +
        "wdT+UIxYZNmG/G3kiw9N9T6iWP+ErYzh5kDi+zW4tPX+c7QsnWiSIYF1y3v0dNAM" +
        "gSGewDU47wKBgQCVcIRw2SDGu8E4dZmvHDtY4IVij7dDw01BDQ278rimDK5lBeWf" +
        "kyCxqBNF9dlXxBuqIZJuOCfWejW7dD4bWQb5FljX3sHaEefW/khdo23Ra0xmeOA8" +
        "pnXF/33TKDjky6cJQmnNSjre8Q4puBcFFW7wO+Dtcp3ijV/a+A7P/OK8OQKBgQCl" +
        "Rb+dpO0GnKBXm1o3LOVI0EmTgZOWLMHcnds7GPYTEkNtAXEQ4J6ciMm3tIXT4qog" +
        "o/E3D9ULRKKUAWkaJjaC0SeDIQXWuB5GyeYnADCz1VIYCs1Q0j8pg2RuUcGPTOOb" +
        "zXmv6FdlQ3niCIVVKB3MRpQ86qOh1XoyDADduSeF0wKBgQCtEscc2WTOJ+TgtCzZ" +
        "u4aMZ7mZvXb3vUc1f9C9iO9zF/luen2ECmm7NK5ldXN8VpH3KSpCjsVKmuSI91Vh" +
        "CEeIYM0ItiKssHsUXoMeBei6mJLKrjZPGXSGLP18ve23t1tD8CpR6NK6/mCXs4vx" +
        "1gIZUgQLmeEh8zIqDcTjaJa71w=="

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        licenseManager = LicenseManager.getInstance(context)
        licenseManager.deactivateLicense()

        val keyBytes = Base64.decode(testPrivateKeyBase64, Base64.DEFAULT)
        val spec = PKCS8EncodedKeySpec(keyBytes)
        privateKey = KeyFactory.getInstance("RSA").generatePrivate(spec)
    }

    private fun generateTestToken(
        deviceId: String,
        tier: SubscriptionTier = SubscriptionTier.PRO,
        expiryMs: Long? = System.currentTimeMillis() + 365L * 24 * 60 * 60 * 1000,
        customerName: String = "Test Customer"
    ): String {
        val payload = LicenseTokenPayload(
            deviceId = deviceId,
            tier = tier,
            expirationEpochMs = expiryMs,
            issuedAtEpochMs = System.currentTimeMillis(),
            customerName = customerName
        )
        val payloadJson = payload.toJsonString()
        val payloadBytes = payloadJson.toByteArray(Charsets.UTF_8)
        val payloadB64 = Base64.encodeToString(payloadBytes, Base64.NO_WRAP)

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(payloadBytes)
        val signatureBytes = signer.sign()
        val signatureB64 = Base64.encodeToString(signatureBytes, Base64.NO_WRAP)

        return "$payloadB64.$signatureB64"
    }

    @Test
    fun testFreeTierLimitsEnforcement() {
        assertFalse("Free tier should not be pro", licenseManager.isPro())
        assertEquals(SubscriptionTier.FREE, licenseManager.subscriptionStatus.value.tier)

        // Invoice limits: 100 max
        assertTrue("99 invoices should be allowed", licenseManager.canCreateInvoice(99))
        assertFalse("100 invoices should reach limit", licenseManager.canCreateInvoice(100))
        assertFalse("105 invoices should be blocked", licenseManager.canCreateInvoice(105))

        // Device limits: 50 max
        assertTrue("49 devices should be allowed", licenseManager.canCreateDevice(49))
        assertFalse("50 devices should reach limit", licenseManager.canCreateDevice(50))
        assertFalse("55 devices should be blocked", licenseManager.canCreateDevice(55))

        // Wi-Fi Spectrum Analyzer is locked on Free tier
        assertFalse("Wi-Fi Spectrum must be locked on Free tier", licenseManager.isWifiSpectrumAllowed())
    }

    @Test
    fun testValidOfflineKeyActivatesProTier() {
        val deviceId = licenseManager.hardwareDeviceId
        val token = generateTestToken(deviceId = deviceId)

        val result = licenseManager.activateLicenseKey(token)
        assertTrue("Activation should succeed", result.isSuccess)

        val status = result.getOrThrow()
        assertTrue("Status must be PRO", status.isPro)
        assertEquals(SubscriptionTier.PRO, status.tier)
        assertFalse("Status must not be expired", status.isExpired)

        // Now Pro limits must be unlimited
        assertTrue("Pro should allow 150 invoices", licenseManager.canCreateInvoice(150))
        assertTrue("Pro should allow 500 invoices", licenseManager.canCreateInvoice(500))
        assertTrue("Pro should allow 80 devices", licenseManager.canCreateDevice(80))
        assertTrue("Pro should allow Wi-Fi Spectrum", licenseManager.isWifiSpectrumAllowed())
    }

    @Test
    fun testWildcardKeyActivatesAnyDevice() {
        val token = generateTestToken(deviceId = "*")

        val result = licenseManager.activateLicenseKey(token)
        assertTrue("Wildcard key should activate on any device", result.isSuccess)
        assertTrue(licenseManager.isPro())
    }

    @Test
    fun testKeyForDifferentDeviceIsRejected() {
        val differentDeviceId = "SAM-OTHER-DEVICE-9999"
        val token = generateTestToken(deviceId = differentDeviceId)

        val result = licenseManager.activateLicenseKey(token)
        assertTrue("Activation for different device must fail", result.isFailure)
        assertFalse("Tier must remain free", licenseManager.isPro())
    }

    @Test
    fun testTamperedKeyIsRejected() {
        val deviceId = licenseManager.hardwareDeviceId
        val token = generateTestToken(deviceId = deviceId)

        // Tamper with payload
        val parts = token.split(".")
        val tamperedPayloadB64 = Base64.encodeToString("tampered_json".toByteArray(), Base64.NO_WRAP)
        val tamperedToken = "$tamperedPayloadB64.${parts[1]}"

        val result = licenseManager.activateLicenseKey(tamperedToken)
        assertTrue("Tampered token must fail verification", result.isFailure)
        assertFalse("Tier must remain free", licenseManager.isPro())
    }

    @Test
    fun testExpiredKeyIsRejected() {
        val deviceId = licenseManager.hardwareDeviceId
        val pastDate = System.currentTimeMillis() - (10L * 24 * 60 * 60 * 1000) // 10 days ago
        val token = generateTestToken(deviceId = deviceId, expiryMs = pastDate)

        val result = licenseManager.activateLicenseKey(token)
        assertTrue("Expired token must fail activation", result.isFailure)
        assertFalse("Tier must remain free", licenseManager.isPro())
    }

    @Test
    fun testDeactivateLicenseRevertsToFreeTier() {
        val deviceId = licenseManager.hardwareDeviceId
        val token = generateTestToken(deviceId = deviceId)
        licenseManager.activateLicenseKey(token)
        assertTrue(licenseManager.isPro())

        licenseManager.deactivateLicense()
        assertFalse("After deactivation, must revert to Free tier", licenseManager.isPro())
        assertEquals(SubscriptionTier.FREE, licenseManager.subscriptionStatus.value.tier)
        assertFalse("Limits must be reinstated", licenseManager.canCreateInvoice(100))
    }

    @Test
    fun testCloudSubscriptionApply() {
        val futureExpiry = System.currentTimeMillis() + (60L * 24 * 60 * 60 * 1000)
        licenseManager.applyCloudSubscription("PRO", futureExpiry, "Cloud Customer")

        assertTrue("Cloud subscription PRO must be active", licenseManager.isPro())
        assertEquals("Cloud Customer", licenseManager.subscriptionStatus.value.customerName)
    }

    @Test
    fun testNetworkDeviceLimitEnforcementInRepository() = kotlinx.coroutines.runBlocking {
        val repo = com.example.data.network.NetworkRepository(context)
        repo.deleteAllDevices()

        // Seed exactly 50 devices
        val dummyList = (1..50).map { i ->
            com.example.data.network.NetworkDevice(
                id = "dev_$i",
                name = "Device $i",
                ipAddress = "10.10.10.$i",
                deviceType = com.example.data.network.DeviceType.ROUTER
            )
        }
        repo.insertAll(dummyList)
        assertEquals(50, repo.devices.value.size)

        // Attempting to add 51st device on Free tier must return LimitReached
        licenseManager.deactivateLicense()
        val device51 = com.example.data.network.NetworkDevice(
            id = "dev_51",
            name = "Device 51",
            ipAddress = "10.10.10.51",
            deviceType = com.example.data.network.DeviceType.ACCESS_POINT
        )
        val result = repo.addOrUpdateDevice(device51)
        assertTrue("Device #51 must be blocked with LimitReached", result is com.example.data.network.DeviceSaveResult.LimitReached)
        assertEquals(50, repo.devices.value.size)

        // Now activate Pro tier
        val token = generateTestToken(deviceId = licenseManager.hardwareDeviceId)
        licenseManager.activateLicenseKey(token)
        assertTrue(licenseManager.isPro())

        // In Pro tier, device 51 must be added successfully
        val proResult = repo.addOrUpdateDevice(device51)
        assertTrue("In Pro tier, device #51 must succeed", proResult is com.example.data.network.DeviceSaveResult.Success)
        assertEquals(51, repo.devices.value.size)
    }
}
