package com.example

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.example.data.reseller.ResellerTransactionEngine
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.ActivationVoucherCodeGenerator
import com.example.domain.subscription.ActivationVoucherStatus
import com.example.domain.subscription.AdminAuthPolicy
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.ResellerCommissionCalculator
import com.example.domain.subscription.ResellerQuotaKey
import com.example.domain.subscription.ResellerSaleLedgerEntry
import com.example.domain.subscription.SubscriptionTier
import com.example.util.LicenseManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class ResellerVoucherSystemUnitTest {

    @Test
    fun voucherCodeGenerator_producesValid12CharCodesAndFormatsCleanly() {
        val code1 = ActivationVoucherCodeGenerator.generate12CharCode()
        val code2 = ActivationVoucherCodeGenerator.generate12CharCode()
        assertEquals(12, code1.length)
        assertEquals(12, code2.length)
        assertTrue(code1 != code2)

        val formatted = ActivationVoucherCodeGenerator.formatDisplayCode(code1)
        assertEquals(14, formatted.length) // XXXX-XXXX-XXXX
        assertEquals(code1, ActivationVoucherCodeGenerator.normalizeCode("  $formatted  "))
    }

    @Test
    fun commissionCalculator_computesExactIntegerBreakdown() {
        // 25% of 100 SAR = 25 commission, 75 due to admin
        val b1 = ResellerCommissionCalculator.calculateSaleBreakdown(100L, 2500)
        assertEquals(100L, b1.grossAmountSar)
        assertEquals(25L, b1.commissionEarnedSar)
        assertEquals(75L, b1.netDueToAdminSar)
        assertEquals(b1.grossAmountSar, b1.commissionEarnedSar + b1.netDueToAdminSar)

        // 25% of 89 SAR = 22.25 -> rounds to 22 commission, 67 due to admin
        val b2 = ResellerCommissionCalculator.calculateSaleBreakdown(89L, 2500)
        assertEquals(22L, b2.commissionEarnedSar)
        assertEquals(67L, b2.netDueToAdminSar)
        assertEquals(89L, b2.commissionEarnedSar + b2.netDueToAdminSar)

        // Parsing decimal percent strings
        assertEquals(2550, ResellerCommissionCalculator.percentToBps("25.5"))
        assertEquals("25.5%", ResellerCommissionCalculator.bpsToDisplayPercent(2550))
        assertEquals("25%", ResellerCommissionCalculator.bpsToDisplayPercent(2500))
    }

    @Test
    fun issueVoucher_deductsQuotaUpdatesBalancesAndCreatesLedgerAtomically() {
        val reseller = AppResellerProfile(
            resellerUid = "reseller_uid_1",
            name = "مكتب النور للتقنية",
            region = "صنعاء",
            isActive = true,
            commissionPercentBps = 2500, // 25%
            quotas = mapOf(
                ResellerQuotaKey.PRO_3M.key to 0,
                ResellerQuotaKey.PRO_6M.key to 2,
                ResellerQuotaKey.PRO_1Y.key to 5,
                ResellerQuotaKey.ENTERPRISE_1Y.key to 1
            )
        )

        val res = ResellerTransactionEngine.executeVoucherIssuance(
            currentProfile = reseller,
            quotaKey = ResellerQuotaKey.PRO_1Y,
            salePriceSar = 89L,
            directDeviceId = null,
            voucherCode = "ABCD2345EFGH"
        )
        assertTrue(res.isSuccess)
        val outcome = res.getOrThrow()

        assertEquals(4, outcome.updatedProfile.quotaFor(ResellerQuotaKey.PRO_1Y))
        assertEquals(1, outcome.updatedProfile.totalSoldCount)
        assertEquals(89L, outcome.updatedProfile.totalSoldAmount)
        assertEquals(22L, outcome.updatedProfile.totalCommissionEarned)
        assertEquals(67L, outcome.updatedProfile.unsettledBalanceDue)

        assertEquals(ActivationVoucherStatus.UNUSED, outcome.voucher.status)
        assertEquals(SubscriptionTier.PRO, outcome.voucher.tier)
        assertEquals(12, outcome.voucher.durationMonths)
        assertEquals("reseller_uid_1", outcome.voucher.issuedByResellerUid)

        assertEquals(ResellerSaleLedgerEntry.MODE_VOUCHER_CODE, outcome.ledgerEntry.activationMode)
        assertEquals(22L, outcome.ledgerEntry.commissionEarnedSar)
        assertEquals(67L, outcome.ledgerEntry.netDueToAdminSar)
    }

    @Test
    fun issueVoucher_failsWhenQuotaZeroOrResellerInactive() {
        val emptyQuotaReseller = AppResellerProfile(
            resellerUid = "r_empty",
            isActive = true,
            quotas = mapOf(ResellerQuotaKey.PRO_1Y.key to 0)
        )
        val emptyRes = ResellerTransactionEngine.executeVoucherIssuance(
            currentProfile = emptyQuotaReseller,
            quotaKey = ResellerQuotaKey.PRO_1Y,
            salePriceSar = 89L
        )
        assertTrue(emptyRes.isFailure)

        val suspendedReseller = AppResellerProfile(
            resellerUid = "r_inactive",
            isActive = false,
            quotas = mapOf(ResellerQuotaKey.PRO_1Y.key to 10)
        )
        val inactiveRes = ResellerTransactionEngine.executeVoucherIssuance(
            currentProfile = suspendedReseller,
            quotaKey = ResellerQuotaKey.PRO_1Y,
            salePriceSar = 89L
        )
        assertTrue(inactiveRes.isFailure)
    }

    @Test
    fun redeemVoucher_succeedsOnce_blocksReuseAndRevoked_andActivatesLicenseManager() {
        val unusedVoucher = ActivationVoucher(
            voucherCode = "WXYZ6789MNPR",
            quotaKey = ResellerQuotaKey.PRO_1Y.key,
            tier = SubscriptionTier.PRO,
            durationMonths = 12,
            issuedByResellerUid = "reseller_1",
            issuedByResellerName = "وكيل عدن",
            status = ActivationVoucherStatus.UNUSED,
            salePriceSar = 89L
        )

        // First redemption succeeds
        val firstRedeem = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = unusedVoucher,
            redeemerUid = "customer_uid_99",
            hardwareDeviceId = "SAM-1234-5678-90AB"
        )
        assertTrue(firstRedeem.isSuccess)
        val usedVoucher = firstRedeem.getOrThrow()
        assertEquals(ActivationVoucherStatus.USED, usedVoucher.status)
        assertEquals("customer_uid_99", usedVoucher.usedByUid)
        assertEquals("SAM-1234-5678-90AB", usedVoucher.usedByDeviceId)
        assertNotNull(usedVoucher.usedAtEpochMs)

        // Second redemption attempt MUST fail (prevent reuse!)
        val secondRedeem = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = usedVoucher,
            redeemerUid = "other_customer_uid",
            hardwareDeviceId = "SAM-AAAA-BBBB-CCCC"
        )
        assertTrue(secondRedeem.isFailure)

        // Revoked voucher MUST fail
        val revokedRedeem = ResellerTransactionEngine.executeVoucherRedemption(
            voucher = unusedVoucher.copy(status = ActivationVoucherStatus.REVOKED),
            redeemerUid = "customer_uid_99",
            hardwareDeviceId = "SAM-1234-5678-90AB"
        )
        assertTrue(revokedRedeem.isFailure)

        // LicenseManager immediately unlocks PRO tier from redeemed voucher
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lm = LicenseManager(context)
        val activation = lm.activateFromResellerVoucher(usedVoucher)
        assertTrue(activation.isSuccess)
        val status = activation.getOrThrow()
        assertTrue(status.isPro)
        assertEquals(SubscriptionTier.PRO, status.tier)
        assertTrue(lm.isPro())
    }

    @Test
    fun adminQuotaRechargeAndSettlement_updateBalancesProperly() {
        val reseller = AppResellerProfile(
            resellerUid = "r_settle",
            name = "وكيل تعز",
            isActive = true,
            quotas = mapOf(ResellerQuotaKey.PRO_1Y.key to 2),
            totalSoldCount = 5,
            totalSoldAmount = 445L,
            totalCommissionEarned = 111L,
            unsettledBalanceDue = 334L
        )

        val recharged = ResellerTransactionEngine.applyQuotaRecharge(
            profile = reseller,
            deltas = mapOf(ResellerQuotaKey.PRO_1Y.key to 10, ResellerQuotaKey.ENTERPRISE_1Y.key to 3)
        )
        assertEquals(12, recharged.quotaFor(ResellerQuotaKey.PRO_1Y))
        assertEquals(3, recharged.quotaFor(ResellerQuotaKey.ENTERPRISE_1Y))

        val settled = ResellerTransactionEngine.applySettlement(recharged)
        assertEquals(0L, settled.unsettledBalanceDue)
        assertEquals(445L, settled.totalSoldAmount) // historical sales remain intact
        assertEquals(111L, settled.totalCommissionEarned) // historical earnings remain intact

        assertTrue(AdminAuthPolicy.canManageAppResellers("mosthassan.ye4@gmail.com"))
        assertFalse(AdminAuthPolicy.canManageAppResellers("reseller@example.com"))
        assertTrue(AdminAuthPolicy.isActiveReseller(settled))
        assertFalse(AdminAuthPolicy.isActiveReseller(settled.copy(isActive = false)))
    }

    @Test
    fun firestoreRules_enforcesResellerAndSingleUseVoucherSecurity() {
        val rulesFile = listOf(File("firestore.rules"), File("../firestore.rules")).firstOrNull { it.exists() }
        assertNotNull("firestore.rules must exist", rulesFile)
        val text = rulesFile?.readText().orEmpty()
        assertTrue(text.contains("match /app_resellers/{resellerUid}"))
        assertTrue(text.contains("match /activation_vouchers/{voucherCode}"))
        assertTrue(text.contains("match /reseller_sales_ledger/{entryId}"))
        assertTrue(text.contains("resource.data.get('status', '') == 'UNUSED'"))
        assertTrue(text.contains("request.resource.data.get('status', '') == 'USED'"))
    }
}
