package com.example.data.reseller

import android.content.Context
import android.util.Log
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.ActivationVoucherCodeGenerator
import com.example.domain.subscription.ActivationVoucherStatus
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.ResellerCommissionCalculator
import com.example.domain.subscription.ResellerQuotaKey
import com.example.domain.subscription.ResellerSaleLedgerEntry
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

data class ResellerIssuanceOutcome(
    val updatedProfile: AppResellerProfile,
    val voucher: ActivationVoucher,
    val ledgerEntry: ResellerSaleLedgerEntry
)

/**
 * Pure, deterministic transactional state-transition engine for App Resellers & Activation Vouchers.
 * Used identically inside live Firestore Transactions and local JVM unit tests.
 */
object ResellerTransactionEngine {

    fun executeVoucherIssuance(
        currentProfile: AppResellerProfile,
        quotaKey: ResellerQuotaKey,
        salePriceSar: Long,
        directDeviceId: String? = null,
        voucherCode: String = ActivationVoucherCodeGenerator.generate12CharCode(),
        ledgerId: String = UUID.randomUUID().toString(),
        nowEpochMs: Long = System.currentTimeMillis()
    ): Result<ResellerIssuanceOutcome> {
        if (!currentProfile.isActive) {
            return Result.failure(IllegalStateException("حساب الوكيل موقوف حالياً. تواصل مع إدارة النظام."))
        }
        val currentQuota = currentProfile.quotaFor(quotaKey)
        if (currentQuota < 1) {
            return Result.failure(IllegalStateException("لا يوجد رصيد كافٍ في حصتك لباقة (${quotaKey.titleAr}). اطلب شحن الحصة من الإدارة."))
        }

        val cleanCode = ActivationVoucherCodeGenerator.normalizeCode(voucherCode)
        if (cleanCode.length != 12) {
            return Result.failure(IllegalArgumentException("كود التفعيل يجب أن يتكون من 12 خانة صالحة."))
        }

        val cleanDirectDevice = directDeviceId?.trim().orEmpty()
        val isDirect = cleanDirectDevice.isNotBlank()

        val financials = ResellerCommissionCalculator.calculateSaleBreakdown(
            saleAmountSar = salePriceSar,
            commissionPercentBps = currentProfile.commissionPercentBps
        )

        val updatedQuotas = currentProfile.quotas.toMutableMap().apply {
            this[quotaKey.key] = (currentQuota - 1).coerceAtLeast(0)
        }

        val updatedProfile = currentProfile.copy(
            quotas = updatedQuotas,
            totalSoldCount = currentProfile.totalSoldCount + 1,
            totalSoldAmount = currentProfile.totalSoldAmount + financials.grossAmountSar,
            totalCommissionEarned = currentProfile.totalCommissionEarned + financials.commissionEarnedSar,
            unsettledBalanceDue = currentProfile.unsettledBalanceDue + financials.netDueToAdminSar,
            updatedAtEpochMs = nowEpochMs
        )

        val voucher = ActivationVoucher(
            voucherCode = cleanCode,
            quotaKey = quotaKey.key,
            tier = quotaKey.tier,
            durationMonths = quotaKey.durationMonths,
            issuedByResellerUid = currentProfile.resellerUid,
            issuedByResellerName = currentProfile.name,
            status = if (isDirect) ActivationVoucherStatus.USED else ActivationVoucherStatus.UNUSED,
            usedByUid = if (isDirect) "DIRECT:$cleanDirectDevice" else "",
            usedByDeviceId = cleanDirectDevice,
            usedAtEpochMs = if (isDirect) nowEpochMs else null,
            salePriceSar = financials.grossAmountSar,
            createdAtEpochMs = nowEpochMs
        )

        val ledgerEntry = ResellerSaleLedgerEntry(
            id = ledgerId,
            resellerUid = currentProfile.resellerUid,
            resellerName = currentProfile.name,
            voucherCode = cleanCode,
            quotaKey = quotaKey.key,
            tier = quotaKey.tier,
            durationMonths = quotaKey.durationMonths,
            saleAmountSar = financials.grossAmountSar,
            commissionPercentBps = currentProfile.commissionPercentBps,
            commissionEarnedSar = financials.commissionEarnedSar,
            netDueToAdminSar = financials.netDueToAdminSar,
            activationMode = if (isDirect) ResellerSaleLedgerEntry.MODE_DIRECT_DEVICE else ResellerSaleLedgerEntry.MODE_VOUCHER_CODE,
            targetDeviceId = cleanDirectDevice,
            createdAtEpochMs = nowEpochMs
        )

        return Result.success(
            ResellerIssuanceOutcome(
                updatedProfile = updatedProfile,
                voucher = voucher,
                ledgerEntry = ledgerEntry
            )
        )
    }

