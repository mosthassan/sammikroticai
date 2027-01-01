package com.example.subscription

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.reseller.ResellerEmailUidResolver
import com.example.data.reseller.ResellerTransactionEngine
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.ActivationVoucherStatus
import com.example.domain.subscription.AdminSubscriberPlanFilter
import com.example.domain.subscription.AdminSubscriberRecord
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.BillingCycle
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.RepeatTrialConfirmationRequiredException
import com.example.domain.subscription.ResellerApplication
import com.example.domain.subscription.ResellerApplicationStatus
import com.example.domain.subscription.ResellerBusinessType
import com.example.domain.subscription.ResellerQuotaKey
import com.example.domain.subscription.SubscriptionLimits
import com.example.domain.subscription.SubscriptionStatus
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

/**
 * Phase 36 verification suite covering all 4 pillars:
 * 1) Cloud Activation UID validation & WhatsApp activation payload priority.
 * 2) 7-day Pro Max (`ENTERPRISE`) Admin Trial with ZERO offline grace period, dynamic badge & filter.
 * 3) Expanded Reseller quotas (`ENTERPRISE_3M`, `ENTERPRISE_6M`), governance (debt ceiling, self-redemption,
 *    60-day voucher expiry, revocation), and cumulative same-tier voucher extension.
 * 4) Governed Reseller Application validation & 30-day rejection cooldown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudActivationAndResellerUpgradeTest {

    private lateinit var context: Context
    private lateinit var licenseManager: LicenseManager

    private val dayMs = 24L * 60L * 60L * 1000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("sam_mikrotik_license_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        licenseManager = LicenseManager(context)
        licenseManager.deactivateLicense()
    }

    // -------------------------------------------------------------------------
    // Pillar 1: Activation UID Validation & WhatsApp Message Priority
    // -------------------------------------------------------------------------

    @Test
    fun uidResolver_rejectsHardwareId_localPlaceholder_andSanitizedEmailIds() {
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("SAM-1234-5678"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("LOCAL_owner_01"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("user_at_gmail_com"))
        assertFalse(ResellerEmailUidResolver.isValidFirebaseAuthUid("owner@example.com"))
        assertTrue(ResellerEmailUidResolver.isValidFirebaseAuthUid("AbCdEfGhIjKlMnOpQrStUvWxYz12"))
    }

    @Test
    fun activationWhatsAppMessage_prioritizesGoogleEmailUidAndNetworkName() {
        val msg = SubscriptionLimits.buildActivationWhatsAppMessage(
            userEmail = "owner@isp-net.com",
            userUid = "uidRealFirebase1234567890",
            networkName = "شبكة الأفق",
            hardwareDeviceId = "SAM-ABCD-9999",
            planSummary = "Pro Max سنوي"
        )
        val emailIdx = msg.indexOf("owner@isp-net.com")
        val uidIdx = msg.indexOf("uidRealFirebase1234567890")
        val netIdx = msg.indexOf("شبكة الأفق")
        val hwIdx = msg.indexOf("SAM-ABCD-9999")

        assertTrue("Email must be present", emailIdx >= 0)
        assertTrue("UID must be present", uidIdx > emailIdx)
        assertTrue("Network name must be present", netIdx > uidIdx)
        assertTrue("Hardware device ID should remain secondary reference", hwIdx > netIdx)
    }

    // -------------------------------------------------------------------------
    // Pillar 2: 7-Day Pro Max Admin Trial — Zero Grace, Badge, Filter & Gate
    // -------------------------------------------------------------------------

    @Test
    fun adminTrial7d_activatesEnterpriseWithDynamicTrialBadge_andZeroOfflineGraceOnExpiry() {
        val now = System.currentTimeMillis()
        val expiresIn5Days = now + (5L * dayMs)

        licenseManager.applyCloudSubscription(
            tierName = SubscriptionTier.ENTERPRISE.name,
            expirationEpochMs = expiresIn5Days,
            customerName = "مشترك تجريبي",
            isActive = true,
            isTrial = true,
            source = "ADMIN_TRIAL_7D"
        )

        val activeStatus = licenseManager.subscriptionStatus.value
        assertEquals(SubscriptionTier.ENTERPRISE, activeStatus.tier)
        assertTrue(activeStatus.isTrial)
        assertFalse(activeStatus.isExpired)
        assertFalse(activeStatus.isGracePeriod)
        assertTrue(
            "Expected Pro Max trial badge, got: ${activeStatus.badgeLabelAr}",
            activeStatus.badgeLabelAr.startsWith("تجربة Pro Max")
        )

        // Expire by 1 hour — standard paid subscriptions get 7-day offline grace,
        // but ADMIN_TRIAL_7D MUST have ZERO extra grace and immediately revert to FREE.
        licenseManager.applyCloudSubscription(
            tierName = SubscriptionTier.ENTERPRISE.name,
            expirationEpochMs = now - (60L * 60L * 1000L),
            customerName = "مشترك تجريبي",
            isActive = true,
            isTrial = true,
            source = "ADMIN_TRIAL_7D"
        )

        val expiredStatus = licenseManager.subscriptionStatus.value
        assertEquals(SubscriptionTier.FREE, expiredStatus.tier)
        assertFalse(expiredStatus.isGracePeriod)
    }

    @Test
    fun standardPaidSubscription_stillReceivesOfflineGracePeriod() {
        val now = System.currentTimeMillis()
        // Expired 2 days ago (within 7-day offline grace window)
        licenseManager.applyCloudSubscription(
            tierName = SubscriptionTier.PRO.name,
            expirationEpochMs = now - (2L * dayMs),
            customerName = "مشترك مدفوع",
            isActive = true,
            isTrial = false,
            source = "ADMIN_MANUAL"
        )

        val status = licenseManager.subscriptionStatus.value
        assertEquals(SubscriptionTier.PRO, status.tier)
        assertTrue("Standard paid subscription should retain offline grace", status.isGracePeriod)
        assertFalse(status.isTrial)
    }

    @Test
    fun adminSubscriberPlanFilter_trial7dMatchesOnlyTrials() {
        val futureExpiry = System.currentTimeMillis() + (6L * dayMs)
        val trialRecord = AdminSubscriberRecord(
            uid = "u1",
            tier = SubscriptionTier.ENTERPRISE,
            isActive = true,
            expirationEpochMs = futureExpiry,
            isTrial = true,
            source = "ADMIN_TRIAL_7D",
            trialCount = 1
        )
        val paidEnterprise = AdminSubscriberRecord(
            uid = "u2",
            tier = SubscriptionTier.ENTERPRISE,
            isActive = true,
            expirationEpochMs = futureExpiry,
            isTrial = false,
            source = "ADMIN_MANUAL"
        )

        assertTrue(AdminSubscriberPlanFilter.TRIAL_7D.matches(trialRecord))
        assertFalse(AdminSubscriberPlanFilter.TRIAL_7D.matches(paidEnterprise))
        assertTrue(AdminSubscriberPlanFilter.PRO_MAX.matches(paidEnterprise))
        assertTrue(AdminSubscriberPlanFilter.ALL.matches(trialRecord))
    }

    @Test
    fun repeatTrialConfirmationException_carriesPreviousCountAndTimestamp() {
        val ex = RepeatTrialConfirmationRequiredException(
            trialCount = 2,
            lastTrialGrantedAtMs = 1_700_000_000_000L,
            message = "سبق منح العميل 2 تجربة"
        )
        assertEquals(2, ex.trialCount)
        assertEquals(1_700_000_000_000L, ex.lastTrialGrantedAtMs)
        assertTrue(ex.message.orEmpty().contains("2"))
    }

    // -------------------------------------------------------------------------
    // Pillar 3: Expanded Quotas (ENTERPRISE_3M/6M), Governance & Cumulative Renewal
    // -------------------------------------------------------------------------

    @Test
    fun resellerQuotaKeys_supportEnterprise3mAnd6m_andPreserveLegacy4KeyMaps() {
        val config = DynamicSubscriptionConfig()
        assertEquals(6, ResellerQuotaKey.entries.size)
        val ent3mPrice = config.priceInSar(SubscriptionTier.ENTERPRISE, BillingCycle.QUARTERLY_3M)
        val ent6mPrice = config.priceInSar(SubscriptionTier.ENTERPRISE, BillingCycle.SEMESTER_6M)
        assertTrue(ent3mPrice > 0L)
        assertTrue(ent6mPrice > 0L)
        assertTrue(ent6mPrice >= ent3mPrice)

        // Legacy 4-key map parses with 0 for new ENTERPRISE_3M/6M keys without crashing
        val legacyProfile = AppResellerProfile.fromMap(
            docId = "reseller_legacy_1",
            map = mapOf(
                "name" to "وكيل قديم",
                "isActive" to true,
                "commissionPercentBps" to 2500L,
                "quotas" to mapOf(
                    "PRO_3M" to 2L,
                    "PRO_6M" to 1L,
                    "PRO_1Y" to 4L,
                    "ENTERPRISE_1Y" to 1L
                )
            )
        )
        assertEquals(0, legacyProfile.quotaFor(ResellerQuotaKey.ENTERPRISE_3M))
        assertEquals(0, legacyProfile.quotaFor(ResellerQuotaKey.ENTERPRISE_6M))
        assertEquals(4, legacyProfile.quotaFor(ResellerQuotaKey.PRO_1Y))
        assertEquals(0L, legacyProfile.maxUnsettledBalanceSar)
    }

    @Test
    fun resellerGovernance_enforcesDebtCeiling_selfRedemptionBlock_60DayExpiry_andRevocation() {
        val now = 1_750_000_000_000L
        val reseller = AppResellerProfile(
            resellerUid = "uid_reseller_99",
            name = "وكيل صنعاء",
            isActive = true,
            commissionPercentBps = 2500, // 25% -> net due 75%
            quotas = mapOf(
                ResellerQuotaKey.ENTERPRISE_3M.key to 3,
                ResellerQuotaKey.ENTERPRISE_6M.key to 2
            ),
            unsettledBalanceDue = 900L,
            maxUnsettledBalanceSar = 1000L
        )

        // Sale of 200 SAR -> net due 150 -> 900 + 150 = 1050 > 1000 ceiling -> MUST FAIL
        val blockedByCeiling = ResellerTransactionEngine.executeVoucherIssuance(
            currentProfile = reseller,
            quotaKey = ResellerQuotaKey.ENTERPRISE_3M,
            salePriceSar = 200L,
            voucherCode = "ABCD2345EFGH",
            nowEpochMs = now
        )
        assertTrue(blockedByCeiling.isFailure)

        // Increase ceiling to 2000 -> succeeds and sets 60-day expiry
        val underCeiling = reseller.copy(maxUnsettledBalanceSar = 2000L)
        val issued = ResellerTransactionEngine.executeVoucherIssuance(
            currentProfile = underCeiling,
            quotaKey = ResellerQuotaKey.ENTERPRISE_3M,
            salePriceSar = 200L,
            voucherCode = "ABCD2345EFGH",
            nowEpochMs = now
        ).getOrThrow()

        assertEquals(2, issued.updatedProfile.quotaFor(ResellerQuotaKey.ENTERPRISE_3M))
        assertEquals(1050L, issued.updatedProfile.unsettledBalanceDue)
        assertEquals(now + ActivationVoucher.DEFAULT_UNUSED_EXPIRY_MS, issued.voucher.expiresAtEpochMs)

        // Self-redemption by same reseller UID MUST FAIL
        val selfRedeem = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = issued.voucher,
            redeemerUid = "uid_reseller_99",
            hardwareDeviceId = "DEV-01",
            nowEpochMs = now + dayMs
        )
        assertTrue(selfRedeem.isFailure)

        // Redemption after 61 days MUST FAIL
        val expiredRedeem = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = issued.voucher,
            redeemerUid = "uid_customer_1",
            hardwareDeviceId = "DEV-01",
            nowEpochMs = now + (61L * dayMs)
        )
        assertTrue(expiredRedeem.isFailure)

        // Revocation transitions UNUSED -> REVOKED and blocks subsequent redemption
        val revoked = ResellerTransactionEngine.applyVoucherRevocation(issued.voucher).getOrThrow()
        assertEquals(ActivationVoucherStatus.REVOKED, revoked.status)
        val redeemRevoked = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = revoked,
            redeemerUid = "uid_customer_1",
            hardwareDeviceId = "DEV-01",
            nowEpochMs = now + dayMs
        )
        assertTrue(redeemRevoked.isFailure)

        // Legacy voucher with expiresAtEpochMs == 0L never expires
        val legacyVoucher = issued.voucher.copy(expiresAtEpochMs = 0L)
        val legacyRedeem = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = legacyVoucher,
            redeemerUid = "uid_customer_2",
            hardwareDeviceId = "DEV-02",
            nowEpochMs = now + (120L * dayMs)
        )
        assertTrue(legacyRedeem.isSuccess)
    }

    @Test
    fun voucherActivation_extendsCumulativelyOnSamePaidTier_andReplacesTrialWithoutStacking() {
        val now = System.currentTimeMillis()
        // 1) Active paid PRO with 20 days remaining
        val initialExpiry = now + (20L * dayMs)
        licenseManager.applyCloudSubscription(
            tierName = SubscriptionTier.PRO.name,
            expirationEpochMs = initialExpiry,
            isActive = true,
            isTrial = false,
            source = "ADMIN_MANUAL"
        )

        val pro3mVoucher = ActivationVoucher(
            voucherCode = "PRO3M2345678",
            quotaKey = ResellerQuotaKey.PRO_3M.key,
            tier = SubscriptionTier.PRO,
            durationMonths = 3,
            issuedByResellerUid = "reseller_1",
            issuedByResellerName = "وكيل عدن",
            status = ActivationVoucherStatus.USED,
            usedAtEpochMs = now
        )
        val extended = licenseManager.activateFromResellerVoucher(pro3mVoucher).getOrThrow()
        assertNotNull(extended.expirationEpochMs)
        val expectedExtendedExpiry = initialExpiry + (90L * dayMs)
        assertEquals(expectedExtendedExpiry, extended.expirationEpochMs)

        // 2) Active 7-day ENTERPRISE trial should NOT stack onto paid ENTERPRISE voucher
        val trialExpiry = now + (6L * dayMs)
        licenseManager.applyCloudSubscription(
            tierName = SubscriptionTier.ENTERPRISE.name,
            expirationEpochMs = trialExpiry,
            isActive = true,
            isTrial = true,
            source = "ADMIN_TRIAL_7D"
        )
        val ent3mVoucher = ActivationVoucher(
            voucherCode = "ENT3M2345678",
            quotaKey = ResellerQuotaKey.ENTERPRISE_3M.key,
            tier = SubscriptionTier.ENTERPRISE,
            durationMonths = 3,
            issuedByResellerUid = "reseller_1",
            issuedByResellerName = "وكيل عدن",
            status = ActivationVoucherStatus.USED,
            usedAtEpochMs = now
        )
        val activatedFromTrial = licenseManager.activateFromResellerVoucher(ent3mVoucher).getOrThrow()
        assertEquals(now + (90L * dayMs), activatedFromTrial.expirationEpochMs)
        assertFalse(activatedFromTrial.isTrial)
    }

    // -------------------------------------------------------------------------
    // Pillar 4: Governed Reseller Applications & 30-Day Rejection Cooldown
    // -------------------------------------------------------------------------

    @Test
    fun resellerApplication_requiresTermsAgreement_andEnforces30DayRejectionCooldown() {
        val now = 1_760_000_000_000L
        val draft = ResellerApplication(
            applicantUid = "uid_applicant_1",
            applicantEmail = "Owner@Network.COM",
            fullName = "أحمد الشبكي",
            phone = "771234567",
            country = "اليمن",
            region = "صنعاء",
            businessType = ResellerBusinessType.NETWORK_OWNER,
            estimatedNetworksCount = 15,
            acceptedTermsVersion = ""
        )

        // Missing terms acceptance MUST fail
        assertTrue(
            ResellerTransactionEngine.validateApplicationSubmission(draft, nowEpochMs = now).isFailure
        )

        val validDraft = draft.copy(acceptedTermsVersion = ResellerApplication.RESELLER_TERMS_VERSION)
        val accepted = ResellerTransactionEngine.validateApplicationSubmission(validDraft, nowEpochMs = now)
            .getOrThrow()
        assertEquals("owner@network.com", accepted.applicantEmail)
        assertEquals(ResellerApplicationStatus.PENDING, accepted.status)

        // Duplicate while PENDING MUST fail
        assertTrue(
            ResellerTransactionEngine.validateApplicationSubmission(
                validDraft,
                existingApplication = accepted,
                nowEpochMs = now + dayMs
            ).isFailure
        )

        // Rejected 10 days ago -> still inside 30-day cooldown -> MUST fail
        val rejectedApp = accepted.copy(
            status = ResellerApplicationStatus.REJECTED,
            reviewedAtEpochMs = now,
            rejectionReason = "بيانات غير مكتملة"
        )
        assertFalse(rejectedApp.canReapplyAt(now + (10L * dayMs)))
        assertEquals(20, rejectedApp.remainingCooldownDaysAt(now + (10L * dayMs)))
        assertTrue(
            ResellerTransactionEngine.validateApplicationSubmission(
                validDraft,
                existingApplication = rejectedApp,
                nowEpochMs = now + (10L * dayMs)
            ).isFailure
        )

        // After 31 days -> cooldown elapsed -> MUST succeed
        assertTrue(rejectedApp.canReapplyAt(now + (31L * dayMs)))
        assertTrue(
            ResellerTransactionEngine.validateApplicationSubmission(
                validDraft,
                existingApplication = rejectedApp,
                nowEpochMs = now + (31L * dayMs)
            ).isSuccess
        )
    }

    @Test
    fun subscriptionStatus_formatsProMaxTrialBadgeCorrectly() {
        val now = System.currentTimeMillis()
        val status = SubscriptionStatus(
            tier = SubscriptionTier.ENTERPRISE,
            isActive = true,
            isPro = true,
            expirationEpochMs = now + (7L * dayMs) - 60_000L,
            isTrial = true,
            lastVerifiedEpochMs = now
        )
        assertEquals("تجربة Pro Max (7 يوم)", status.badgeLabelAr)
    }

    @Test
    fun firestoreRulesUpdateMaps_containStrictlyAllowedHasOnlyKeys() {
        val now = 1_760_000_000_000L
        val reseller = AppResellerProfile(
            resellerUid = "reseller_legacy",
            name = "وكيل",
            quotas = mapOf(ResellerQuotaKey.PRO_1Y.key to 4),
            totalSoldCount = 1,
            totalSoldAmount = 100L,
            totalCommissionEarned = 25L,
            unsettledBalanceDue = 75L,
            maxUnsettledBalanceSar = 500L,
            updatedAtEpochMs = now
        )
        val issuanceMap = ResellerTransactionEngine.buildResellerIssuanceUpdateMap(reseller)
        assertEquals(
            setOf(
                "quotas",
                "totalSoldCount",
                "totalSoldAmount",
                "totalCommissionEarned",
                "unsettledBalanceDue",
                "updatedAtEpochMs"
            ),
            issuanceMap.keys
        )

        val redeemed = ActivationVoucher(
            voucherCode = "ABCD2345EFGH",
            status = ActivationVoucherStatus.USED,
            usedByUid = "uid_cust_1",
            usedByDeviceId = "DEV-99",
            usedAtEpochMs = now,
            expiresAtEpochMs = 0L
        )
        val redemptionMap = ResellerTransactionEngine.buildVoucherRedemptionUpdateMap(redeemed)
        assertEquals(
            setOf("status", "usedByUid", "usedByDeviceId", "usedAtEpochMs"),
            redemptionMap.keys
        )

        val reapplyApp = ResellerApplication(
            applicantUid = "uid_app_1",
            applicantEmail = "app@example.com",
            fullName = "أحمد الشبكي",
            phone = "771234567",
            country = "اليمن",
            region = "صنعاء",
            businessType = ResellerBusinessType.NETWORK_OWNER,
            estimatedNetworksCount = 10,
            notes = "إعادة تقديم",
            acceptedTermsVersion = ResellerApplication.RESELLER_TERMS_VERSION,
            acceptedTermsAtEpochMs = now,
            status = ResellerApplicationStatus.PENDING,
            rejectionReason = "",
            createdAtEpochMs = now,
            reviewedAtEpochMs = 0L,
            reviewedBy = ""
        )
        val reapplyMap = ResellerTransactionEngine.buildApplicationReapplyUpdateMap(reapplyApp)
        assertEquals(
            setOf(
                "fullName",
                "phone",
                "country",
                "region",
                "businessType",
                "estimatedNetworksCount",
                "notes",
                "acceptedTermsVersion",
                "acceptedTermsAtEpochMs",
                "status",
                "rejectionReason",
                "createdAtEpochMs",
                "reviewedAtEpochMs",
                "reviewedBy"
            ),
            reapplyMap.keys
        )
        assertFalse(reapplyMap.containsKey("reviewedAtServer"))
        assertFalse(reapplyMap.containsKey("applicantUid"))
        assertFalse(reapplyMap.containsKey("applicantEmail"))
    }
}
