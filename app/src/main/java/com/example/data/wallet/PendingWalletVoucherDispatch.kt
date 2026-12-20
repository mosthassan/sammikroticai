package com.example.data.wallet

import android.content.Context
import androidx.annotation.Keep
import com.example.data.auth.AppUserRole
import org.json.JSONObject

/**
 * Local temporary reservation for a POS Digital Wallet voucher being dispatched via WhatsApp/Share.
 *
 * CRITICAL SAFETY GUARANTEE:
 * - While this reservation exists, the voucher remains `AVAILABLE` in Firestore (zero premature burn
 *   and zero changes to `firestore.rules`).
 * - Once the merchant returns from WhatsApp and taps "Confirm Sale", the atomic Firestore transaction
 *   marks the voucher `SOLD`.
 * - If the merchant cancels/backs out without sending, clearing this reservation returns the voucher
 *   instantly to available stock with zero loss.
 */
@Keep
data class PendingWalletVoucherDispatch(
    val voucherId: String,
    val code: String,
    val password: String = "",
    val profileName: String,
    val packageId: String = "",
    val price: Long,
    val networkId: String,
    val holderId: String,
    val customerPhone: String = "",
    val formattedMessage: String,
    val reservedAtMillis: Long = System.currentTimeMillis(),
    val dispatchedAtMillis: Long? = null,
    val dispatchTargetCode: String? = null,
    val isSpecificSelection: Boolean = false
) {
    val hasBeenDispatchedExternally: Boolean
        get() = dispatchedAtMillis != null

    fun toJsonString(): String {
        val obj = JSONObject().apply {
            put("voucherId", voucherId)
            put("code", code)
            put("password", password)
            put("profileName", profileName)
            put("packageId", packageId)
            put("price", price)
            put("networkId", networkId)
            put("holderId", holderId)
            put("customerPhone", customerPhone)
            put("formattedMessage", formattedMessage)
            put("reservedAtMillis", reservedAtMillis)
            if (dispatchedAtMillis != null) {
                put("dispatchedAtMillis", dispatchedAtMillis)
            }
            if (!dispatchTargetCode.isNullOrBlank()) {
                put("dispatchTargetCode", dispatchTargetCode)
            }
            put("isSpecificSelection", isSpecificSelection)
        }
        return obj.toString()
    }

    companion object {
        fun fromJsonString(raw: String?): PendingWalletVoucherDispatch? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val voucherId = obj.optString("voucherId", "").trim()
                val code = obj.optString("code", "").trim()
                if (voucherId.isBlank() || code.isBlank()) return null
                PendingWalletVoucherDispatch(
                    voucherId = voucherId,
                    code = code,
                    password = obj.optString("password", ""),
                    profileName = obj.optString("profileName", ""),
                    packageId = obj.optString("packageId", ""),
                    price = obj.optLong("price", 0L),
                    networkId = obj.optString("networkId", ""),
                    holderId = obj.optString("holderId", ""),
                    customerPhone = obj.optString("customerPhone", ""),
                    formattedMessage = obj.optString("formattedMessage", ""),
                    reservedAtMillis = obj.optLong("reservedAtMillis", 0L),
                    dispatchedAtMillis = if (obj.has("dispatchedAtMillis") && !obj.isNull("dispatchedAtMillis")) {
                        obj.optLong("dispatchedAtMillis")
                    } else null,
                    dispatchTargetCode = obj.optString("dispatchTargetCode", "").takeIf { it.isNotBlank() },
                    isSpecificSelection = obj.optBoolean("isSpecificSelection", false)
                )
            }.getOrNull()
        }
    }
}

/**
 * Lightweight local persistence store for [PendingWalletVoucherDispatch] so an in-progress WhatsApp
 * voucher handoff survives Android backgrounding or process recreation while WhatsApp is open.
 */
class PendingWalletDispatchStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): PendingWalletVoucherDispatch? {
        val raw = runCatching { prefs.getString(KEY_PENDING_DISPATCH, null) }.getOrNull()
        return PendingWalletVoucherDispatch.fromJsonString(raw)
    }

    fun save(pending: PendingWalletVoucherDispatch) {
        runCatching {
            prefs.edit().putString(KEY_PENDING_DISPATCH, pending.toJsonString()).apply()
        }
    }

    fun clear() {
        runCatching {
            prefs.edit().remove(KEY_PENDING_DISPATCH).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "sam_pos_wallet_pending_dispatch"
        private const val KEY_PENDING_DISPATCH = "active_pending_voucher_json"
    }
}

/**
 * Pure, unit-testable state policy for POS Wallet temporary reservations & cloud reconciliation.
 */
object PosWalletReservationPolicy {

    /**
     * Checks whether [voucher] belongs to [holderId] (including POS financial `partyId` matching)
     * and is still `AVAILABLE`.
     */
    fun isOwnedAndAvailable(
        voucher: WalletVoucher,
        holderId: String,
        activeRole: AppUserRole
    ): Boolean {
        val cleanHolder = holderId.trim()
        if (cleanHolder.isBlank()) return false
        if (voucher.status != WalletVoucherStatus.AVAILABLE) return false
        return voucher.holderId == cleanHolder ||
            (activeRole == AppUserRole.POS_MERCHANT &&
                !voucher.partyId.isNullOrBlank() &&
                voucher.partyId == cleanHolder)
    }

    /**
     * Selects the oldest owned `AVAILABLE` voucher matching [profileName] / [packageId],
     * strictly excluding any voucher currently reserved locally ([excludedVoucherId]).
     */
    fun selectNextAvailableVoucher(
        vouchers: List<WalletVoucher>,
        holderId: String,
        activeRole: AppUserRole,
        profileName: String,
        packageId: String = "",
        excludedVoucherId: String? = null
    ): WalletVoucher? {
        val cleanProfile = profileName.trim()
        val cleanPkg = packageId.trim()
        return vouchers
            .asSequence()
            .filter { v ->
                isOwnedAndAvailable(v, holderId, activeRole) &&
                    (excludedVoucherId.isNullOrBlank() || v.id != excludedVoucherId) &&
                    (v.profileName.equals(cleanProfile, ignoreCase = true) ||
                        (cleanPkg.isNotBlank() && v.packageId == cleanPkg))
            }
            .sortedWith(compareBy<WalletVoucher> { it.createdAt }.thenBy { it.code })
            .firstOrNull()
    }

    /**
     * Reconciles a locally persisted pending reservation against the latest cloud snapshot.
     * - If the voucher is no longer in the holder's cloud wallet or was already marked `SOLD`
     *   (for example from another device), returns `null` so no stale confirmation prompt appears.
     * - If cloud snapshot is empty (e.g., still syncing or temporarily offline), preserves [pending].
     */
    fun reconcilePendingWithCloud(
        pending: PendingWalletVoucherDispatch?,
        cloudVouchers: List<WalletVoucher>,
        activeHolderId: String,
        activeNetworkId: String
    ): PendingWalletVoucherDispatch? {
        if (pending == null) return null
        if (activeNetworkId.isNotBlank() && pending.networkId.isNotBlank() && pending.networkId != activeNetworkId) {
            return null
        }
        if (activeHolderId.isNotBlank() && pending.holderId.isNotBlank() && pending.holderId != activeHolderId) {
            return null
        }
        if (cloudVouchers.isEmpty()) return pending

        val match = cloudVouchers.firstOrNull { it.id == pending.voucherId } ?: return null
        val ownedByHolder = activeHolderId.isBlank() ||
            match.holderId == activeHolderId ||
            (!match.partyId.isNullOrBlank() && match.partyId == activeHolderId)
        return if (match.status == WalletVoucherStatus.AVAILABLE && ownedByHolder) pending else null
    }

    /**
     * Determines whether the return-from-WhatsApp confirmation dialog should be shown automatically.
     */
    fun shouldShowReturnConfirmationDialog(
        pending: PendingWalletVoucherDispatch?,
        isConfirming: Boolean
    ): Boolean {
        return pending != null && pending.hasBeenDispatchedExternally && !isConfirming
    }
}