    fun executeVoucherRedemption(
        voucher: ActivationVoucher?,
        redeemerUid: String,
        hardwareDeviceId: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Result<ActivationVoucher> {
        if (voucher == null) {
            return Result.failure(IllegalArgumentException("كود التفعيل غير موجود. تأكد من إدخال الـ 12 خانة بشكل صحيح."))
        }
        val cleanDevice = hardwareDeviceId.trim()
        if (cleanDevice.isBlank()) {
            return Result.failure(IllegalArgumentException("تعذر قراءة معرف الجهاز لتفعيل الكود."))
        }
        return when (voucher.status) {
            ActivationVoucherStatus.USED -> Result.failure(
                IllegalStateException("عذراً، هذا الكود مستخدم مسبقاً ولا يمكن إعادة استخدامه.")
            )
            ActivationVoucherStatus.REVOKED -> Result.failure(
                IllegalStateException("عذراً، تم إلغاء هذا الكود من قبل الإدارة.")
            )
            ActivationVoucherStatus.UNUSED -> Result.success(
                voucher.copy(
                    status = ActivationVoucherStatus.USED,
                    usedByUid = redeemerUid.trim(),
                    usedByDeviceId = cleanDevice,
                    usedAtEpochMs = nowEpochMs
                )
            )
        }
    }

    fun applyQuotaRecharge(
        profile: AppResellerProfile,
        deltas: Map<String, Int>,
        nowEpochMs: Long = System.currentTimeMillis()
    ): AppResellerProfile {
        val merged = ResellerQuotaKey.entries.associate { qk ->
            val current = profile.quotaFor(qk)
            val add = (deltas[qk.key] ?: 0).coerceAtLeast(0)
            qk.key to (current + add)
        }
        return profile.copy(
            quotas = merged,
            updatedAtEpochMs = nowEpochMs
        )
    }

    fun applySettlement(
        profile: AppResellerProfile,
        nowEpochMs: Long = System.currentTimeMillis()
    ): AppResellerProfile {
        return profile.copy(
            unsettledBalanceDue = 0L,
            lastSettledAtEpochMs = nowEpochMs,
            updatedAtEpochMs = nowEpochMs
        )
    }
}

/**
 * Firestore-backed repository for the App Reseller & Activation Vouchers System.
 * Executes quota deductions, voucher creation, ledger entries, and redemptions inside atomic Firestore Transactions.
 */
class AppResellerRepository(context: Context) {

    companion object {
        private const val TAG = "AppResellerRepository"
        const val COLLECTION_RESELLERS = "app_resellers"
        const val COLLECTION_VOUCHERS = "activation_vouchers"
        const val COLLECTION_LEDGER = "reseller_sales_ledger"
        private const val COLLECTION_USERS_BY_EMAIL = "users_by_email"
    }

    private val appContext = context.applicationContext

