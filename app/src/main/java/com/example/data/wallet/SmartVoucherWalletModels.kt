package com.example.data.wallet

import java.util.UUID

/**
 * Hierarchical Role in the Smart Voucher Wallet system:
 * ADMIN (Network Owner Vault) -> AGENT (Field Distributor Wallet) -> POS (Point of Sale Wallet)
 */
enum class WalletHolderRole(val code: String, val labelAr: String) {
    ADMIN("ADMIN", "خزينة المالك"),
    AGENT("AGENT", "محفظة وكيل"),
    POS("POS", "محفظة نقطة بيع");

    companion object {
        fun fromCode(code: String?): WalletHolderRole {
            return entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: ADMIN
        }
    }
}

enum class WalletVoucherStatus(val code: String, val labelAr: String) {
    AVAILABLE("AVAILABLE", "متاح للبيع"),
    SOLD("SOLD", "مباع");

    companion object {
        fun fromCode(code: String?): WalletVoucherStatus {
            return entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: AVAILABLE
        }
    }
}

enum class VoucherTransferPaymentMode(val code: String, val labelAr: String) {
    CASH("CASH", "نقداً"),
    CREDIT("CREDIT", "آجل / دين");

    companion object {
        fun fromCode(code: String?): VoucherTransferPaymentMode {
            return entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: CREDIT
        }
    }
}

/**
 * Destination mode in QuickCardGeneratorScreen:
 * - PRINT_PDF: Standard generation for A4 PDF printing / paper sheets.
 * - DIGITAL_WALLET: Direct router injection + cloud wallet storage + wholesale accounting entry.
 */
enum class CardGenerationDestinationMode(val code: String, val labelAr: String) {
    PRINT_PDF("PRINT_PDF", "توليد للطباعة (PDF / ورق)"),
    DIGITAL_WALLET("DIGITAL_WALLET", "محفظة رقمية داخلية (Digital Wallet)"),
    EXTERNAL_WALLET("EXTERNAL_WALLET", "تصدير لمحفظة خارجية (CSV / TXT)")
}

/**
 * Result summary after generating & injecting a batch directly into a Digital Wallet.
 */
data class DigitalWalletGenerationSummary(
    val batchId: String,
    val quantity: Int,
    val packageId: String,
    val packageName: String,
    val profileName: String,
    val recipientId: String,
    val recipientName: String,
    val recipientRole: WalletHolderRole,
    val recipientPhone: String = "",
    val retailUnitPriceMinor: Long,
    val wholesaleUnitPriceMinor: Long,
    val totalWholesaleAmountMinor: Long,
    val paymentMode: VoucherTransferPaymentMode,
    val isQueuedOffline: Boolean = false,
    val accountingDocNumber: Long? = null
)

/**
 * Represents a single digital voucher stored in Firestore collection `wallet_vouchers`.
 */
