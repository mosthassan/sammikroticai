package com.example.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.annotation.Keep
import androidx.core.content.FileProvider
import com.example.core.model.CurrencyCode
import com.example.core.model.ExchangeRate
import com.example.core.model.Money
import com.example.data.local.entity.DocumentEntity
import com.example.data.local.entity.DocumentItemEntity
import com.example.data.local.entity.PartyEntity
import com.example.domain.report.PartnerStatementLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Target dispatch destination for WhatsApp and general sharing across SamMikrotik.
 */
@Keep
enum class WhatsAppDispatchTarget(
    val code: String,
    val labelAr: String,
    val shortLabelAr: String,
    val packageName: String? = null
) {
    ASK_EVERY_TIME(
        code = "ASK_EVERY_TIME",
        labelAr = "اسألني في كل مرة",
        shortLabelAr = "اسألني دائماً",
        packageName = null
    ),
    WHATSAPP_OFFICIAL(
        code = "WHATSAPP_OFFICIAL",
        labelAr = "واتساب الرسمي",
        shortLabelAr = "واتساب الرسمي",
        packageName = "com.whatsapp"
    ),
    WHATSAPP_BUSINESS(
        code = "WHATSAPP_BUSINESS",
        labelAr = "واتساب الأعمال (Business)",
        shortLabelAr = "واتساب الأعمال",
        packageName = "com.whatsapp.w4b"
    ),
    SYSTEM_SHARE(
        code = "SYSTEM_SHARE",
        labelAr = "مشاركة عبر تطبيق آخر",
        shortLabelAr = "مشاركة عامة",
        packageName = null
    ),
    COPY_ONLY(
        code = "COPY_ONLY",
        labelAr = "نسخ الرسالة للحافظة",
        shortLabelAr = "نسخ النص",
        packageName = null
    );

    companion object {
        fun fromCode(raw: String?): WhatsAppDispatchTarget {
            return entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) }
                ?: ASK_EVERY_TIME
        }

        /** Preferences that can be saved as a persistent user default. */
        val persistablePreferences: List<WhatsAppDispatchTarget> = listOf(
            ASK_EVERY_TIME,
            WHATSAPP_OFFICIAL,
            WHATSAPP_BUSINESS,
            SYSTEM_SHARE
        )
    }
}

/**
 * Detected WhatsApp packages installed on the current device.
 */
@Keep
data class InstalledWhatsAppApps(
    val hasOfficial: Boolean,
    val hasBusiness: Boolean
) {
    val hasAnyWhatsApp: Boolean get() = hasOfficial || hasBusiness
    val hasBothWhatsApps: Boolean get() = hasOfficial && hasBusiness

    fun isTargetAvailable(target: WhatsAppDispatchTarget): Boolean {
        return when (target) {
            WhatsAppDispatchTarget.WHATSAPP_OFFICIAL -> hasOfficial
            WhatsAppDispatchTarget.WHATSAPP_BUSINESS -> hasBusiness
            WhatsAppDispatchTarget.SYSTEM_SHARE,
            WhatsAppDispatchTarget.COPY_ONLY,
            WhatsAppDispatchTarget.ASK_EVERY_TIME -> true
        }
    }
}

/**
 * Pure routing decision produced by [WhatsAppRoutingPolicy].
 */
sealed class WhatsAppRouteDecision {
    data class Direct(val target: WhatsAppDispatchTarget) : WhatsAppRouteDecision()
    data class ShowPicker(
        val installed: InstalledWhatsAppApps,
        val savedPreference: WhatsAppDispatchTarget
    ) : WhatsAppRouteDecision()
}

/**
 * Pure, unit-testable routing policy determining whether to open a target directly
 * or present the flexible in-app WhatsApp/Business/Share picker.
 */
object WhatsAppRoutingPolicy {

    fun resolveRoute(
        savedPreference: WhatsAppDispatchTarget,
        installed: InstalledWhatsAppApps,
        forcePicker: Boolean = false,
        hasUiPickerHost: Boolean = true
    ): WhatsAppRouteDecision {
        if (forcePicker) {
            return if (hasUiPickerHost) {
                WhatsAppRouteDecision.ShowPicker(installed, savedPreference)
            } else {
                WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.SYSTEM_SHARE)
            }
        }