    private val firestore: FirebaseFirestore?
        get() = try {
            com.example.core.firebase.FirebaseInitializer.ensureInitialized(appContext)
            if (FirebaseApp.getApps(appContext).isNotEmpty()) {
                val dbIdRes = appContext.resources.getIdentifier(
                    "firestore_database_id",
                    "string",
                    appContext.packageName
                )
                val dbId = if (dbIdRes != 0) runCatching { appContext.getString(dbIdRes) }.getOrNull() else null
                if (!dbId.isNullOrBlank() && dbId != "(default)") {
                    FirebaseFirestore.getInstance(FirebaseApp.getInstance(), dbId)
                } else {
                    FirebaseFirestore.getInstance()
                }
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Firestore unavailable: ${e.message}")
            null
        }

    suspend fun fetchResellerProfile(resellerUid: String): AppResellerProfile? = withContext(Dispatchers.IO) {
        val cleanUid = resellerUid.trim()
        val db = firestore ?: return@withContext null
        if (cleanUid.isBlank()) return@withContext null
        runCatching {
            val snap = db.collection(COLLECTION_RESELLERS).document(cleanUid).get().await()
            if (snap.exists()) {
                AppResellerProfile.fromMap(snap.id, snap.data.orEmpty())
            } else {
                null
            }
        }.onFailure {
            Log.d(TAG, "fetchResellerProfile skipped: ${it.message}")
        }.getOrNull()
    }

    suspend fun fetchAllResellers(): Result<List<AppResellerProfile>> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            val snap = db.collection(COLLECTION_RESELLERS).get().await()
            val list = snap.documents.map { doc ->
                AppResellerProfile.fromMap(doc.id, doc.data.orEmpty())
            }.sortedByDescending { it.updatedAtEpochMs }
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resolves an email (via `users_by_email/{emailLower}`) or direct UID and creates/updates the reseller profile.
     */
    suspend fun upsertResellerByEmailOrUid(
        emailOrUid: String,
        name: String,
        phone: String,
        region: String,
        commissionPercentBps: Int,
        initialQuotas: Map<String, Int> = AppResellerProfile.defaultZeroQuotas(),
        isActive: Boolean = true
    ): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        val rawInput = emailOrUid.trim()
        if (rawInput.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("يرجى إدخال البريد الإلكتروني أو معرف UID للوكيل."))
        }
        return@withContext try {
            var resolvedUid = rawInput
            var resolvedEmail = ""
            if (rawInput.contains("@")) {
                resolvedEmail = rawInput.lowercase(Locale.US)
                val emailDoc = db.collection(COLLECTION_USERS_BY_EMAIL).document(resolvedEmail).get().await()
                val mappedUid = emailDoc.data?.get("uid")?.toString()?.trim()
                    ?: emailDoc.data?.get("userId")?.toString()?.trim()
                if (mappedUid.isNullOrBlank()) {
                    return@withContext Result.failure(
                        IllegalArgumentException("لم يتم العثور على مستخدم مسجل بهذا البريد الإلكتروني. اطلب منه تسجيل الدخول أولاً أو استخدم UID مباشرة.")
                    )
                }
                resolvedUid = mappedUid
            }

            val ref = db.collection(COLLECTION_RESELLERS).document(resolvedUid)
            val now = System.currentTimeMillis()
            val savedProfile = db.runTransaction { tx ->
                val snap = tx.get(ref)
                val existing = if (snap.exists()) AppResellerProfile.fromMap(snap.id, snap.data.orEmpty()) else null
                val mergedQuotas = if (existing != null) {
                    ResellerQuotaKey.entries.associate { qk ->
                        qk.key to (existing.quotaFor(qk) + (initialQuotas[qk.key] ?: 0).coerceAtLeast(0))
                    }
                } else {
                    ResellerQuotaKey.entries.associate { qk ->
                        qk.key to (initialQuotas[qk.key] ?: 0).coerceAtLeast(0)
                    }
                }
                val profile = AppResellerProfile(
                    resellerUid = resolvedUid,
                    email = resolvedEmail.ifBlank { existing?.email.orEmpty() },
                    name = name.trim().ifBlank { existing?.name.orEmpty().ifBlank { resolvedEmail.ifBlank { resolvedUid } } },
                    phone = phone.trim().ifBlank { existing?.phone.orEmpty() },
                    region = region.trim().ifBlank { existing?.region.orEmpty() },
                    isActive = isActive,
                    commissionPercentBps = commissionPercentBps.coerceIn(0, 9000),
                    quotas = mergedQuotas,
                    totalSoldCount = existing?.totalSoldCount ?: 0,
                    totalSoldAmount = existing?.totalSoldAmount ?: 0L,
                    totalCommissionEarned = existing?.totalCommissionEarned ?: 0L,
                    unsettledBalanceDue = existing?.unsettledBalanceDue ?: 0L,
                    lastSettledAtEpochMs = existing?.lastSettledAtEpochMs ?: 0L,
                    createdAtEpochMs = existing?.createdAtEpochMs ?: now,
                    updatedAtEpochMs = now
                )
                tx.set(ref, profile.toFirestoreMap())
                profile
            }.await()
            Result.success(savedProfile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rechargeResellerQuotas(
        resellerUid: String,
        quotaDeltas: Map<String, Int>
    ): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            val ref = db.collection(COLLECTION_RESELLERS).document(resellerUid.trim())
            val updated = db.runTransaction { tx ->
                val snap = tx.get(ref)
                if (!snap.exists()) throw IllegalStateException("سجل الوكيل غير موجود.")
                val current = AppResellerProfile.fromMap(snap.id, snap.data.orEmpty())
                val next = ResellerTransactionEngine.applyQuotaRecharge(current, quotaDeltas)
                tx.set(ref, next.toFirestoreMap())
                next
            }.await()
            Result.success(updated)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun settleResellerAccount(resellerUid: String): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            val ref = db.collection(COLLECTION_RESELLERS).document(resellerUid.trim())
            val settled = db.runTransaction { tx ->
                val snap = tx.get(ref)
                if (!snap.exists()) throw IllegalStateException("سجل الوكيل غير موجود.")
                val current = AppResellerProfile.fromMap(snap.id, snap.data.orEmpty())
                val next = ResellerTransactionEngine.applySettlement(current)
                tx.set(ref, next.toFirestoreMap())
                next
            }.await()
            Result.success(settled)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Atomic Firestore Transaction:
     * 1. Verifies reseller is active and has quota >= 1 for [quotaKey].
     * 2. Decrements quota by 1 and updates sales, commission, and unsettledBalanceDue.
     * 3. Writes the 12-char `ActivationVoucher` to `activation_vouchers/{code}`.
     * 4. Writes the immutable `ResellerSaleLedgerEntry` to `reseller_sales_ledger/{id}`.
     */
    suspend fun issueVoucherOrDirectActivate(
        resellerUid: String,
        quotaKey: ResellerQuotaKey,
        salePriceSar: Long,
        directDeviceId: String? = null
    ): Result<ResellerIssuanceOutcome> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        val cleanUid = resellerUid.trim()
        if (cleanUid.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف الوكيل غير صالح."))
        }
        return@withContext try {
            val resellerRef = db.collection(COLLECTION_RESELLERS).document(cleanUid)
            val generatedCode = ActivationVoucherCodeGenerator.generate12CharCode()
            val voucherRef = db.collection(COLLECTION_VOUCHERS).document(generatedCode)
            val ledgerId = UUID.randomUUID().toString()
            val ledgerRef = db.collection(COLLECTION_LEDGER).document(ledgerId)

            val outcome = db.runTransaction { tx ->
                val resellerSnap = tx.get(resellerRef)
                if (!resellerSnap.exists()) {
                    throw IllegalStateException("حسابك غير مسجل كوكيل توزيع معتمد.")
                }
                val existingVoucher = tx.get(voucherRef)
                if (existingVoucher.exists()) {
                    throw IllegalStateException("تعارض مؤقت في توليد الكود، يرجى المحاولة مجدداً.")
                }
                val currentProfile = AppResellerProfile.fromMap(resellerSnap.id, resellerSnap.data.orEmpty())
                val result = ResellerTransactionEngine.executeVoucherIssuance(
                    currentProfile = currentProfile,
                    quotaKey = quotaKey,
                    salePriceSar = salePriceSar,
                    directDeviceId = directDeviceId,
                    voucherCode = generatedCode,
                    ledgerId = ledgerId
                ).getOrThrow()

                tx.set(resellerRef, result.updatedProfile.toFirestoreMap())
                tx.set(voucherRef, result.voucher.toFirestoreMap())
                tx.set(ledgerRef, result.ledgerEntry.toFirestoreMap())
                result
            }.await()

            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Atomic Firestore Transaction for single-use customer voucher redemption.
     * Verifies `status == UNUSED`, transitions to `USED`, and binds `usedByUid` & `usedByDeviceId`.
     */
    suspend fun redeemActivationVoucher(
        rawCode: String,
        userUid: String,
        hardwareDeviceId: String
    ): Result<ActivationVoucher> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة حالياً"))
        val cleanCode = ActivationVoucherCodeGenerator.normalizeCode(rawCode)
        if (cleanCode.length != 12) {
            return@withContext Result.failure(IllegalArgumentException("يرجى إدخال كود تفعيل صحيح مكوّن من 12 خانة."))
        }
        return@withContext try {
            val voucherRef = db.collection(COLLECTION_VOUCHERS).document(cleanCode)
            val redeemed = db.runTransaction { tx ->
                val snap = tx.get(voucherRef)
                val voucher = if (snap.exists()) {
                    ActivationVoucher.fromMap(snap.id, snap.data.orEmpty())
                } else {
                    null
                }
                val next = ResellerTransactionEngine.executeVoucherRedemption(
                    voucher = voucher,
                    redeemerUid = userUid,
                    hardwareDeviceId = hardwareDeviceId
                ).getOrThrow()
                tx.set(voucherRef, next.toFirestoreMap())
                next
            }.await()
            Result.success(redeemed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchResellerVouchers(resellerUid: String): List<ActivationVoucher> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext emptyList()
        val cleanUid = resellerUid.trim()
        if (cleanUid.isBlank()) return@withContext emptyList()
        runCatching {
            val snap = db.collection(COLLECTION_VOUCHERS)
                .whereEqualTo("issuedByResellerUid", cleanUid)
                .orderBy("createdAtEpochMs", Query.Direction.DESCENDING)
                .limit(50)
                .get()
                .await()
            snap.documents.map { ActivationVoucher.fromMap(it.id, it.data.orEmpty()) }
        }.getOrElse {
            // Fallback without composite index if needed
            runCatching {
                val snap = db.collection(COLLECTION_VOUCHERS)
                    .whereEqualTo("issuedByResellerUid", cleanUid)
                    .get()
                    .await()
                snap.documents
                    .map { ActivationVoucher.fromMap(it.id, it.data.orEmpty()) }
                    .sortedByDescending { it.createdAtEpochMs }
                    .take(50)
            }.getOrDefault(emptyList())
        }
    }

    suspend fun fetchResellerLedger(resellerUid: String): List<ResellerSaleLedgerEntry> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext emptyList()
        val cleanUid = resellerUid.trim()
        if (cleanUid.isBlank()) return@withContext emptyList()
        runCatching {
            val snap = db.collection(COLLECTION_LEDGER)
                .whereEqualTo("resellerUid", cleanUid)
                .get()
                .await()
            snap.documents
                .map { ResellerSaleLedgerEntry.fromMap(it.id, it.data.orEmpty()) }
                .sortedByDescending { it.createdAtEpochMs }
                .take(50)
        }.getOrDefault(emptyList())
    }
}
