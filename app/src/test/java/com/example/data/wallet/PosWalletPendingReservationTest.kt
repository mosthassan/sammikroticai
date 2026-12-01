package com.example.data.wallet

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.util.WhatsAppDispatchTarget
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
class PosWalletPendingReservationTest {

    private lateinit var app: Application
    private lateinit var store: PendingWalletDispatchStore

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        store = PendingWalletDispatchStore(app)
        store.clear()
    }

    @Test
    fun `PendingWalletVoucherDispatch persists and restores losslessly across store instances`() {
        val original = PendingWalletVoucherDispatch(
            voucherId = "NET1_84920174",
            code = "84920174",
            password = "pass",
            profileName = "فئة 500",
            packageId = "PKG_500",
            price = 500L,
            networkId = "NET1",
            holderId = "PARTY_POS_1",
            customerPhone = "777123456",
            formattedMessage = "رمز الكرت: 84920174",
            reservedAtMillis = 1700000000000L,
            dispatchedAtMillis = 1700000005000L,
            dispatchTargetCode = WhatsAppDispatchTarget.WHATSAPP_BUSINESS.code,
            isSpecificSelection = true
        )

        store.save(original)

        val reloadedStore = PendingWalletDispatchStore(app)
        val restored = reloadedStore.load()
        assertNotNull(restored)
        assertEquals(original, restored)
        assertTrue(restored!!.hasBeenDispatchedExternally)

        reloadedStore.clear()
        assertNull(PendingWalletDispatchStore(app).load())
    }

    @Test
    fun `selectNextAvailableVoucher picks oldest POS owned card and excludes locally reserved card`() {
        val v1 = WalletVoucher(
            id = "NET1_1001",
            code = "1001",
            profileName = "فئة 200",
            packageId = "PKG_200",
            price = 200L,
            networkId = "NET1",
            holderId = "POS_SHOP_1",
            partyId = "PARTY_POS_1",
            status = WalletVoucherStatus.AVAILABLE,
            createdAt = 100L
        )
        val v2 = v1.copy(id = "NET1_1002", code = "1002", createdAt = 200L)
        val vSold = v1.copy(id = "NET1_1000", code = "1000", status = WalletVoucherStatus.SOLD, createdAt = 50L)
        val otherPos = v1.copy(id = "NET1_9999", code = "9999", holderId = "OTHER_POS", partyId = "OTHER_PARTY", createdAt = 10L)

        val all = listOf(v2, vSold, otherPos, v1)

        // First pick chooses v1 (oldest AVAILABLE owned by PARTY_POS_1)
        val first = PosWalletReservationPolicy.selectNextAvailableVoucher(
            vouchers = all,
            holderId = "PARTY_POS_1",
            activeRole = AppUserRole.POS_MERCHANT,
            profileName = "فئة 200",
            excludedVoucherId = null
        )
        assertEquals("NET1_1001", first?.id)

        // Excluding locally reserved v1 chooses v2 so the reserved card can never be double-picked
        val second = PosWalletReservationPolicy.selectNextAvailableVoucher(
            vouchers = all,
            holderId = "PARTY_POS_1",
            activeRole = AppUserRole.POS_MERCHANT,
            profileName = "فئة 200",
            excludedVoucherId = v1.id
        )
        assertEquals("NET1_1002", second?.id)
    }

    @Test
    fun `shouldShowReturnConfirmationDialog only fires after external dispatch and when not confirming`() {
        val beforeDispatch = PendingWalletVoucherDispatch(
            voucherId = "NET1_1001",
            code = "1001",
            profileName = "فئة 200",
            price = 200L,
            networkId = "NET1",
            holderId = "PARTY_POS_1",
            formattedMessage = "msg",
            dispatchedAtMillis = null
        )
        assertFalse(PosWalletReservationPolicy.shouldShowReturnConfirmationDialog(beforeDispatch, isConfirming = false))

        val afterDispatch = beforeDispatch.copy(
            dispatchedAtMillis = System.currentTimeMillis(),
            dispatchTargetCode = WhatsAppDispatchTarget.WHATSAPP_OFFICIAL.code
        )
        assertTrue(PosWalletReservationPolicy.shouldShowReturnConfirmationDialog(afterDispatch, isConfirming = false))
        assertFalse(PosWalletReservationPolicy.shouldShowReturnConfirmationDialog(afterDispatch, isConfirming = true))
        assertFalse(PosWalletReservationPolicy.shouldShowReturnConfirmationDialog(null, isConfirming = false))
    }

    @Test
    fun `reconcilePendingWithCloud preserves reservation while AVAILABLE and clears if SOLD elsewhere`() {
        val pending = PendingWalletVoucherDispatch(
            voucherId = "NET1_1001",
            code = "1001",
            profileName = "فئة 200",
            price = 200L,
            networkId = "NET1",
            holderId = "PARTY_POS_1",
            formattedMessage = "msg",
            dispatchedAtMillis = 12345L
        )
        val availableCloud = WalletVoucher(
            id = "NET1_1001",
            code = "1001",
            profileName = "فئة 200",
            price = 200L,
            networkId = "NET1",
            holderId = "PARTY_POS_1",
            status = WalletVoucherStatus.AVAILABLE
        )

        // While still AVAILABLE in cloud -> keep pending reservation intact (zero premature deduction!)
        assertNotNull(
            PosWalletReservationPolicy.reconcilePendingWithCloud(
                pending = pending,
                cloudVouchers = listOf(availableCloud),
                activeHolderId = "PARTY_POS_1",
                activeNetworkId = "NET1"
            )
        )

        // If marked SOLD on another device -> clear stale reservation automatically
        val soldCloud = availableCloud.copy(status = WalletVoucherStatus.SOLD)
        assertNull(
            PosWalletReservationPolicy.reconcilePendingWithCloud(
                pending = pending,
                cloudVouchers = listOf(soldCloud),
                activeHolderId = "PARTY_POS_1",
                activeNetworkId = "NET1"
            )
        )

        // If user switched to a different linked network -> clear old network's pending reservation
        assertNull(
            PosWalletReservationPolicy.reconcilePendingWithCloud(
                pending = pending,
                cloudVouchers = listOf(availableCloud),
                activeHolderId = "PARTY_POS_1",
                activeNetworkId = "NET2"
            )
        )
    }
}
