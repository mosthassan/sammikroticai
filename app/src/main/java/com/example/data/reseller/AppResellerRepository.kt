package com.example.data.reseller

import android.content.Context
import android.util.Log
import com.example.domain.subscription.ActivationVoucher
import com.example.domain.subscription.ActivationVoucherCodeGenerator
import com.example.domain.subscription.ActivationVoucherStatus
import com.example.domain.subscription.AppResellerProfile
import com.example.domain.subscription.DynamicSubscriptionConfig
import com.example.domain.subscription.ResellerApplication
import com.example.domain.subscription.ResellerApplicationStatus
import com.example.domain.subscription.ResellerCommissionCalculator
import com.example.domain.subscription.ResellerQuotaKey
import com.example.domain.subscription.ResellerSaleLedgerEntry
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
        if (salePriceSar <= 0L) {
            return Result.failure(IllegalArgumentException("سعر الباقة المعتمد غير صالح لإصدار الكود."))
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

        val nextUnsettledBalance = currentProfile.unsettledBalanceDue + financials.netDueToAdminSar
        if (currentProfile.maxUnsettledBalanceSar > 0L && nextUnsettledBalance > currentProfile.maxUnsettledBalanceSar) {
            return Result.failure(
                IllegalStateException(
                    "تجاوزت سقف المديونية المسموح به (${currentProfile.maxUnsettledBalanceSar} ر.س). الرصيد المستحق الحالي ${currentProfile.unsettledBalanceDue} ر.س؛ يرجى تسوية الحساب مع الإدارة قبل إصدار أكواد جديدة."
                )
            )
        }

        val updatedQuotas = currentProfile.quotas.toMutableMap().apply {
            this[quotaKey.key] = (currentQuota - 1).coerceAtLeast(0)
        }

        val updatedProfile = currentProfile.copy(
            quotas = updatedQuotas,
            totalSoldCount = currentProfile.totalSoldCount + 1,
            totalSoldAmount = currentProfile.totalSoldAmount + financials.grossAmountSar,
            totalCommissionEarned = currentProfile.totalCommissionEarned + financials.commissionEarnedSar,
            unsettledBalanceDue = nextUnsettledBalance,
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
            createdAtEpochMs = nowEpochMs,
            expiresAtEpochMs = if (isDirect) 0L else (nowEpochMs + ActivationVoucher.DEFAULT_UNUSED_EXPIRY_MS)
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
        val cleanUid = redeemerUid.trim()
        if (cleanUid.isNotBlank() &&
            voucher.issuedByResellerUid.isNotBlank() &&
            voucher.issuedByResellerUid.trim() == cleanUid
        ) {
            return Result.failure(
                IllegalStateException("لا يمكن للوكيل تفعيل كود أصدره بنفسه لحسابه الشخصي.")
            )
        }
        return when (voucher.status) {
            ActivationVoucherStatus.USED -> {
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
            ActivationVoucherStatus.UNUSED -> {
                if (voucher.isExpiredAt(nowEpochMs)) {
                    Result.failure(
                        IllegalStateException("عذراً، انتهت صلاحية كود التفعيل غير المستخدم (تجاوز 60 يوماً). يرجى مراجعة الوكيل أو الإدارة.")
                    )
                } else {
                    Result.success(
                        voucher.copy(
                            status = ActivationVoucherStatus.USED,
                            usedByUid = cleanUid,
                            usedByDeviceId = cleanDevice,
                            usedAtEpochMs = nowEpochMs
                        )
                    )
                }
            }
        }
    }

    fun applyVoucherRevocation(voucher: ActivationVoucher?): Result<ActivationVoucher> {
        if (voucher == null) {
            return Result.failure(IllegalArgumentException("كود التفعيل غير موجود."))
        }
        if (voucher.status != ActivationVoucherStatus.UNUSED) {
            return Result.failure(
                IllegalStateException("لا يمكن إلغاء هذا الكود لأنه ${voucher.status.labelAr} بالفعل.")
            )
        }
        return Result.success(voucher.copy(status = ActivationVoucherStatus.REVOKED))
    }

    fun applyResellerActiveToggle(
        profile: AppResellerProfile,
        isActive: Boolean,
        nowEpochMs: Long = System.currentTimeMillis()
    ): AppResellerProfile = profile.copy(
        isActive = isActive,
        updatedAtEpochMs = nowEpochMs
    )

    fun applyResellerDetailsUpdate(
        profile: AppResellerProfile,
        name: String,
        phone: String,
        region: String,
        commissionPercentBps: Int,
        maxUnsettledBalanceSar: Long,
        nowEpochMs: Long = System.currentTimeMillis()
    ): AppResellerProfile = profile.copy(
        name = name.trim().ifBlank { profile.name },
        phone = phone.trim(),
        region = region.trim(),
        commissionPercentBps = commissionPercentBps.coerceIn(0, 9000),
        maxUnsettledBalanceSar = maxUnsettledBalanceSar.coerceAtLeast(0L),
        updatedAtEpochMs = nowEpochMs
    )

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

    fun validateApplicationSubmission(
        application: ResellerApplication,
        existingApplication: ResellerApplication? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Result<ResellerApplication> {
        if (application.applicantUid.isBlank()) {
            return Result.failure(IllegalArgumentException("يرجى تسجيل الدخول بحساب Google أولاً قبل تقديم طلب الوكالة."))
        }
        if (application.applicantEmail.isBlank() || !application.applicantEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("يلزم وجود بريد Google صالح لتقديم طلب الوكالة."))
        }
        if (application.fullName.trim().length < 3) {
            return Result.failure(IllegalArgumentException("يرجى إدخال الاسم الكامل بشكل صحيح."))
        }
        if (application.phone.trim().length < 7) {
            return Result.failure(IllegalArgumentException("يرجى إدخال رقم هاتف / واتساب صحيح للتواصل."))
        }
        if (application.country.trim().isBlank() || application.region.trim().isBlank()) {
            return Result.failure(IllegalArgumentException("يرجى تحديد الدولة والمنطقة / المدينة."))
        }
        if (application.acceptedTermsVersion.isBlank()) {
            return Result.failure(IllegalArgumentException("يجب الموافقة على شروط ميثاق الوكالة المعتمد قبل إرسال الطلب."))
        }
        if (existingApplication != null) {
            when (existingApplication.status) {
                ResellerApplicationStatus.PENDING -> return Result.failure(
                    IllegalStateException("لديك طلب وكالة قيد المراجعة حالياً. سيتم إشعارك فور اتخاذ القرار.")
                )
                ResellerApplicationStatus.APPROVED -> return Result.failure(
                    IllegalStateException("تم اعتماد حسابك كوكيل مسبقاً! يمكنك الدخول مباشرة إلى بوابة الوكيل.")
                )
                ResellerApplicationStatus.REJECTED -> {
                    if (!existingApplication.canReapplyAt(nowEpochMs)) {
                        val daysLeft = existingApplication.remainingCooldownDaysAt(nowEpochMs)
                        return Result.failure(
                            IllegalStateException("لا يمكن إعادة تقديم الطلب حالياً. يمكنك إعادة التقديم بعد $daysLeft يوم.")
                        )
                    }
                }
            }
        }
        return Result.success(
            application.copy(
                applicantEmail = application.applicantEmail.trim().lowercase(Locale.US),
                fullName = application.fullName.trim(),
                phone = application.phone.trim(),
                country = application.country.trim(),
                region = application.region.trim(),
                notes = application.notes.trim().take(500),
                acceptedTermsVersion = application.acceptedTermsVersion.trim(),
                acceptedTermsAtEpochMs = if (application.acceptedTermsAtEpochMs > 0L) application.acceptedTermsAtEpochMs else nowEpochMs,
                status = ResellerApplicationStatus.PENDING,
                rejectionReason = "",
                createdAtEpochMs = nowEpochMs,
                reviewedAtEpochMs = 0L,
                reviewedBy = ""
            )
        )
    }

    /**
     * Exact 6 fields allowed by `firestore.rules` `app_resellers/{resellerUid}` `allow update` for resellers.
     * Prevents `PERMISSION_DENIED` on legacy reseller docs that do not yet contain `maxUnsettledBalanceSar`.
     */
    fun buildResellerIssuanceUpdateMap(updatedProfile: AppResellerProfile): Map<String, Any> = mapOf(
        "quotas" to updatedProfile.quotas,
        "totalSoldCount" to updatedProfile.totalSoldCount,
        "totalSoldAmount" to updatedProfile.totalSoldAmount,
        "totalCommissionEarned" to updatedProfile.totalCommissionEarned,
        "unsettledBalanceDue" to updatedProfile.unsettledBalanceDue,
        "updatedAtEpochMs" to updatedProfile.updatedAtEpochMs
    )

    /**
     * Exact 4 fields allowed by `firestore.rules` `activation_vouchers/{voucherCode}` `allow update` for redeemers.
     * Prevents `PERMISSION_DENIED` on legacy unused vouchers that do not yet contain `expiresAtEpochMs`.
     */
    fun buildVoucherRedemptionUpdateMap(
        redeemedVoucher: ActivationVoucher,
        fallbackNowMs: Long = System.currentTimeMillis()
    ): Map<String, Any> = mapOf(
        "status" to redeemedVoucher.status.name,
        "usedByUid" to redeemedVoucher.usedByUid,
        "usedByDeviceId" to redeemedVoucher.usedByDeviceId,
        "usedAtEpochMs" to (redeemedVoucher.usedAtEpochMs ?: fallbackNowMs)
    )

    /**
     * Exact 14 fields allowed by `firestore.rules` `reseller_applications/{applicantUid}` `allow update`
     * when re-applying after a 30-day rejection cooldown (preserves `reviewedAtServer` on the document).
     */
    fun buildApplicationReapplyUpdateMap(validated: ResellerApplication): Map<String, Any> = mapOf(
        "fullName" to validated.fullName,
        "phone" to validated.phone,
        "country" to validated.country,
        "region" to validated.region,
        "businessType" to validated.businessType.name,
        "estimatedNetworksCount" to validated.estimatedNetworksCount.coerceIn(1, 100_000),
        "notes" to validated.notes.take(500),
        "acceptedTermsVersion" to validated.acceptedTermsVersion,
        "acceptedTermsAtEpochMs" to validated.acceptedTermsAtEpochMs,
        "status" to validated.status.name,
        "rejectionReason" to validated.rejectionReason,
        "createdAtEpochMs" to validated.createdAtEpochMs,
        "reviewedAtEpochMs" to validated.reviewedAtEpochMs,
        "reviewedBy" to validated.reviewedBy
    )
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
        const val COLLECTION_APPLICATIONS = "reseller_applications"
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
        withTimeoutOrNull(7_000L) {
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
    }

    suspend fun fetchAllResellers(): Result<List<AppResellerProfile>> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            withTimeout(12_000L) {
                val snap = db.collection(COLLECTION_RESELLERS).get().await()
                val list = snap.documents.map { doc ->
                    AppResellerProfile.fromMap(doc.id, doc.data.orEmpty())
                }.sortedByDescending { it.updatedAtEpochMs }
                Result.success(list)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة تحميل قائمة الوكلاء. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resolves an email across all indexed cloud directories in parallel (strict 6s budget),
     * preserving priority order and rejecting local placeholder IDs.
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

        val sanitizedKey = ResellerEmailUidResolver.sanitizeEmailDocId(resolvedEmail)
        val matchedUid = withTimeoutOrNull(6_000L) {
            coroutineScope {
                val sanitizedDef = async {
                    if (sanitizedKey.isBlank()) null
                    else runCatching { db.collection(COLLECTION_USERS_BY_EMAIL).document(sanitizedKey).get().await() }.getOrNull()
                }
                val globalDef = async {
                    runCatching { db.collection(COLLECTION_GLOBAL_ROLE_DIRECTORY).document(resolvedEmail).get().await() }.getOrNull()
                }
                val legacyDef = async {
                    if (sanitizedKey != resolvedEmail) {
                        runCatching { db.collection(COLLECTION_USERS_BY_EMAIL).document(resolvedEmail).get().await() }.getOrNull()
                    } else null
                }
                val usersDef = async {
                    runCatching {
                        db.collection(COLLECTION_USERS).whereEqualTo("email", resolvedEmail).limit(5).get().await()
                    }.getOrNull()
                }
                val reqDef = async {
                    runCatching {
                        db.collection(COLLECTION_SUBSCRIPTION_REQUESTS).whereEqualTo("userEmail", resolvedEmail).limit(5).get().await()
                    }.getOrNull()
                }
                val resellerDef = async {
                    runCatching {
                        db.collection(COLLECTION_RESELLERS).whereEqualTo("email", resolvedEmail).limit(3).get().await()
                    }.getOrNull()
                }

                // 1. users_by_email/{sanitizedKey}
                sanitizedDef.await()?.takeIf { it.exists() }?.let { doc ->
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(doc.data))
                        ?.let { return@coroutineScope it }
                }
                // 2. global_role_directory/{emailLower}
                globalDef.await()?.takeIf { it.exists() }?.let { doc ->
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromGlobalRoleDirectoryDoc(doc.data))
                        ?.let { return@coroutineScope it }
                }
                // 3. legacy users_by_email/{emailLower}
                legacyDef.await()?.takeIf { it.exists() }?.let { doc ->
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromUsersByEmailDoc(doc.data))
                        ?.let { return@coroutineScope it }
                }
                // 4. users where email ==
                usersDef.await()?.documents?.forEach { doc ->
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromUsersDoc(doc.id, doc.data, resolvedEmail))
                        ?.let { return@coroutineScope it }
                }
                // 5. subscription_requests where userEmail ==
                reqDef.await()?.documents?.forEach { doc ->
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromSubscriptionRequestDoc(doc.data, resolvedEmail))
                        ?.let { return@coroutineScope it }
                }
                // 6. app_resellers where email ==
                resellerDef.await()?.documents?.forEach { doc ->
                    inspectCandidate(ResellerEmailUidResolver.extractUidFromResellerDoc(doc.id, doc.data, resolvedEmail))
                        ?.let { return@coroutineScope it }
                }
                null
            }
        }

        if (!matchedUid.isNullOrBlank()) {
            return ResellerEmailUidResolver.UidCandidate.Valid(matchedUid)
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
        isActive: Boolean = true,
        maxUnsettledBalanceSar: Long = 0L
    ): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        val rawInput = ResellerEmailUidResolver.normalizeInput(emailOrUid)
        if (rawInput.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("يرجى إدخال البريد الإلكتروني أو معرف UID للوكيل."))
        }
        return@withContext try {
            withTimeout(15_000L) {
                var resolvedUid = rawInput
                var resolvedEmail = ""
                if (ResellerEmailUidResolver.isEmail(rawInput)) {
                    resolvedEmail = ResellerEmailUidResolver.normalizeEmail(rawInput)
                    when (val candidate = resolveUserUidByEmail(db, resolvedEmail)) {
                        is ResellerEmailUidResolver.UidCandidate.Valid -> {
                            resolvedUid = candidate.uid
                        }
                        is ResellerEmailUidResolver.UidCandidate.LocalPlaceholderOnly -> {
                            return@withTimeout Result.failure(
                                IllegalArgumentException(
                                    "تم العثور على البريد الإلكتروني بجلسة محلية قديمة فقط بدون معرّف Google سحابي. اطلب من الوكيل تسجيل الدخول بحساب Google داخل التطبيق أولاً ثم أعد المحاولة، أو أدخل UID مباشرة."
                                )
                            )
                        }
                        ResellerEmailUidResolver.UidCandidate.None -> {
                            return@withTimeout Result.failure(
                                IllegalArgumentException(
                                    "لم يتم العثور على حساب مسجل بهذا البريد الإلكتروني ($resolvedEmail). اطلب من الوكيل تسجيل الدخول بحساب Google داخل التطبيق أولاً أو استخدم UID مباشرة."
                                )
                            )
                        }
                    }
                } else {
                    withTimeoutOrNull(3_000L) {
                        runCatching {
                            val userDoc = db.collection(COLLECTION_USERS).document(resolvedUid).get().await()
                            val docEmail = userDoc.data?.get("email")?.toString()
                                ?: userDoc.data?.get("userEmail")?.toString()
                            if (!docEmail.isNullOrBlank() && docEmail.contains("@")) {
                                resolvedEmail = ResellerEmailUidResolver.normalizeEmail(docEmail)
                            }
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
                        maxUnsettledBalanceSar = if (maxUnsettledBalanceSar > 0L) {
                            maxUnsettledBalanceSar
                        } else {
                            existing?.maxUnsettledBalanceSar ?: 0L
                        },
                        lastSettledAtEpochMs = existing?.lastSettledAtEpochMs ?: 0L,
                        createdAtEpochMs = existing?.createdAtEpochMs ?: now,
                        updatedAtEpochMs = now
                    )
                    tx.set(ref, profile.toFirestoreMap())
                    profile
                }.await()
                Result.success(savedProfile)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة اعتماد/تحديث الوكيل. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun setResellerActiveStatus(
        resellerUid: String,
        isActive: Boolean
    ): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            withTimeout(12_000L) {
                val ref = db.collection(COLLECTION_RESELLERS).document(resellerUid.trim())
                val updated = db.runTransaction { tx ->
                    val snap = tx.get(ref)
                    if (!snap.exists()) throw IllegalStateException("سجل الوكيل غير موجود.")
                    val current = AppResellerProfile.fromMap(snap.id, snap.data.orEmpty())
                    val next = ResellerTransactionEngine.applyResellerActiveToggle(current, isActive)
                    tx.set(ref, next.toFirestoreMap())
                    next
                }.await()
                Result.success(updated)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة تحديث حالة الوكيل. أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateResellerDetails(
        resellerUid: String,
        name: String,
        phone: String,
        region: String,
        commissionPercentBps: Int,
        maxUnsettledBalanceSar: Long
    ): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            withTimeout(12_000L) {
                val ref = db.collection(COLLECTION_RESELLERS).document(resellerUid.trim())
                val updated = db.runTransaction { tx ->
                    val snap = tx.get(ref)
                    if (!snap.exists()) throw IllegalStateException("سجل الوكيل غير موجود.")
                    val current = AppResellerProfile.fromMap(snap.id, snap.data.orEmpty())
                    val next = ResellerTransactionEngine.applyResellerDetailsUpdate(
                        profile = current,
                        name = name,
                        phone = phone,
                        region = region,
                        commissionPercentBps = commissionPercentBps,
                        maxUnsettledBalanceSar = maxUnsettledBalanceSar
                    )
                    tx.set(ref, next.toFirestoreMap())
                    next
                }.await()
                Result.success(updated)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة حفظ تعديلات الوكيل. أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun revokeActivationVoucher(voucherCode: String): Result<ActivationVoucher> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        val cleanCode = ActivationVoucherCodeGenerator.normalizeCode(voucherCode)
        if (cleanCode.length != 12) {
            return@withContext Result.failure(IllegalArgumentException("كود التفعيل غير صالح."))
        }
        return@withContext try {
            withTimeout(12_000L) {
                val ref = db.collection(COLLECTION_VOUCHERS).document(cleanCode)
                val updated = db.runTransaction { tx ->
                    val snap = tx.get(ref)
                    val current = if (snap.exists()) ActivationVoucher.fromMap(snap.id, snap.data.orEmpty()) else null
                    val next = ResellerTransactionEngine.applyVoucherRevocation(current).getOrThrow()
                    tx.set(ref, next.toFirestoreMap())
                    next
                }.await()
                Result.success(updated)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة إلغاء الكود. أعد المحاولة."))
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
            withTimeout(12_000L) {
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
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة شحن الحصة. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun settleResellerAccount(resellerUid: String): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            withTimeout(12_000L) {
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
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة تصفير حساب الوكيل. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Resolves the authoritative official SAR price for [quotaKey] from `app_config/subscription_settings`
     * (falling back to cached official settings only if offline/timed out).
     */
    private suspend fun resolveAuthoritativeOfficialPriceSar(
        db: FirebaseFirestore,
        quotaKey: ResellerQuotaKey
    ): Long {
        val remoteConfig = withTimeoutOrNull(4_000L) {
            runCatching {
                val snap = db.collection("app_config").document("subscription_settings").get().await()
                if (snap.exists()) DynamicSubscriptionConfig.fromMap(snap.data.orEmpty()) else null
            }.getOrNull()
        }
        val config = remoteConfig ?: com.example.util.LicenseManager.getInstance(appContext).loadCachedSubscriptionSettings()
        return config.priceInSar(quotaKey.tier, quotaKey.cycle)
    }

    /**
     * Atomic Firestore Transaction:
     * 1. Locks price strictly to authoritative `app_config/subscription_settings` (never trusting client discounts).
     * 2. Verifies reseller is active, has quota >= 1, and remains within `maxUnsettledBalanceSar`.
     * 3. Decrements quota by 1 and updates sales, commission, and unsettledBalanceDue.
     * 4. Writes the 12-char `ActivationVoucher` (with 60-day unused expiry) to `activation_vouchers/{code}`.
     * 5. Writes the immutable `ResellerSaleLedgerEntry` to `reseller_sales_ledger/{id}`.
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
            withTimeout(15_000L) {
                val officialPriceSar = resolveAuthoritativeOfficialPriceSar(db, quotaKey)
                if (officialPriceSar <= 0L) {
                    return@withTimeout Result.failure(IllegalStateException("تعذر التحقق من السعر الرسمي للباقة. أعد المحاولة."))
                }
                if (salePriceSar > 0L && salePriceSar < officialPriceSar) {
                    return@withTimeout Result.failure(
                        IllegalArgumentException("لا يمكن إصدار الكود بسعر أقل من السعر الرسمي المعتمد ($officialPriceSar ر.س).")
                    )
                }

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
                        salePriceSar = officialPriceSar,
                        directDeviceId = directDeviceId,
                        voucherCode = generatedCode,
                        ledgerId = ledgerId
                    ).getOrThrow()

                    tx.update(
                        resellerRef,
                        ResellerTransactionEngine.buildResellerIssuanceUpdateMap(result.updatedProfile)
                    )
                    tx.set(voucherRef, result.voucher.toFirestoreMap())
                    tx.set(ledgerRef, result.ledgerEntry.toFirestoreMap())
                    result
                }.await()

                Result.success(outcome)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة إصدار كود التفعيل. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Atomic Firestore Transaction for single-use customer voucher redemption.
     * Verifies `status == UNUSED`, enforces self-redemption block and 60-day expiry,
     * transitions to `USED`, and binds `usedByUid` & `usedByDeviceId`.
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
            withTimeout(12_000L) {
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
                        tx.update(
                            voucherRef,
                            ResellerTransactionEngine.buildVoucherRedemptionUpdateMap(next)
                        )
                    }
                    next
                }.await()
                Result.success(redeemed)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة تفعيل الكود عبر السحابة. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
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
        withTimeoutOrNull(10_000L) {
            runCatching {
                val snap = db.collection(COLLECTION_VOUCHERS)
                    .whereEqualTo("issuedByResellerUid", cleanUid)
                    .orderBy("createdAtEpochMs", Query.Direction.DESCENDING)
                    .limit(50)
                    .get()
                    .await()
                snap.documents.map { ActivationVoucher.fromMap(it.id, it.data.orEmpty()) }
            }.getOrElse {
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
        }.orEmpty()
    }

    suspend fun fetchResellerLedger(resellerUid: String): List<ResellerSaleLedgerEntry> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext emptyList()
        val cleanUid = resellerUid.trim()
        if (cleanUid.isBlank()) return@withContext emptyList()
        withTimeoutOrNull(10_000L) {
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
        }.orEmpty()
    }

    // =========================================================================
    // Governed Reseller Application Lifecycle (`reseller_applications/{uid}`)
    // =========================================================================

    suspend fun fetchResellerApplication(applicantUid: String): ResellerApplication? = withContext(Dispatchers.IO) {
        val cleanUid = applicantUid.trim()
        val db = firestore ?: return@withContext null
        if (cleanUid.isBlank()) return@withContext null
        withTimeoutOrNull(7_000L) {
            runCatching {
                val snap = db.collection(COLLECTION_APPLICATIONS).document(cleanUid).get().await()
                if (snap.exists()) ResellerApplication.fromMap(snap.id, snap.data.orEmpty()) else null
            }.getOrNull()
        }
    }

    suspend fun submitResellerApplication(
        application: ResellerApplication
    ): Result<ResellerApplication> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة حالياً."))
        return@withContext try {
            withTimeout(12_000L) {
                val docRef = db.collection(COLLECTION_APPLICATIONS).document(application.applicantUid.trim())
                val existingSnap = docRef.get().await()
                val existing = if (existingSnap.exists()) {
                    ResellerApplication.fromMap(existingSnap.id, existingSnap.data.orEmpty())
                } else null

                val validated = ResellerTransactionEngine.validateApplicationSubmission(
                    application = application,
                    existingApplication = existing
                ).getOrThrow()

                if (existing != null) {
                    docRef.update(
                        ResellerTransactionEngine.buildApplicationReapplyUpdateMap(validated)
                    ).await()
                } else {
                    docRef.set(validated.toFirestoreMap()).await()
                }
                Result.success(validated)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة إرسال طلب الوكالة. تحقق من اتصال الإنترنت ثم أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = if (e.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true) {
                "تعذر إرسال الطلب حالياً. تأكد من تسجيل الدخول بحساب Google أو انقضاء فترة الـ 30 يوماً بعد الرفض السابق."
            } else {
                e.message ?: "تعذر إرسال طلب الوكالة."
            }
            Result.failure(IllegalStateException(msg, e))
        }
    }

    suspend fun fetchAllResellerApplications(): Result<List<ResellerApplication>> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        return@withContext try {
            withTimeout(12_000L) {
                val snap = db.collection(COLLECTION_APPLICATIONS).get().await()
                val list = snap.documents
                    .map { ResellerApplication.fromMap(it.id, it.data.orEmpty()) }
                    .sortedWith(
                        compareBy<ResellerApplication> {
                            when (it.status) {
                                ResellerApplicationStatus.PENDING -> 0
                                ResellerApplicationStatus.APPROVED -> 1
                                ResellerApplicationStatus.REJECTED -> 2
                            }
                        }.thenByDescending { it.createdAtEpochMs }
                    )
                Result.success(list)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة تحميل طلبات الوكالة. أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun approveResellerApplication(
        application: ResellerApplication,
        commissionPercentBps: Int,
        maxUnsettledBalanceSar: Long,
        initialQuotas: Map<String, Int>,
        adminEmail: String
    ): Result<AppResellerProfile> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        val cleanUid = application.applicantUid.trim()
        if (cleanUid.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف مقدم الطلب غير صالح."))
        }
        return@withContext try {
            withTimeout(15_000L) {
                val now = System.currentTimeMillis()
                val resellerRef = db.collection(COLLECTION_RESELLERS).document(cleanUid)
                val appRef = db.collection(COLLECTION_APPLICATIONS).document(cleanUid)
                val profile = db.runTransaction { tx ->
                    val existingResellerSnap = tx.get(resellerRef)
                    val existingReseller = if (existingResellerSnap.exists()) {
                        AppResellerProfile.fromMap(existingResellerSnap.id, existingResellerSnap.data.orEmpty())
                    } else null
                    val mergedQuotas = ResellerQuotaKey.entries.associate { qk ->
                        qk.key to ((existingReseller?.quotaFor(qk) ?: 0) + (initialQuotas[qk.key] ?: 0).coerceAtLeast(0))
                    }
                    val createdProfile = AppResellerProfile(
                        resellerUid = cleanUid,
                        email = application.applicantEmail.trim().lowercase(Locale.US),
                        name = application.fullName.trim().ifBlank { application.applicantEmail },
                        phone = application.phone.trim(),
                        region = listOf(application.country.trim(), application.region.trim())
                            .filter { it.isNotBlank() }
                            .joinToString(" - "),
                        isActive = true,
                        commissionPercentBps = commissionPercentBps.coerceIn(0, 9000),
                        quotas = mergedQuotas,
                        totalSoldCount = existingReseller?.totalSoldCount ?: 0,
                        totalSoldAmount = existingReseller?.totalSoldAmount ?: 0L,
                        totalCommissionEarned = existingReseller?.totalCommissionEarned ?: 0L,
                        unsettledBalanceDue = existingReseller?.unsettledBalanceDue ?: 0L,
                        maxUnsettledBalanceSar = maxUnsettledBalanceSar.coerceAtLeast(0L),
                        lastSettledAtEpochMs = existingReseller?.lastSettledAtEpochMs ?: 0L,
                        createdAtEpochMs = existingReseller?.createdAtEpochMs ?: now,
                        updatedAtEpochMs = now
                    )
                    tx.set(resellerRef, createdProfile.toFirestoreMap())
                    tx.update(
                        appRef,
                        mapOf(
                            "status" to ResellerApplicationStatus.APPROVED.name,
                            "rejectionReason" to "",
                            "reviewedAtEpochMs" to now,
                            "reviewedAtServer" to FieldValue.serverTimestamp(),
                            "reviewedBy" to adminEmail.trim()
                        )
                    )
                    createdProfile
                }.await()

                // Best-effort client notification
                withTimeoutOrNull(4_000L) {
                    runCatching {
                        val notif = com.example.data.notifications.AppNotification(
                            recipientUid = cleanUid,
                            senderUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty(),
                            networkId = cleanUid,
                            title = "مبارك! تم اعتمادك كوكيل رسمي لـ SamMikrotik",
                            body = "تمت الموافقة على طلب الوكالة الخاص بك بنسبة عمولة ${profile.commissionPercentDisplay}. يمكنك الآن الدخول إلى بوابة الوكيل المعتمد.",
                            type = com.example.data.notifications.NotificationType.SUBSCRIPTION_ALERT.name,
                            deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_SUBSCRIPTION,
                            referenceId = "reseller_approved_$cleanUid"
                        )
                        db.collection(COLLECTION_USERS).document(cleanUid)
                            .collection("notifications").document(notif.id)
                            .set(notif.toFirestoreMap())
                            .await()
                    }
                }
                Result.success(profile)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة اعتماد طلب الوكالة. أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rejectResellerApplication(
        applicantUid: String,
        reason: String,
        adminEmail: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val db = firestore ?: return@withContext Result.failure(IllegalStateException("خدمة Firebase غير متاحة"))
        val cleanUid = applicantUid.trim()
        if (cleanUid.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("معرف مقدم الطلب غير صالح."))
        }
        val cleanReason = reason.trim().ifBlank { "لم يستوفِ الطلب معايير الاعتماد حالياً." }
        return@withContext try {
            withTimeout(12_000L) {
                val now = System.currentTimeMillis()
                db.collection(COLLECTION_APPLICATIONS).document(cleanUid)
                    .update(
                        mapOf(
                            "status" to ResellerApplicationStatus.REJECTED.name,
                            "rejectionReason" to cleanReason.take(300),
                            "reviewedAtEpochMs" to now,
                            "reviewedAtServer" to FieldValue.serverTimestamp(),
                            "reviewedBy" to adminEmail.trim()
                        )
                    )
                    .await()

                withTimeoutOrNull(4_000L) {
                    runCatching {
                        val notif = com.example.data.notifications.AppNotification(
                            recipientUid = cleanUid,
                            senderUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty(),
                            networkId = cleanUid,
                            title = "تحديث حول طلب الوكالة",
                            body = "تعذر قبول طلب الوكالة حالياً. السبب: $cleanReason (يمكنك إعادة التقديم بعد 30 يوماً).",
                            type = com.example.data.notifications.NotificationType.SUBSCRIPTION_ALERT.name,
                            deepLinkTarget = com.example.data.notifications.NotificationChannels.DEEP_LINK_SUBSCRIPTION,
                            referenceId = "reseller_rejected_$cleanUid"
                        )
                        db.collection(COLLECTION_USERS).document(cleanUid)
                            .collection("notifications").document(notif.id)
                            .set(notif.toFirestoreMap())
                            .await()
                    }
                }
                Result.success(Unit)
            }
        } catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("انتهت مهلة رفض الطلب. أعد المحاولة."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