        // Respect valid persisted default choice if that app is still installed
        when (savedPreference) {
            WhatsAppDispatchTarget.WHATSAPP_OFFICIAL -> {
                if (installed.hasOfficial) {
                    return WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.WHATSAPP_OFFICIAL)
                }
            }
            WhatsAppDispatchTarget.WHATSAPP_BUSINESS -> {
                if (installed.hasBusiness) {
                    return WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.WHATSAPP_BUSINESS)
                }
            }
            WhatsAppDispatchTarget.SYSTEM_SHARE -> {
                return WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.SYSTEM_SHARE)
            }
            WhatsAppDispatchTarget.ASK_EVERY_TIME,
            WhatsAppDispatchTarget.COPY_ONLY -> {
                // Fall through to picker / smart fallback below
            }
        }

        // When no valid direct default is set (ASK_EVERY_TIME or previously preferred app was uninstalled):
        if (hasUiPickerHost) {
            return WhatsAppRouteDecision.ShowPicker(installed, savedPreference)
        }

        // Headless fallback (no Compose picker host mounted): never blindly hijack com.whatsapp if both exist
        return when {
            installed.hasOfficial && !installed.hasBusiness ->
                WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.WHATSAPP_OFFICIAL)
            installed.hasBusiness && !installed.hasOfficial ->
                WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.WHATSAPP_BUSINESS)
            else ->
                WhatsAppRouteDecision.Direct(WhatsAppDispatchTarget.SYSTEM_SHARE)
        }
    }
}

/**
 * Active in-app picker request rendered by `WhatsAppDispatchPickerHost` in `MainActivity`.
 */
data class PendingWhatsAppDispatchRequest(
    val requestId: String = UUID.randomUUID().toString(),
    val phoneNumber: String,
    val textMessage: String? = null,
    val documentFile: File? = null,
    val caption: String? = null,
    val mimeType: String = "application/pdf",
    val installedApps: InstalledWhatsAppApps,
    val titleAr: String = "اختر تطبيق الإرسال والمشاركة",
    val subtitleAr: String? = null,
    val isDocument: Boolean = false,
    val onDispatched: (WhatsAppDispatchTarget) -> Unit = {},
    val onCancelled: () -> Unit = {}
)

object WhatsAppDispatcher {

    const val PACKAGE_WHATSAPP_OFFICIAL = "com.whatsapp"
    const val PACKAGE_WHATSAPP_BUSINESS = "com.whatsapp.w4b"

    private const val PREFS_NAME = "sam_whatsapp_dispatch_prefs"
    private const val KEY_PREFERRED_TARGET = "preferred_target"

    private val _preferredTargetFlow = MutableStateFlow(WhatsAppDispatchTarget.ASK_EVERY_TIME)
    val preferredTargetFlow: StateFlow<WhatsAppDispatchTarget> = _preferredTargetFlow.asStateFlow()

    private val _pendingRequest = MutableStateFlow<PendingWhatsAppDispatchRequest?>(null)
    val pendingRequest: StateFlow<PendingWhatsAppDispatchRequest?> = _pendingRequest.asStateFlow()

    @Volatile
    private var uiPickerHostAttached: Boolean = false

    @Volatile
    private var preferenceLoadedFromDisk: Boolean = false

    /** Optional hook for deterministic JVM unit testing without mocking PackageManager. */
    @Volatile
    internal var packageInstalledOverrideForTests: ((String) -> Boolean)? = null

    fun setUiPickerHostAttached(attached: Boolean) {
        uiPickerHostAttached = attached
    }

    fun isUiPickerHostAttached(): Boolean = uiPickerHostAttached