data class WalletVoucher(
    val id: String,
    val code: String,
    val password: String = "",
    val packageId: String = "",
    val profileName: String,
    val price: Long,
    val priceMinor: Long = price * 100L,
    val networkId: String,
    val holderId: String = "ADMIN",
    val holderName: String = "خزينة المالك",
    val holderRole: WalletHolderRole = WalletHolderRole.ADMIN,
    val partyId: String? = null,
    val status: WalletVoucherStatus = WalletVoucherStatus.AVAILABLE,
    val createdAt: Long = System.currentTimeMillis(),
    val soldAt: Long? = null,
    val soldBy: String? = null,
    val soldByName: String? = null,
    val customerPhone: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "code" to code,
        "password" to password,
        "packageId" to packageId,
        "profileName" to profileName,
        "price" to price,
        "priceMinor" to priceMinor,
        "networkId" to networkId,
        "holderId" to holderId,
        "holderName" to holderName,
        "holderRole" to holderRole.code,
        "partyId" to partyId,
        "status" to status.code,
        "createdAt" to createdAt,
        "soldAt" to soldAt,
        "soldBy" to soldBy,
        "soldByName" to soldByName,
        "customerPhone" to customerPhone
    )

    companion object {
        fun buildDocumentId(networkId: String, code: String): String {
            val safeNet = networkId.trim().replace("/", "_").ifBlank { "DEFAULT_ORG" }
            val safeCode = code.trim().replace("/", "_")
            return "${safeNet}_${safeCode}"
        }

        fun fromMap(map: Map<String, Any?>?): WalletVoucher? {
            if (map == null) return null
            val code = (map["code"] as? String)?.trim().orEmpty()
            if (code.isBlank()) return null
            val networkId = (map["networkId"] as? String)?.trim().orEmpty().ifBlank { "DEFAULT_ORG" }
            val id = (map["id"] as? String)?.trim().orEmpty().ifBlank { buildDocumentId(networkId, code) }
            val price = (map["price"] as? Number)?.toLong() ?: 0L
            val priceMinor = (map["priceMinor"] as? Number)?.toLong() ?: (price * 100L)
            return WalletVoucher(
                id = id,
                code = code,
                password = (map["password"] as? String)?.trim().orEmpty(),
                packageId = (map["packageId"] as? String)?.trim().orEmpty(),
                profileName = (map["profileName"] as? String)?.trim().orEmpty().ifBlank { "فئة $price" },
                price = price,
                priceMinor = priceMinor,
                networkId = networkId,
                holderId = (map["holderId"] as? String)?.trim().orEmpty().ifBlank { "ADMIN" },
                holderName = (map["holderName"] as? String)?.trim().orEmpty().ifBlank { "خزينة المالك" },
                holderRole = WalletHolderRole.fromCode(map["holderRole"] as? String),
                partyId = (map["partyId"] as? String)?.trim()?.takeIf { it.isNotBlank() },
                status = WalletVoucherStatus.fromCode(map["status"] as? String),
                createdAt = (map["createdAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                soldAt = (map["soldAt"] as? Number)?.toLong(),
                soldBy = map["soldBy"] as? String,
                soldByName = map["soldByName"] as? String,
                customerPhone = map["customerPhone"] as? String
            )
        }
    }
}

/**
 * Candidate voucher parsed in Step 1 & Step 2 of `AddVouchersWizardScreen`.
 */
data class ParsedVoucherCandidate(
    val code: String,
    val password: String = "",
    val lineIndex: Int
)

/**
 * Smart inspection summary produced in Step 2 of `AddVouchersWizardScreen`.
 */
data class VoucherInspectionReport(
    val profileName: String,
    val packageId: String,
    val unitPrice: Long,
    val readyItems: List<ParsedVoucherCandidate>,
    val existingInCloudCodes: List<String>,
    val duplicateInInputCodes: List<String>,
    val invalidLines: List<String>
) {
    val readyCount: Int get() = readyItems.size
    val existingInCloudCount: Int get() = existingInCloudCodes.size
    val duplicateInInputCount: Int get() = duplicateInInputCodes.size
    val invalidCount: Int get() = invalidLines.size
}

/**
 * Represents an inventory transfer operation in collection `voucher_transfers`
 * (Admin -> Agent, Admin -> POS, or Agent -> POS).
 */
data class VoucherTransferRecord(
    val transferId: String = "VTR_${UUID.randomUUID().toString().replace("-", "").take(10).uppercase()}",
    val networkId: String,
    val fromHolderId: String,
    val fromHolderName: String,
    val fromHolderRole: WalletHolderRole,
    val toHolderId: String,
    val toHolderName: String,
    val toHolderRole: WalletHolderRole,
    val partyId: String? = null,
    val packageId: String = "",
    val profileName: String,
    val unitPrice: Long,
    val unitPriceMinor: Long = unitPrice * 100L,
    val quantity: Int,
    val totalAmountMinor: Long = unitPriceMinor * quantity,
    val paymentMode: VoucherTransferPaymentMode = VoucherTransferPaymentMode.CREDIT,
    val createdAt: Long = System.currentTimeMillis(),
    val issuedByUid: String = ""
) {
    /**
     * Strict Data Isolation policy for transfer history:
     * - NETWORK_OWNER: sees all network transfers.
     * - DISTRIBUTOR_AGENT: sees ONLY transfers received by this agent (`toHolderId`)
     *   or executed by this agent (`fromHolderId` or `issuedByUid`).
     *   Never sees Owner->OtherPOS or OtherAgent transfers.
     * - POS_MERCHANT: sees only transfers directed to their own party.
     */
    fun isVisibleToRole(
        role: com.example.data.auth.AppUserRole,
        currentAgentIds: Set<String> = emptySet(),
        currentUid: String? = null,
        boundPartyId: String? = null
    ): Boolean {
        return when (role) {
            com.example.data.auth.AppUserRole.NETWORK_OWNER -> true
            com.example.data.auth.AppUserRole.DISTRIBUTOR_AGENT -> {
                val normalizedIds = currentAgentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
                val cleanUid = currentUid?.trim().orEmpty()
                if (normalizedIds.isEmpty() && cleanUid.isBlank()) return false
                val matchesTo = normalizedIds.any { it.equals(toHolderId.trim(), ignoreCase = true) }
                val matchesFrom = normalizedIds.any { it.equals(fromHolderId.trim(), ignoreCase = true) }
                val matchesIssuer = cleanUid.isNotBlank() && issuedByUid.trim().equals(cleanUid, ignoreCase = true)
                matchesTo || matchesFrom || matchesIssuer
            }
            com.example.data.auth.AppUserRole.POS_MERCHANT -> {
                val cleanParty = boundPartyId?.trim().orEmpty()
                cleanParty.isNotBlank() && (
                    toHolderId.trim().equals(cleanParty, ignoreCase = true) ||
                        partyId?.trim()?.equals(cleanParty, ignoreCase = true) == true
                    )
            }
        }
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "transferId" to transferId,
        "networkId" to networkId,
        "fromHolderId" to fromHolderId,
        "fromHolderName" to fromHolderName,
        "fromHolderRole" to fromHolderRole.code,
        "toHolderId" to toHolderId,
        "toHolderName" to toHolderName,
        "toHolderRole" to toHolderRole.code,
        "partyId" to partyId,
        "packageId" to packageId,
        "profileName" to profileName,
        "unitPrice" to unitPrice,
        "unitPriceMinor" to unitPriceMinor,
        "quantity" to quantity,
        "totalAmountMinor" to totalAmountMinor,
        "paymentMode" to paymentMode.code,
        "createdAt" to createdAt,
        "issuedByUid" to issuedByUid
    )

    companion object {
        fun fromMap(map: Map<String, Any?>?): VoucherTransferRecord? {
            if (map == null) return null
            val transferId = (map["transferId"] as? String)?.trim().orEmpty()
            if (transferId.isBlank()) return null
            val unitPrice = (map["unitPrice"] as? Number)?.toLong() ?: 0L
            val unitPriceMinor = (map["unitPriceMinor"] as? Number)?.toLong() ?: (unitPrice * 100L)
            val qty = (map["quantity"] as? Number)?.toInt() ?: 0
            return VoucherTransferRecord(
                transferId = transferId,
                networkId = (map["networkId"] as? String).orEmpty().ifBlank { "DEFAULT_ORG" },
                fromHolderId = (map["fromHolderId"] as? String).orEmpty().ifBlank { "ADMIN" },
                fromHolderName = (map["fromHolderName"] as? String).orEmpty(),
                fromHolderRole = WalletHolderRole.fromCode(map["fromHolderRole"] as? String),
                toHolderId = (map["toHolderId"] as? String).orEmpty(),
                toHolderName = (map["toHolderName"] as? String).orEmpty(),
                toHolderRole = WalletHolderRole.fromCode(map["toHolderRole"] as? String),
                partyId = map["partyId"] as? String,
                packageId = (map["packageId"] as? String).orEmpty(),
                profileName = (map["profileName"] as? String).orEmpty(),
                unitPrice = unitPrice,
                unitPriceMinor = unitPriceMinor,
                quantity = qty,
                totalAmountMinor = (map["totalAmountMinor"] as? Number)?.toLong() ?: (unitPriceMinor * qty),
                paymentMode = VoucherTransferPaymentMode.fromCode(map["paymentMode"] as? String),
                createdAt = (map["createdAt"] as? Number)?.toLong() ?: 0L,
                issuedByUid = (map["issuedByUid"] as? String)?.trim().orEmpty()
            )
        }
    }
}

/**
 * Aggregated category summary for a holder's wallet (used in `PosWalletScreen` and `DistributeVouchersScreen`).
 */
data class WalletCategorySummary(
    val profileName: String,
    val packageId: String,
    val price: Long,
    val priceMinor: Long,
    val availableCount: Int,
    val soldCount: Int = 0
)

/**
 * Pure parser & validator for Voucher Wizard Step 1 -> Step 2 and WhatsApp Dispatch formatting.
 */
object SmartVoucherParser {

    private val HEADER_TOKENS = setOf(
        "username", "user", "code", "voucher", "card", "login", "id",
        "الكود", "رمز الكرت", "اسم المستخدم", "رقم الكرت"
    )

    private val VALID_CODE_REGEX = Regex("^[A-Za-z0-9._\\-@#*+]{3,32}$")

    /**
     * Parses raw multi-line text or CSV/TXT content and classifies every row into:
     * 1. Ready to save (green)
     * 2. Existing in cloud (orange - auto-excluded)
     * 3. Duplicate in input (yellow - auto-excluded)
     * 4. Invalid line (red)
     */
    fun inspectRawInput(
        rawText: String,
        profileName: String,
        packageId: String,
        unitPrice: Long,
        existingCloudCodes: Set<String>
    ): VoucherInspectionReport {
        val normalizedCloudSet = existingCloudCodes.map { it.trim() }.toSet()
        val seenInInput = mutableSetOf<String>()

        val readyItems = mutableListOf<ParsedVoucherCandidate>()
        val existingInCloud = mutableListOf<String>()
        val duplicateInInput = mutableListOf<String>()
        val invalidLines = mutableListOf<String>()

        val lines = rawText.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        lines.forEachIndexed { index, rawLine ->
            val trimmed = rawLine.trim().removePrefix("\uFEFF")
            if (trimmed.isEmpty()) {
                // If user pasted blank lines between codes while there is content, record as invalid empty line only if rawText has multiple lines
                if (lines.size > 1) {
                    invalidLines.add("سطر فارغ (#${index + 1})")
                }
                return@forEachIndexed
            }

            // Ignore comment lines starting with # or //
            if (trimmed.startsWith("#") || trimmed.startsWith("//")) {
                invalidLines.add(trimmed)
                return@forEachIndexed
            }

            // Split by comma, semicolon, or tab
            val parts = trimmed.split(',', ';', '\t').map {
                it.trim().trim('"', '\'')
            }

            val firstCol = parts.getOrNull(0).orEmpty()
            val secondCol = parts.getOrNull(1).orEmpty()

            // Check if header line (e.g., "username,password" or "code")
            if (index == 0 && firstCol.lowercase() in HEADER_TOKENS) {
                return@forEachIndexed
            }

            // Validate code format (no spaces inside code, length 3..32)
            if (firstCol.isBlank() || firstCol.contains(' ') || !VALID_CODE_REGEX.matches(firstCol)) {
                invalidLines.add(trimmed)
                return@forEachIndexed
            }

            if (firstCol in seenInInput) {
                duplicateInInput.add(firstCol)
                return@forEachIndexed
            }
            seenInInput.add(firstCol)

            if (firstCol in normalizedCloudSet) {
                existingInCloud.add(firstCol)
                return@forEachIndexed
            }

            readyItems.add(
                ParsedVoucherCandidate(
                    code = firstCol,
                    password = secondCol,
                    lineIndex = index + 1
                )
            )
        }

        return VoucherInspectionReport(
            profileName = profileName,
            packageId = packageId,
            unitPrice = unitPrice,
            readyItems = readyItems,
            existingInCloudCodes = existingInCloud,
            duplicateInInputCodes = duplicateInInput,
            invalidLines = invalidLines
        )
    }

    /**
     * Formats the 1-Tap WhatsApp Dispatch message for a sold voucher, including:
     * - Network Name & Package Name
     * - Voucher Code (and Password if present)
     * - Quick Hotspot Login URL (if configured in NetworkConfig)
     */
    fun buildWhatsAppVoucherMessage(
        voucher: WalletVoucher,
        networkName: String,
        hotspotDomain: String = "",
        supportPhone: String = ""
    ): String {
        val cleanDomain = hotspotDomain.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')

        val quickLoginUrl = if (cleanDomain.isNotBlank()) {
            if (voucher.password.isNotBlank()) {
                "http://$cleanDomain/login?username=${voucher.code}&password=${voucher.password}"
            } else {
                "http://$cleanDomain/login?username=${voucher.code}"
            }
        } else ""

        return buildString {
            appendLine("🌐 *${networkName.ifBlank { "شبكة الإنترنت" }}*")
            appendLine("━━━━━━━━━━━━━━━━━━")
            appendLine("📦 الباقة: *${voucher.profileName}*")
            if (voucher.price > 0L) {
                appendLine("💰 السعر: *${voucher.price} ريال*")
            }
            appendLine("🔑 رمز الكرت: *${voucher.code}*")
            if (voucher.password.isNotBlank() && voucher.password != voucher.code) {
                appendLine("🔒 كلمة المرور: *${voucher.password}*")
            }
            if (quickLoginUrl.isNotBlank()) {
                appendLine("━━━━━━━━━━━━━━━━━━")
                appendLine("⚡ للدخول السريع بنقرة واحدة:")
                appendLine(quickLoginUrl)
            }
            if (supportPhone.isNotBlank()) {
                appendLine("━━━━━━━━━━━━━━━━━━")
                append("📞 خدمة العملاء: $supportPhone")
            }
        }.trim()
    }

    /**
     * Formats a WhatsApp notification message when recharging a Digital Wallet (Owner Vault, Agent, or POS)
     * directly from Quick Card Generator.
     */
    fun buildWalletRechargeWhatsAppMessage(
        summary: DigitalWalletGenerationSummary,
        networkName: String,
        supportPhone: String = ""
    ): String {
        val wholesaleMajor = summary.wholesaleUnitPriceMinor / 100L
        val totalWholesaleMajor = summary.totalWholesaleAmountMinor / 100L
        return buildString {
            appendLine("🌐 *${networkName.ifBlank { "شبكة الإنترنت" }}*")
            appendLine("━━━━━━━━━━━━━━━━━━")
            appendLine("⚡ *إشعار تغذية محفظة الكروت الرقمية*")
            appendLine("👤 المستلم: *${summary.recipientName}* (${summary.recipientRole.labelAr})")
            appendLine("📦 الباقة: *${summary.packageName}* (${summary.profileName})")
            appendLine("🔢 الكمية المضافة: *${summary.quantity} كرت*")
            if (summary.recipientRole != WalletHolderRole.ADMIN && summary.wholesaleUnitPriceMinor > 0L) {
                appendLine("💵 سعر الجملة للكرت: *$wholesaleMajor ريال*")
                appendLine("💰 إجمالي القيمة: *$totalWholesaleMajor ريال*")
                appendLine("💳 نوع العملية المالية: *${summary.paymentMode.labelAr}*")
            }
            appendLine("━━━━━━━━━━━━━━━━━━")
            appendLine("✅ الكروت مفعلة في الميكروتك ومتاحة الآن في محفظتك الرقمية داخل التطبيق وجاهزة للبيع الفوري.")
            if (supportPhone.isNotBlank()) {
                append("📞 الإدارة / الدعم: $supportPhone")
            }
        }.trim()
    }
}
