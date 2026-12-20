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
            ActivationVoucherStatus.USED -> {
                val cleanUid = redeemerUid.trim()
                if (cleanUid.isNotBlank() &&
                    voucher.usedByUid == cleanUid &&
                    voucher.usedByDeviceId == cleanDevice
                ) {
                    Result.success(voucher)
                } else {
                    Result.failure(
                        IllegalStateException("عذراً، هذا الكود مستخدم مسبقاً ولا يمكن إعادة استخدامه.")
                    )
                }
            }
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
        private const val COLLECTION_GLOBAL_ROLE_DIRECTORY = "global_role_directory"
        private const val COLLECTION_USERS = "users"
        private const val COLLECTION_SUBSCRIPTION_REQUESTS = "subscription_requests"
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
     * Resolves an email across all authoritative cloud directories (`users_by_email/{sanitizedEmail}`,
     * `global_role_directory/{emailLower}`, legacy `users_by_email/{emailLower}`, `users`,
     * `subscription_requests`, and existing `app_resellers`) or uses a direct UID.
     */
    private suspend fun resolveUserUidByEmail(
        db: FirebaseFirestore,
        resolvedEmail: String
    ): ResellerEmailUidResolver.UidCandidate {
        var foundLocalPlaceholder: ResellerEmailUidResolver.UidCandidate.LocalPlaceholderOnly? = null

        fun inspectCandidate(candidate: ResellerEmailUidResolver.UidCandidate): String? {
            return when (candidate) {
                is ResellerEmailUidResolver.UidCandidate.Valid -> candidate.uid
                is ResellerEmailUidResolver.UidCandidate.LocalPlaceholderOnly -> {
                    if (foundLocalPlaceholder == null) foundLocalPlaceholder = candidate
                    null
                }
                ResellerEmailUidResolver.UidCandidate.None -> null
            }
        }

        // 1. Primary sanitized key in `users_by_email/{sanitizedEmail}` (e.g. a_at_gmail_com)
        val sanitizedKey = ResellerEmailUidResolver.sanitizeEmailDocId(resolvedEmail)
        if (sanitizedKey.isNotBlank()) {
            try {
                val doc = db.collection(COLLECTION_USERS_BY_EMAIL).document(sanitizedKey).get().await()
                if (doc.exists()) {
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(doc.data))
                        ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Lookup users_by_email/$sanitizedKey failed: ${e.message}")
            }
        }

        // 2. Authoritative role directory `global_role_directory/{emailLower}`
        try {
            val globalDoc = db.collection(COLLECTION_GLOBAL_ROLE_DIRECTORY).document(resolvedEmail).get().await()
            if (globalDoc.exists()) {
                inspectCandidate(ResellerEmailUidResolver.extractUidFromGlobalRoleDirectoryDoc(globalDoc.data))
                    ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Lookup global_role_directory/$resolvedEmail failed: ${e.message}")
        }

        // 3. Legacy raw-email document in `users_by_email/{emailLower}` (if manually created)
        if (sanitizedKey != resolvedEmail) {
            try {
                val legacyDoc = db.collection(COLLECTION_USERS_BY_EMAIL).document(resolvedEmail).get().await()
                if (legacyDoc.exists()) {
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(legacyDoc.data))
                        ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Lookup legacy users_by_email/$resolvedEmail failed: ${e.message}")
            }
        }

        // 4. Registered `users` collection (readable by System Admin)
        try {
            val exactUsers = db.collection(COLLECTION_USERS)
                .whereEqualTo("email", resolvedEmail)
                .limit(5)
                .get()
                .await()
            for (doc in exactUsers.documents) {
                inspectCandidate(ResellerEmailUidResolver.extractUidFromUsersDoc(doc.id, doc.data, resolvedEmail))
                    ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
            }
            if (exactUsers.isEmpty) {
                val allUsers = db.collection(COLLECTION_USERS).limit(200).get().await()
                for (doc in allUsers.documents) {
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromUsersDoc(doc.id, doc.data, resolvedEmail))
                        ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Lookup users by email failed: ${e.message}")
        }

        // 5. Existing `subscription_requests` (readable by System Admin; captures users who requested activation)
        try {
            val reqSnap = db.collection(COLLECTION_SUBSCRIPTION_REQUESTS)
                .whereEqualTo("userEmail", resolvedEmail)
                .limit(5)
                .get()
                .await()
            for (doc in reqSnap.documents) {
                inspectCandidate(ResellerEmailUidResolver.extractUidFromSubscriptionRequestDoc(doc.data, resolvedEmail))
                    ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
            }
            if (reqSnap.isEmpty) {
                val allReqs = db.collection(COLLECTION_SUBSCRIPTION_REQUESTS).limit(200).get().await()
                for (doc in allReqs.documents) {
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromSubscriptionRequestDoc(doc.data, resolvedEmail))
                        ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Lookup subscription_requests by email failed: ${e.message}")
        }

        // 6. Existing `app_resellers` record (allows updating/recharging an already-approved reseller by email)
        try {
            val resellerSnap = db.collection(COLLECTION_RESELLERS)
                .whereEqualTo("email", resolvedEmail)
                .limit(3)
                .get()
                .await()
            for (doc in resellerSnap.documents) {
                inspectCandidate(ResellerEmailUidResolver.extractUidFromResellerDoc(doc.id, doc.data, resolvedEmail))
                    ?.let { return ResellerEmailUidResolver.UidCandidate.Valid(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Lookup app_resellers by email failed: ${e.message}")
        }

        return foundLocalPlaceholder ?: ResellerEmailUidResolver.UidCandidate.None
    }

    /**
     * Resolves an email across cloud user directories or a direct UID and creates/updates the reseller profile.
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
        val rawInput = ResellerEmailUidResolver.normalizeInput(emailOrUid)
        if (rawInput.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("يرجى إدخال البريد الإلكتروني أو معرف UID للوكيل."))
        }
        return@withContext try {
            var resolvedUid = rawInput
            var resolvedEmail = ""
            if (ResellerEmailUidResolver.isEmail(rawInput)) {
                resolvedEmail = ResellerEmailUidResolver.normalizeEmail(rawInput)
                when (val candidate = resolveUserUidByEmail(db, resolvedEmail)) {
                    is ResellerEmailUidResolver.UidCandidate.Valid -> {
                        resolvedUid = candidate.uid
                    }
                    is ResellerEmailUidResolver.UidCandidate.LocalPlaceholderOnly -> {
                        return@withContext Result.failure(
                            IllegalArgumentException(
                                "تم العثور على البريد الإلكتروني بجلسة محلية قديمة فقط بدون معرّف Google سحابي. اطلب من الوكيل تسجيل الدخول بحساب Google داخل التطبيق أولاً ثم أعد المحاولة، أو أدخل UID مباشرة."
                            )
                        )
                    }
                    ResellerEmailUidResolver.UidCandidate.None -> {
                        return@withContext Result.failure(
                            IllegalArgumentException(
                                "لم يتم العثور على حساب مسجل بهذا البريد الإلكتروني ($resolvedEmail). اطلب من الوكيل تسجيل الدخول بحساب Google داخل التطبيق أولاً أو استخدم UID مباشرة."
                            )
                        )
                    }
                }
            } else {
                // Direct UID path: enrich email automatically from users/{uid} if available
                runCatching {
                    val userDoc = db.collection(COLLECTION_USERS).document(resolvedUid).get().await()
                    val docEmail = userDoc.data?.get("email")?.toString()
                        ?: userDoc.data?.get("userEmail")?.toString()
                    if (!docEmail.isNullOrBlank() && docEmail.contains("@")) {
                        resolvedEmail = ResellerEmailUidResolver.normalizeEmail(docEmail)
                    }
                }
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
        val cleanUid = resellerUid.trim()
        if (cleanUid.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف الوكيل غير صالح."))
        }
        if (!directDeviceId.isNullOrBlank()) {
            return@withContext Result.failure(
                UnsupportedOperationException("التفعيل المباشر بمعرف الجهاز موقوف حالياً لضمان ربط الاشتراك بحساب العميل السحابي. يرجى إصدار كود تفعيل مكوّن من 12 خانة.")
            )
        }
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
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
                if (voucher?.status != ActivationVoucherStatus.USED) {
                    tx.set(voucherRef, next.toFirestoreMap())
                }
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