    /**
     * Loads and syncs the saved WhatsApp target preference from local SharedPreferences.
     */
    fun getPreferredTarget(context: Context): WhatsAppDispatchTarget {
        if (!preferenceLoadedFromDisk) {
            val stored = runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.getString(KEY_PREFERRED_TARGET, WhatsAppDispatchTarget.ASK_EVERY_TIME.code)
            }.getOrNull()
            val resolved = WhatsAppDispatchTarget.fromCode(stored)
                .takeIf { it in WhatsAppDispatchTarget.persistablePreferences }
                ?: WhatsAppDispatchTarget.ASK_EVERY_TIME
            _preferredTargetFlow.value = resolved
            preferenceLoadedFromDisk = true
        }
        return _preferredTargetFlow.value
    }

    /**
     * Persists the user's preferred WhatsApp / share target and updates [preferredTargetFlow].
     */
    fun setPreferredTarget(context: Context, target: WhatsAppDispatchTarget) {
        val safeTarget = if (target in WhatsAppDispatchTarget.persistablePreferences) {
            target
        } else {
            WhatsAppDispatchTarget.ASK_EVERY_TIME
        }
        _preferredTargetFlow.value = safeTarget
        preferenceLoadedFromDisk = true
        runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_PREFERRED_TARGET, safeTarget.code).apply()
        }
    }

    /**
     * Detects whether Official WhatsApp (`com.whatsapp`) and/or WhatsApp Business (`com.whatsapp.w4b`)
     * are installed on this device (supported via `<queries>` in AndroidManifest.xml).
     */
    fun detectInstalledWhatsAppApps(context: Context): InstalledWhatsAppApps {
        val override = packageInstalledOverrideForTests
        if (override != null) {
            return InstalledWhatsAppApps(
                hasOfficial = override(PACKAGE_WHATSAPP_OFFICIAL),
                hasBusiness = override(PACKAGE_WHATSAPP_BUSINESS)
            )
        }
        return InstalledWhatsAppApps(
            hasOfficial = isPackageInstalled(context, PACKAGE_WHATSAPP_OFFICIAL),
            hasBusiness = isPackageInstalled(context, PACKAGE_WHATSAPP_BUSINESS)
        )
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Sanitizes and intelligently normalizes local and international phone numbers.
     * Specifically formats 9-digit Yemeni mobile numbers (starting with 7) to +967 international standard.
     */
    fun sanitizePhoneNumber(raw: String): String {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        val digitsOnly = trimmed.filter { it.isDigit() }

        if (digitsOnly.isEmpty()) return ""

        return when {
            digitsOnly.startsWith("967") && digitsOnly.length == 12 -> "+$digitsOnly"
            digitsOnly.startsWith("00967") && digitsOnly.length == 14 -> "+${digitsOnly.removePrefix("00")}"
            digitsOnly.length == 9 && digitsOnly.startsWith("7") -> "+967$digitsOnly"
            digitsOnly.length == 10 && digitsOnly.startsWith("07") -> "+967${digitsOnly.substring(1)}"
            hasPlus -> "+$digitsOnly"
            digitsOnly.startsWith("00") -> "+${digitsOnly.removePrefix("00")}"
            else -> digitsOnly
        }
    }

    /**
     * Extracts digits for wa.me URL scheme (wa.me expects digits without '+').
     */
    fun getCleanDigitsForWhatsApp(phone: String): String {
        val sanitized = sanitizePhoneNumber(phone)
        return sanitized.filter { it.isDigit() }
    }

    /**
     * Dispatches a plain text message using the flexible routing policy:
     * - Respects saved preferred app (Official WhatsApp, WhatsApp Business, System Share) if installed.
     * - Otherwise opens the global Material 3 picker sheet so the user can choose freely
     *   (Official WhatsApp, WhatsApp Business, Other Apps, or Copy) with an optional "Remember choice" toggle.
     */
    fun sendTextMessage(
        context: Context,
        phoneNumber: String,
        message: String,
        forcePicker: Boolean = false,
        pickerTitleAr: String = "اختر تطبيق الإرسال والمشاركة",
        pickerSubtitleAr: String? = null,
        onDispatched: (WhatsAppDispatchTarget) -> Unit = {},
        onCancelled: () -> Unit = {}
    ) {
        val installed = detectInstalledWhatsAppApps(context)
        val savedPref = getPreferredTarget(context)
        val decision = WhatsAppRoutingPolicy.resolveRoute(
            savedPreference = savedPref,
            installed = installed,
            forcePicker = forcePicker,
            hasUiPickerHost = uiPickerHostAttached
        )

        when (decision) {
            is WhatsAppRouteDecision.Direct -> {
                val ok = dispatchTextToTarget(
                    context = context,
                    phoneNumber = phoneNumber,
                    message = message,
                    target = decision.target
                )
                if (ok) {
                    onDispatched(decision.target)
                } else {
                    onCancelled()
                }
            }
            is WhatsAppRouteDecision.ShowPicker -> {
                val previous = _pendingRequest.value
                _pendingRequest.value = PendingWhatsAppDispatchRequest(
                    phoneNumber = phoneNumber,
                    textMessage = message,
                    installedApps = installed,
                    titleAr = pickerTitleAr,
                    subtitleAr = pickerSubtitleAr,
                    isDocument = false,
                    onDispatched = onDispatched,
                    onCancelled = onCancelled
                )
                previous?.let { runCatching { it.onCancelled() } }
            }
        }
    }

    /**
     * Dispatches a document (PDF/CSV/TXT/etc.) using the same flexible WhatsApp / Business / Share routing policy.
     */
    fun sendDocument(
        context: Context,
        phoneNumber: String,
        file: File,
        caption: String? = null,
        mimeType: String = "application/pdf",
        forcePicker: Boolean = false,
        pickerTitleAr: String = "اختر تطبيق مشاركة المستند",
        pickerSubtitleAr: String? = null,
        onDispatched: (WhatsAppDispatchTarget) -> Unit = {},
        onCancelled: () -> Unit = {}
    ) {
        if (!file.exists()) {
            Toast.makeText(context, "الملف غير موجود للإرسال", Toast.LENGTH_SHORT).show()
            onCancelled()
            return
        }

        val installed = detectInstalledWhatsAppApps(context)
        val savedPref = getPreferredTarget(context)
        val decision = WhatsAppRoutingPolicy.resolveRoute(
            savedPreference = savedPref,
            installed = installed,
            forcePicker = forcePicker,
            hasUiPickerHost = uiPickerHostAttached
        )

        when (decision) {
            is WhatsAppRouteDecision.Direct -> {
                val ok = dispatchDocumentToTarget(
                    context = context,
                    phoneNumber = phoneNumber,
                    file = file,
                    caption = caption,
                    mimeType = mimeType,
                    target = decision.target
                )
                if (ok) {
                    onDispatched(decision.target)
                } else {
                    onCancelled()
                }
            }
            is WhatsAppRouteDecision.ShowPicker -> {
                val previous = _pendingRequest.value
                _pendingRequest.value = PendingWhatsAppDispatchRequest(
                    phoneNumber = phoneNumber,
                    documentFile = file,
                    caption = caption,
                    mimeType = mimeType,
                    installedApps = installed,
                    titleAr = pickerTitleAr,
                    subtitleAr = pickerSubtitleAr ?: file.name,
                    isDocument = true,
                    onDispatched = onDispatched,
                    onCancelled = onCancelled
                )
                previous?.let { runCatching { it.onCancelled() } }
            }
        }
    }

    /**
     * Invoked by `WhatsAppDispatchPickerHost` when the user picks a target from the M3 sheet.
     */
    fun completePendingRequest(
        context: Context,
        request: PendingWhatsAppDispatchRequest,
        selectedTarget: WhatsAppDispatchTarget,
        rememberChoice: Boolean
    ) {
        if (_pendingRequest.value?.requestId == request.requestId) {
            _pendingRequest.value = null
        }

        if (rememberChoice && selectedTarget in WhatsAppDispatchTarget.persistablePreferences) {
            setPreferredTarget(context, selectedTarget)
        }

        val dispatched = if (request.isDocument && request.documentFile != null) {
            dispatchDocumentToTarget(
                context = context,
                phoneNumber = request.phoneNumber,
                file = request.documentFile,
                caption = request.caption,
                mimeType = request.mimeType,
                target = selectedTarget
            )
        } else {
            dispatchTextToTarget(
                context = context,
                phoneNumber = request.phoneNumber,
                message = request.textMessage.orEmpty(),
                target = selectedTarget
            )
        }

        if (dispatched) {
            request.onDispatched(selectedTarget)
        } else {
            request.onCancelled()
        }
    }

    /**
     * Invoked by `WhatsAppDispatchPickerHost` when the user dismisses/cancels the picker sheet.
     */
    fun cancelPendingRequest(request: PendingWhatsAppDispatchRequest) {
        if (_pendingRequest.value?.requestId == request.requestId) {
            _pendingRequest.value = null
        }
        request.onCancelled()
    }

    /**
     * Directly launches the requested target for a text message without showing a picker.
     */
    fun dispatchTextToTarget(
        context: Context,
        phoneNumber: String,
        message: String,
        target: WhatsAppDispatchTarget
    ): Boolean {
        if (target == WhatsAppDispatchTarget.COPY_ONLY) {
            return runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Message", message))
                Toast.makeText(context, "تم نسخ الرسالة للحافظة", Toast.LENGTH_SHORT).show()
                true
            }.getOrDefault(false)
        }

        val cleanDigits = getCleanDigitsForWhatsApp(phoneNumber)

        if (target == WhatsAppDispatchTarget.WHATSAPP_OFFICIAL || target == WhatsAppDispatchTarget.WHATSAPP_BUSINESS) {
            val pkg = target.packageName ?: PACKAGE_WHATSAPP_OFFICIAL
            // When no phone number is provided, ACTION_SEND directly opens that specific WhatsApp's contact picker
            // cleanly without bouncing through a browser!
            if (cleanDigits.isBlank()) {
                val directSendOk = runCatching {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, message)
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(sendIntent)
                    true
                }.getOrDefault(false)
                if (directSendOk) return true
            }

            // Phone number provided (or ACTION_SEND fallback): use wa.me/api.whatsapp.com targeted strictly at pkg
            val encodedText = runCatching {
                URLEncoder.encode(message, StandardCharsets.UTF_8.name())
            }.getOrDefault(message)
            val urlString = if (cleanDigits.isNotBlank()) {
                "https://wa.me/$cleanDigits?text=$encodedText"
            } else {
                "https://api.whatsapp.com/send?text=$encodedText"
            }
            val uri = Uri.parse(urlString)

            val directViewOk = try {
                val waIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(waIntent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: Exception) {
                false
            }
            if (directViewOk) return true
        }

        // System share chooser (explicit SYSTEM_SHARE choice or graceful fallback if target package failed)
        return try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(
                Intent.createChooser(shareIntent, "مشاركة عبر").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            true
        } catch (_: Exception) {
            Toast.makeText(context, "تعذر فتح تطبيق واتساب أو المشاركة", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /**
     * Directly launches the requested target for a FileProvider document without showing a picker.
     */
    fun dispatchDocumentToTarget(
        context: Context,
        phoneNumber: String,
        file: File,
        caption: String? = null,
        mimeType: String = "application/pdf",
        target: WhatsAppDispatchTarget
    ): Boolean {
        return try {
            if (!file.exists()) {
                Toast.makeText(context, "الملف غير موجود للإرسال", Toast.LENGTH_SHORT).show()
                return false
            }

            val authority = "${context.packageName}.fileprovider"
            val contentUri: Uri = FileProvider.getUriForFile(context, authority, file)
            val cleanDigits = getCleanDigitsForWhatsApp(phoneNumber)

            if (target == WhatsAppDispatchTarget.WHATSAPP_OFFICIAL || target == WhatsAppDispatchTarget.WHATSAPP_BUSINESS) {
                val pkg = target.packageName ?: PACKAGE_WHATSAPP_OFFICIAL
                val directOk = try {
                    val waIntent = Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, contentUri)
                        clipData = ClipData.newRawUri(file.name, contentUri)
                        if (!caption.isNullOrBlank()) {
                            putExtra(Intent.EXTRA_TEXT, caption)
                        }
                        if (cleanDigits.isNotBlank()) {
                            putExtra("jid", "$cleanDigits@s.whatsapp.net")
                        }
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        setPackage(pkg)
                    }
                    context.startActivity(waIntent)
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                } catch (_: Exception) {
                    false
                }
                if (directOk) return true
            }

            val fallbackIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, contentUri)
                clipData = ClipData.newRawUri(file.name, contentUri)
                if (!caption.isNullOrBlank()) {
                    putExtra(Intent.EXTRA_TEXT, caption)
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(
                Intent.createChooser(fallbackIntent, "مشاركة المستند عبر").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            true
        } catch (e: Exception) {
            Toast.makeText(context, "تعذر مشاركة المستند: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /**
     * Resolves the active tenant's network name & support phone for WhatsApp footers/headers.
     */
    private fun resolveTenantIdentity(
        context: Context,
        networkNameOverride: String = "",
        supportPhoneOverride: String = ""
    ): Pair<String, String> {
        val (savedName, savedPhone) = runCatching {
            com.example.data.network.NetworkRepository.readSavedNetworkIdentity(context)
        }.getOrDefault("" to "")
        val resolvedName = networkNameOverride.trim().ifBlank { savedName.trim() }
        val resolvedPhone = supportPhoneOverride.trim().ifBlank { savedPhone.trim() }
        return resolvedName to resolvedPhone
    }

    /**
     * Formats sequential voucher code: #RV-YYYY-XXXX for Receipt, #PV-YYYY-XXXX for Payment.
     */
    fun formatVoucherCode(voucher: com.example.data.local.entity.DocumentEntity): String {
        val prefix = if (voucher.type == "RECEIPT_VOUCHER") "RV" else "PV"
        return "#$prefix-${voucher.fiscalYear}-${voucher.docNumber.toString().padStart(4, '0')}"
    }

    /**
     * Pure, unit-testable builder for a branded Arabic Receipt / Payment Voucher WhatsApp message
     * carrying the active tenant's network identity (name, phone, location).
     */
    fun buildVoucherShareMessage(
        voucher: com.example.data.local.entity.DocumentEntity,
        partyName: String,
        treasuryName: String? = null,
        networkName: String = "",
        supportPhone: String = "",
        location: String = ""
    ): String {
        val isReceipt = voucher.type == "RECEIPT_VOUCHER"
        val isVoided = voucher.status == "VOIDED"
        val currency = com.example.core.model.CurrencyCode.fromString(voucher.currency)
        val formattedAmount = com.example.core.model.Money(voucher.totalMinor, currency).format()
        val formattedCode = formatVoucherCode(voucher)
        val dateStr = TransactionDateUtils.formatEpochDay(voucher.dateEpochDay)
        val cleanNetName = networkName.trim()
        val cleanPhone = supportPhone.trim()
        val cleanLocation = location.trim()

        return buildString {
            if (cleanNetName.isNotBlank()) {
                append("🌐 *$cleanNetName*\n")
            }
            if (isReceipt) {
                append("🧾 *سند قبض نقدي $formattedCode*\n")
            } else {
                append("💸 *سند صرف نقدي $formattedCode*\n")
            }
            if (isVoided) {
                append("⚠️ *الحالة: سند ملغي بقيد عكسي (VOIDED)*\n")
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            append(if (isReceipt) "استلمنا من: $partyName\n" else "صرفنا إلى: $partyName\n")
            append("المبلغ: *$formattedAmount*\n")
            if (currency != com.example.core.model.CurrencyCode.YER && voucher.totalBaseMinor > 0L) {
                val baseFormatted = com.example.core.model.Money(
                    voucher.totalBaseMinor,
                    com.example.core.model.CurrencyCode.YER
                ).format()
                append("المعادل: $baseFormatted\n")
            }
            if (!treasuryName.isNullOrBlank()) {
                append("الصندوق: $treasuryName\n")
            }
            append("التاريخ: $dateStr\n")
            if (voucher.notes.isNotBlank()) {
                append("البيان: ${voucher.notes.trim()}\n")
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            if (cleanNetName.isNotBlank()) {
                append("✨ شكراً لتعاملكم مع $cleanNetName")
            } else {
                append("✨ شكراً لتعاملكم معنا")
            }
            if (cleanPhone.isNotBlank()) {
                append("\n📞 للتواصل والدعم: $cleanPhone")
            }
            if (cleanLocation.isNotBlank()) {
                append("\n📍 $cleanLocation")
            }
        }
    }

    /**
     * Builds and dispatches a Receipt or Payment Voucher text message directly to a party
     * via the flexible WhatsApp Official / WhatsApp Business / Share picker.
     */
    fun dispatchVoucherReceipt(
        context: Context,
        voucher: com.example.data.local.entity.DocumentEntity,
        party: PartyEntity?,
        targetPhone: String = party?.phone.orEmpty(),
        treasuryName: String? = null,
        networkName: String = "",
        supportPhone: String = "",
        location: String = "",
        forcePicker: Boolean = false
    ) {
        val (resolvedName, resolvedPhone) = resolveTenantIdentity(context, networkName, supportPhone)
        val partyName = party?.name?.ifBlank { "طرف عام" } ?: "طرف عام"
        val isReceipt = voucher.type == "RECEIPT_VOUCHER"
        val code = formatVoucherCode(voucher)
        val message = buildVoucherShareMessage(
            voucher = voucher,
            partyName = partyName,
            treasuryName = treasuryName,
            networkName = resolvedName,
            supportPhone = resolvedPhone,
            location = location
        )

        sendTextMessage(
            context = context,
            phoneNumber = targetPhone,
            message = message,
            forcePicker = forcePicker,
            pickerTitleAr = if (isReceipt) "إرسال سند القبض $code" else "إرسال سند الصرف $code",
            pickerSubtitleAr = "$partyName • $code"
        )
    }

    /**
     * Builds and dispatches an invoice receipt directly to a party via WhatsApp / Share picker,
     * carrying the active tenant's network name and contact phone.
     */
    fun dispatchInvoiceReceipt(
        context: Context,
        party: PartyEntity?,
        docNumber: Long,
        totalText: String,
        paidText: String,
        remainingText: String,
        itemsSummary: String? = null,
        extraNotes: String? = null,
        networkName: String = "",
        supportPhone: String = ""
    ) {
        val (resolvedName, resolvedPhone) = resolveTenantIdentity(context, networkName, supportPhone)
        val phone = party?.phone.orEmpty()
        val partyName = party?.name ?: "العميل الكريم"

        val receiptMessage = buildString {
            if (resolvedName.isNotBlank()) {
                append("🌐 *$resolvedName*\n")
            }
            append("📄 *فاتورة مبيعات كروت إنترنت*\n")
            append("━━━━━━━━━━━━━━━━━━━━\n")
            append("رقم الفاتورة: #$docNumber\n")
            append("العميل: $partyName\n")
            if (!itemsSummary.isNullOrBlank()) {
                append("البنود: $itemsSummary\n")
            }
            append("الإجمالي: $totalText\n")
            append("المدفوع: $paidText\n")
            if (remainingText.isNotBlank() && remainingText != "0 ر.ي" && remainingText != "0.00 YER") {
                append("المتبقي (آجل): $remainingText\n")
            }
            if (!extraNotes.isNullOrBlank()) {
                append("ملاحظات: $extraNotes\n")
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            if (resolvedName.isNotBlank()) {
                append("✨ شكراً لتعاملكم مع $resolvedName")
            } else {
                append("✨ شكراً لتعاملكم معنا")
            }
            if (resolvedPhone.isNotBlank()) {
                append("\n📞 للتواصل: $resolvedPhone")
            }
        }

        sendTextMessage(
            context = context,
            phoneNumber = phone,
            message = receiptMessage,
            pickerSubtitleAr = "فاتورة #$docNumber • $partyName"
        )
    }

    /**
     * Builds and dispatches an account statement summary to a party via WhatsApp / Share picker,
     * carrying the active tenant's network identity.
     */
    fun dispatchStatementSummary(
        context: Context,
        party: PartyEntity,
        openingBalanceText: String,
        closingBalanceText: String,
        transactionCount: Int,
        recentMovementText: String? = null,
        networkName: String = "",
        supportPhone: String = ""
    ) {
        val (resolvedName, resolvedPhone) = resolveTenantIdentity(context, networkName, supportPhone)
        val headerTitle = if (resolvedName.isNotBlank()) "📊 *كشف حساب مالي - $resolvedName*" else "📊 *كشف حساب مالي*"
        val message = buildString {
            append("$headerTitle\n")
            append("━━━━━━━━━━━━━━━━━━━━\n")
            append("الطرف: ${party.name}\n")
            append("الرصيد الافتتاحي: $openingBalanceText\n")
            append("عدد العمليات المقيدة: $transactionCount\n")
            if (!recentMovementText.isNullOrBlank()) {
                append(recentMovementText)
                append("\n")
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            append("*الرصيد الجاري المستحق: $closingBalanceText*\n")
            append("تاريخ الإشعار: ${com.example.core.time.AppClock.todayLocalDate()}\n")
            append("نسعد دائماً بخدمتكم.")
            if (resolvedPhone.isNotBlank()) {
                append("\n📞 للتواصل: $resolvedPhone")
            }
        }

        sendTextMessage(
            context = context,
            phoneNumber = party.phone,
            message = message,
            pickerSubtitleAr = "كشف حساب • ${party.name}"
        )
    }

    /**
     * Pure, unit-testable builder for a formatted In-Kind Partner Capital Contribution voucher text.
     */
    fun buildPartnerContributionShareMessage(
        partnerName: String,
        line: PartnerStatementLine,
        networkName: String = "",
        supportPhone: String = ""
    ): String {
        val localValueMinor = if (line.creditMinor > 0L) line.creditMinor else line.debitMinor
        val origCurr = CurrencyCode.fromString(line.currency)
        val dateStr = TransactionDateUtils.formatEpochDay(line.dateEpochDay)
        val cleanNetName = networkName.trim()
        val cleanPhone = supportPhone.trim()

        return buildString {
            if (cleanNetName.isNotBlank()) {
                append("🌐 *$cleanNetName*\n")
            }
            append("🧱 *سند مساهمة عينية برأس المال #${line.docNumber}*\n")
            append("━━━━━━━━━━━━━━━━━━━━\n")
            append("رقم السند: #${line.docNumber}\n")
            append("التاريخ: $dateStr\n")
            append("اسم الشريك: $partnerName\n")
            append("الحساب: ${line.accountCode} (رأس المال)\n")
            append("البيان / الأصول المساهم بها:\n${line.description.ifBlank { line.motionNameAr }}\n")
            if (line.assetDetails.isNotEmpty()) {
                append("تفاصيل الأصول العينية:\n")
                line.assetDetails.forEachIndexed { idx, asset ->
                    append(
                        "  ${idx + 1}. ${asset.name} — ${Money(asset.purchaseCostMinor, CurrencyCode.YER).format()} (العمر: ${asset.usefulLifeMonths} شهر)\n"
                    )
                }
            }
            if (line.docNotes.isNotBlank() && line.docNotes.trim() != line.description.trim()) {
                append("ملاحظات إضافية: ${line.docNotes.trim()}\n")
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            if (origCurr != CurrencyCode.YER) {
                val rateStr = ExchangeRate.formatRateMicros(line.exchangeRateMicros)
                append("المبلغ الأصلي: ${Money(line.amountOrigMinor, origCurr).format()}\n")
                append("سعر الصرف: $rateStr ريال/${origCurr.name}\n")
            }
            append("القيمة بالعملة المحلية: *${Money(localValueMinor, CurrencyCode.YER).format()}*\n")
            append("رصيد رأس المال بعد العملية: *${Money(line.capitalRunningBalanceMinor, CurrencyCode.YER).format()}*\n")
            append("━━━━━━━━━━━━━━━━━━━━\n")
            if (cleanNetName.isNotBlank()) {
                append("✨ صادر عبر $cleanNetName")
            } else {
                append("✨ صادر عبر نظام SamMikrotik المحاسبي")
            }
            if (cleanPhone.isNotBlank()) {
                append("\n📞 للتواصل: $cleanPhone")
            }
        }
    }

    /**
     * Dispatches a formatted In-Kind Capital Contribution voucher text via WhatsApp / Share picker.
     */
    fun dispatchPartnerContributionShare(
        context: Context,
        partnerName: String,
        partnerPhone: String = "",
        line: PartnerStatementLine,
        networkName: String = "",
        supportPhone: String = "",
        forcePicker: Boolean = true
    ) {
        val (resolvedName, resolvedPhone) = resolveTenantIdentity(context, networkName, supportPhone)
        val message = buildPartnerContributionShareMessage(
            partnerName = partnerName,
            line = line,
            networkName = resolvedName,
            supportPhone = resolvedPhone
        )
        sendTextMessage(
            context = context,
            phoneNumber = partnerPhone,
            message = message,
            forcePicker = forcePicker,
            pickerTitleAr = "مشاركة سند مساهمة عينية #${line.docNumber}",
            pickerSubtitleAr = "$partnerName • حساب ${line.accountCode}"
        )
    }

    /**
     * Pure, unit-testable builder for a formatted Purchase Invoice message ready to send to an agent or partner.
     */
    fun buildPurchaseInvoiceShareMessage(
        invoice: DocumentEntity,
        items: List<DocumentItemEntity>,
        vendorName: String,
        networkName: String = "",
        supportPhone: String = ""
    ): String {
        val curr = CurrencyCode.fromString(invoice.currency)
        val isVoided = invoice.status == "VOIDED"
        val formattedCode = "#PUR-${invoice.fiscalYear}-${invoice.docNumber.toString().padStart(4, '0')}"
        val dateStr = TransactionDateUtils.formatEpochDay(invoice.dateEpochDay)
        val cleanNetName = networkName.trim()
        val cleanPhone = supportPhone.trim()

        return buildString {
            if (cleanNetName.isNotBlank()) {
                append("🌐 *$cleanNetName*\n")
            }
            append("🧾 *فاتورة مشتريات ومعدات $formattedCode*\n")
            if (isVoided) {
                append("⚠️ *الحالة: فاتورة ملغية بقيد عكسي (VOIDED)*\n")
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            append("رقم الفاتورة: #${invoice.docNumber} ($formattedCode)\n")
            append("المورد: ${vendorName.ifBlank { "مورد عام" }}\n")
            append("التاريخ: $dateStr\n")
            if (items.isNotEmpty()) {
                append("الأصناف والمعدات:\n")
                items.forEachIndexed { idx, itm ->
                    val assetTag = if (itm.isAsset) " [أصل ثابت 1501]" else ""
                    append(
                        "  ${idx + 1}. ${itm.description.ifBlank { "بند مشتريات" }}$assetTag — ${itm.quantity} × ${Money(itm.unitPriceMinor, curr).format()} = ${Money(itm.totalMinor, curr).format()}\n"
                    )
                }
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            append("الإجمالي: *${Money(invoice.totalMinor, curr).format()}*\n")
            if (curr != CurrencyCode.YER) {
                val rateStr = ExchangeRate.formatRateMicros(invoice.exchangeRateMicros)
                append("سعر الصرف: $rateStr ريال/${curr.name}\n")
                append("المعادل بالعملة المحلية: *${Money(invoice.totalBaseMinor, CurrencyCode.YER).format()}*\n")
            }
            if (invoice.notes.isNotBlank()) {
                append("البيان والملاحظات: ${invoice.notes.trim()}\n")
            }
            append("━━━━━━━━━━━━━━━━━━━━\n")
            if (cleanNetName.isNotBlank()) {
                append("✨ صادر عبر $cleanNetName")
            } else {
                append("✨ صادر عبر نظام SamMikrotik المحاسبي")
            }
            if (cleanPhone.isNotBlank()) {
                append("\n📞 للتواصل: $cleanPhone")
            }
        }
    }

    /**
     * Dispatches a formatted Purchase Invoice text via WhatsApp / Share picker.
     */
    fun dispatchPurchaseInvoiceShare(
        context: Context,
        invoice: DocumentEntity,
        items: List<DocumentItemEntity>,
        vendor: PartyEntity?,
        targetPhone: String = vendor?.phone.orEmpty(),
        networkName: String = "",
        supportPhone: String = "",
        forcePicker: Boolean = true
    ) {
        val (resolvedName, resolvedPhone) = resolveTenantIdentity(context, networkName, supportPhone)
        val vendorName = vendor?.name?.ifBlank { "مورد عام" } ?: "مورد عام"
        val message = buildPurchaseInvoiceShareMessage(
            invoice = invoice,
            items = items,
            vendorName = vendorName,
            networkName = resolvedName,
            supportPhone = resolvedPhone
        )
        sendTextMessage(
            context = context,
            phoneNumber = targetPhone,
            message = message,
            forcePicker = forcePicker,
            pickerTitleAr = "مشاركة فاتورة المشتريات #${invoice.docNumber}",
            pickerSubtitleAr = "$vendorName • ${Money(invoice.totalMinor, CurrencyCode.fromString(invoice.currency)).format()}"
        )
    }
}
