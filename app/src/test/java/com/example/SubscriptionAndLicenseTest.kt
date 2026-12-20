package com.example

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.example.domain.subscription.BillingCycle
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.LicenseTokenPayload
import com.example.domain.subscription.PaymentMethodConfig
import com.example.domain.subscription.PricingCurrency
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.subscription.SubscriptionRequest
import com.example.domain.subscription.SubscriptionTier
import com.example.util.LicenseManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionAndLicenseTest {

    private lateinit var context: Context
    private lateinit var licenseManager: LicenseManager
    private lateinit var privateKey: PrivateKey

    // Private key matching the rotated public key in LicenseManager.kt (for JVM verification tests only)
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
        licenseManager.currentUserEmail = null
        licenseManager.resetAllForTesting()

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
        assertFalse("Free tier should not be enterprise", licenseManager.isEnterprise())
        assertTrue("Free tier PDFs must have watermark", licenseManager.hasWatermark())
        assertEquals(SubscriptionTier.FREE, licenseManager.subscriptionStatus.value.tier)

        // Monthly invoice limits: 150 max
        assertTrue("149 monthly invoices should be allowed", licenseManager.canCreateInvoice(149))
        assertFalse("150 monthly invoices should reach limit", licenseManager.canCreateInvoice(150))
        assertFalse("155 monthly invoices should be blocked", licenseManager.canCreateInvoice(155))

        // Device limits: 3 max on Free
        assertTrue("2 devices should be allowed", licenseManager.canCreateDevice(2))
        assertFalse("3 devices should reach limit", licenseManager.canCreateDevice(3))
        assertFalse("5 devices should be blocked", licenseManager.canCreateDevice(5))

        // Distributor agent limits: 1 max on Free
        assertTrue("0 agents should allow creating 1st agent", licenseManager.canCreateAgent(0))
        assertFalse("1 active agent should block creating 2nd agent on Free", licenseManager.canCreateAgent(1))

        // Wi-Fi Spectrum unlimited lock is false on Free, though 3 teaser scans exist
        assertFalse("Wi-Fi Spectrum full pro access must be locked on Free tier", licenseManager.isWifiSpectrumAllowed())
        assertTrue("Free tier starts with 3 spectrum teaser scans", licenseManager.canPerformWifiSpectrumScan())
        assertEquals(3, licenseManager.remainingFreeSpectrumScans())
    }

    @Test
    fun testValidOfflineKeyActivatesProAndEnterpriseTiers() {
        val deviceId = licenseManager.hardwareDeviceId
        val proToken = generateTestToken(deviceId = deviceId, tier = SubscriptionTier.PRO)

        val proResult = licenseManager.activateLicenseKey(proToken)
        assertTrue("PRO Activation should succeed", proResult.isSuccess)

        val proStatus = proResult.getOrThrow()
        assertTrue("Status must be PRO", proStatus.isPro)
        assertEquals(SubscriptionTier.PRO, proStatus.tier)
        assertFalse("Status must not be expired", proStatus.isExpired)
        assertFalse("PRO must not have PDF watermark", licenseManager.hasWatermark())

        // Pro limits: unlimited invoices/devices, up to 10 agents, full Wi-Fi Spectrum
        assertTrue("Pro should allow 500 invoices", licenseManager.canCreateInvoice(500))
        assertTrue("Pro should allow 80 devices", licenseManager.canCreateDevice(80))
        assertTrue("Pro should allow 9th agent (up to 10)", licenseManager.canCreateAgent(9))
        assertFalse("Pro should block 11th agent (cap 10)", licenseManager.canCreateAgent(10))
        assertTrue("Pro should allow Wi-Fi Spectrum", licenseManager.isWifiSpectrumAllowed())
        assertFalse("Pro should not have advanced Enterprise reports", proStatus.entitlements.hasAdvancedFinancialReports)

        // Enterprise token unlocks unlimited agents & advanced financial reports
        val entToken = generateTestToken(deviceId = deviceId, tier = SubscriptionTier.ENTERPRISE)
        val entResult = licenseManager.activateLicenseKey(entToken)
        assertTrue("ENTERPRISE Activation should succeed", entResult.isSuccess)
        assertTrue(licenseManager.isEnterprise())
        assertTrue("Enterprise allows 50+ agents", licenseManager.canCreateAgent(50))
        assertTrue("Enterprise enables advanced reports", entResult.getOrThrow().entitlements.hasAdvancedFinancialReports)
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
        val pastDate = System.currentTimeMillis() - (10L * 24 * 60 * 60 * 1000)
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
        assertFalse("150 monthly invoice limit must be reinstated", licenseManager.canCreateInvoice(150))
        assertTrue("Watermark must be reinstated", licenseManager.hasWatermark())
    }

    @Test
    fun testCloudSubscriptionAndSevenDayOfflineGracePeriod() {
        val futureExpiry = System.currentTimeMillis() + (60L * 24 * 60 * 60 * 1000)
        licenseManager.applyCloudSubscription("PRO", futureExpiry, "Cloud Customer")

        assertTrue("Cloud subscription PRO must be active", licenseManager.isPro())
        assertFalse("Active subscription must not be in grace period", licenseManager.subscriptionStatus.value.isGracePeriod)
        assertEquals("Cloud Customer", licenseManager.subscriptionStatus.value.customerName)

        // Simulate subscription expired 2 days ago (within 7-day offline grace window)
        val twoDaysAgo = System.currentTimeMillis() - (2L * 24 * 60 * 60 * 1000)
        licenseManager.applyCloudSubscription("PRO", twoDaysAgo, "Grace Customer")
        val graceStatus = licenseManager.subscriptionStatus.value
        assertTrue("Should remain unlocked during 7-day offline grace period", licenseManager.isPro())
        assertTrue("isGracePeriod flag must be true", graceStatus.isGracePeriod)
        assertEquals("EXPIRED_GRACE_PERIOD", graceStatus.activationKey)

        // Simulate subscription expired 8 days ago (beyond 7-day offline grace window)
        val eightDaysAgo = System.currentTimeMillis() - (8L * 24 * 60 * 60 * 1000)
        licenseManager.applyCloudSubscription("PRO", eightDaysAgo, "Expired Customer")
        assertFalse("Beyond 7-day grace window must downgrade to FREE", licenseManager.isPro())
        assertEquals(SubscriptionTier.FREE, licenseManager.subscriptionStatus.value.tier)
    }

    @Test
    fun testSevenDayProTrialIsOneTimePerDevice() {
        val firstAttempt = licenseManager.startProTrial()
        assertTrue("First 7-day trial must succeed", firstAttempt.isSuccess)
        val status = firstAttempt.getOrThrow()
        assertTrue("Trial must unlock Pro capabilities", licenseManager.isPro())
        assertTrue("isTrial flag must be true", status.isTrial)
        assertTrue("hasUsedTrial must be marked true", status.hasUsedTrial)
        assertFalse("Watermark disabled during trial", licenseManager.hasWatermark())

        // Deactivate and try activating trial again -> must fail because bound to hardwareDeviceId
        licenseManager.deactivateLicense()
        assertFalse(licenseManager.isPro())

        val secondAttempt = licenseManager.startProTrial()
        assertTrue("Second trial on same device must fail", secondAttempt.isFailure)
        assertFalse("Must stay Free after rejected second trial", licenseManager.isPro())
    }

    @Test
    fun testEmergency48HourInvoiceExtensionAndMonthlyOneTimeGuard() {
        assertFalse("150 invoices blocked initially on Free", licenseManager.canCreateInvoice(150))

        val extRes = licenseManager.activateEmergencyExtension()
        assertTrue("First emergency extension must succeed", extRes.isSuccess)
        assertTrue("Emergency extension unlocks invoice creation beyond 150", licenseManager.canCreateInvoice(165))
        assertTrue("hasUsedEmergencyExtensionThisMonth must be true", extRes.getOrThrow().hasUsedEmergencyExtensionThisMonth)

        // Devices remain capped at 3 since emergency extension is strictly for emergency invoicing
        assertFalse("Devices remain limited to 3 during invoice emergency extension", licenseManager.canCreateDevice(3))

        // Second emergency extension in same month must be rejected
        val secondExt = licenseManager.activateEmergencyExtension()
        assertTrue("Second emergency extension in same month must be blocked", secondExt.isFailure)
    }

    @Test
    fun testTemporary24HourReceiptAccess() {
        assertFalse(licenseManager.isPro())
        assertFalse("FREE must not have remote router access", licenseManager.hasRemoteRouterAccess())
        assertEquals("الباقة الشاملة Pro Max", SubscriptionTier.ENTERPRISE.titleAr)
        assertEquals("Pro Max", SubscriptionTier.ENTERPRISE.shortBadgeAr)

        // Verify PRO tier does NOT unlock remote router access
        val proTemp = licenseManager.activateTemporaryReceiptAccess(SubscriptionTier.PRO)
        assertTrue("Temp receipt for PRO unlocks Pro features", licenseManager.isPro())
        assertFalse("PRO must NOT unlock remote router access", licenseManager.hasRemoteRouterAccess())
        assertFalse("PRO TierEntitlements.hasRemoteRouterAccess must be false", proTemp.entitlements.hasRemoteRouterAccess)

        // Verify ENTERPRISE (الباقة الشاملة Pro Max) DOES unlock remote router access
        val tempStatus = licenseManager.activateTemporaryReceiptAccess(SubscriptionTier.ENTERPRISE)
        assertTrue("Temp receipt must unlock Pro+ immediately", licenseManager.isPro())
        assertTrue("Temp receipt for ENTERPRISE unlocks Enterprise features", licenseManager.isEnterprise())
        assertTrue("ENTERPRISE (Pro Max) must unlock remote router access", licenseManager.hasRemoteRouterAccess())
        assertTrue("ENTERPRISE TierEntitlements.hasRemoteRouterAccess must be true", tempStatus.entitlements.hasRemoteRouterAccess)
        assertTrue(tempStatus.isTempReceiptActive)
        assertEquals("TEMP_RECEIPT_24H", tempStatus.activationKey)
    }

    @Test
    fun testFreeSpectrumThreeScanQuota() {
        assertEquals(3, licenseManager.remainingFreeSpectrumScans())
        assertTrue("Scan 1 allowed", licenseManager.consumeFreeSpectrumScan())
        assertTrue("Scan 2 allowed", licenseManager.consumeFreeSpectrumScan())
        assertTrue("Scan 3 allowed", licenseManager.consumeFreeSpectrumScan())

        assertEquals(0, licenseManager.remainingFreeSpectrumScans())
        assertFalse("Scan 4 blocked on Free tier", licenseManager.consumeFreeSpectrumScan())
        assertFalse("canPerformWifiSpectrumScan returns false after 3 scans", licenseManager.canPerformWifiSpectrumScan())

        // Upgrading to Pro bypasses scan quota
        licenseManager.startProTrial()
        assertTrue("Trial/Pro unlocks spectrum scan", licenseManager.canPerformWifiSpectrumScan())
        assertTrue("Trial/Pro consumeFreeSpectrumScan always returns true", licenseManager.consumeFreeSpectrumScan())
    }

    @Test
    fun testClockRollbackAntiTamperingGuard() {
        // Activate a 7-day trial now
        assertTrue(licenseManager.startProTrial().isSuccess)
        assertTrue(licenseManager.isPro())

        // Fast-forward verified monotonic clock 15 days into the future
        val fifteenDaysFuture = System.currentTimeMillis() + (15L * 24 * 60 * 60 * 1000)
        val (monotonicNow, tamperedFirst) = licenseManager.recordVerifiedTimestamp(fifteenDaysFuture)
        assertFalse(tamperedFirst)
        assertTrue(monotonicNow >= fifteenDaysFuture)

        // Now user rolls device clock backward to current system clock -> tampering detected & clamped!
        val (clampedNow, clockTampered) = licenseManager.recordVerifiedTimestamp(System.currentTimeMillis())
        assertTrue("Rolling clock back 15 days must flag clockTamperingDetected", clockTampered)
        assertEquals(monotonicNow, clampedNow)

        // Attempting a new cloud grace period or trial under rolled-back clock must not succeed
        val pastTenDays = System.currentTimeMillis() - (10L * 24 * 60 * 60 * 1000)
        licenseManager.applyCloudSubscription("PRO", pastTenDays, "Clock Tamper Test")
        assertFalse("Expired subscription cannot exploit clock rollback", licenseManager.isPro())
    }

    @Test
    fun testDynamicSubscriptionConfigAndOfflineCache() {
        val config = DynamicSubscriptionConfig(
            pro3mSar = 29L,
            pro6mSar = 49L,
            pro12mSar = 89L,
            enterprise3mSar = 59L,
            enterprise6mSar = 99L,
            enterprise12mSar = 179L,
            usdPerSarMicros = 266_667L,
            yerPerSarMicros = 140_000_000L,
            paymentMethods = listOf(
                PaymentMethodConfig(
                    id = "pm_1",
                    providerName = "الكريمي",
                    recipientName = "سام",
                    accountNumber = "123456",
                    currency = "YER",
                    notes = "تحويل فوري",
                    isActive = true
                )
            )
        )

        // Integer FX calculations
        assertEquals(89L, config.priceInCurrency(SubscriptionTier.PRO, BillingCycle.ANNUAL_12M, PricingCurrency.SAR))
        assertEquals(24L, config.priceInCurrency(SubscriptionTier.PRO, BillingCycle.ANNUAL_12M, PricingCurrency.USD))
        assertEquals(12460L, config.priceInCurrency(SubscriptionTier.PRO, BillingCycle.ANNUAL_12M, PricingCurrency.YER))
        assertTrue("Annual cycle must compute positive savings", config.savingsPercent(SubscriptionTier.PRO, BillingCycle.ANNUAL_12M) > 15)

        // Offline cache persistence roundtrip
        licenseManager.saveCachedSubscriptionSettings(config)
        val loaded = licenseManager.loadCachedSubscriptionSettings()
        assertEquals(config.pro12mSar, loaded.pro12mSar)
        assertEquals(config.yerPerSarMicros, loaded.yerPerSarMicros)
        assertEquals(1, loaded.paymentMethods.size)
        assertEquals("الكريمي", loaded.paymentMethods.first().providerName)

        // SubscriptionRequest Map roundtrip
        val req = SubscriptionRequest(
            id = "req_100",
            userId = "uid_1",
            userEmail = "isp@example.com",
            hardwareDeviceId = "SAM-1111-2222",
            customerName = "شبكة النور",
            requestedTier = SubscriptionTier.ENTERPRISE,
            durationMonths = 12,
            currencyCode = "SAR",
            expectedAmount = 179L,
            paymentMethodId = "pm_1",
            paymentMethodName = "الكريمي",
            senderReference = "TX9988"
        )
        val restoredReq = SubscriptionRequest.fromMap("req_100", req.toMap())
        assertEquals(SubscriptionTier.ENTERPRISE, restoredReq.requestedTier)
        assertEquals(179L, restoredReq.expectedAmount)
        assertEquals("TX9988", restoredReq.senderReference)
    }

    @Test
    fun testNetworkDeviceLimitEnforcementInRepository() = kotlinx.coroutines.runBlocking {
        val repo = com.example.data.network.NetworkRepository(context)
        repo.deleteAllDevices()

        // Seed exactly 3 devices (new Starter Free cap)
        val dummyList = (1..SubscriptionLimits.FREE_MAX_DEVICES).map { i ->
            com.example.data.network.NetworkDevice(
                id = "dev_$i",
                name = "Device $i",
                ipAddress = "10.10.10.$i",
                deviceType = com.example.data.network.DeviceType.ROUTER
            )
        }
        repo.insertAll(dummyList)
        assertEquals(SubscriptionLimits.FREE_MAX_DEVICES, repo.devices.value.size)

        // Attempting to add 4th device on Free tier must return LimitReached
        licenseManager.deactivateLicense()
        val device4 = com.example.data.network.NetworkDevice(
            id = "dev_4",
            name = "Device 4",
            ipAddress = "10.10.10.4",
            deviceType = com.example.data.network.DeviceType.ACCESS_POINT
        )
        val result = repo.addOrUpdateDevice(device4)
        assertTrue("Device #4 must be blocked with LimitReached on Free tier", result is com.example.data.network.DeviceSaveResult.LimitReached)
        assertEquals(SubscriptionLimits.FREE_MAX_DEVICES, repo.devices.value.size)

        // Now activate Pro tier
        val token = generateTestToken(deviceId = licenseManager.hardwareDeviceId)
        licenseManager.activateLicenseKey(token)
        assertTrue(licenseManager.isPro())

        // In Pro tier, device 4 must be added successfully
        val proResult = repo.addOrUpdateDevice(device4)
        assertTrue("In Pro tier, device #4 must succeed", proResult is com.example.data.network.DeviceSaveResult.Success)
        assertEquals(SubscriptionLimits.FREE_MAX_DEVICES + 1, repo.devices.value.size)
    }
}
