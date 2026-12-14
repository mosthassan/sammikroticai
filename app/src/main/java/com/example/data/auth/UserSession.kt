package com.example.data.auth

import androidx.annotation.Keep
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * SaaS Multi-Role Access Control (RBAC) Roles for SamMikrotik.
 *
 * - [NETWORK_OWNER]: Full 100% access to MikroTik router configuration, Card Studio,
 *   Inventory, Financial Reports, Purchases/Assets, Partners/Equity, and Team Management.
 * - [DISTRIBUTOR_AGENT]: Field distributor/agent with customizable permissions granted by the Network Owner.
 * - [POS_MERCHANT]: Point of Sale / Grocery owner (`صاحب نقطة بيع / بقالة`) with strictly Read-Only
 *   access to their own party statement (`PartyLedger`), invoice/receipt history, and restock/support requests.
 */
enum class AppUserRole(
    val titleAr: String,
    val badgeAr: String,
    val subtitleAr: String
) {
    NETWORK_OWNER(
        titleAr = "مالك الشبكة",
        badgeAr = "👑 مالك الشبكة",
        subtitleAr = "صلاحيات كاملة لإدارة الميكروتك والمحاسبة والوكلاء"
    ),
    DISTRIBUTOR_AGENT(
        titleAr = "وكيل / موزع",
        badgeAr = "🚚 وكيل ميداني",
        subtitleAr = "صلاحيات التوزيع الميداني والتحصيل وفق تفويض المالك"
    ),
    POS_MERCHANT(
        titleAr = "نقطة بيع (بقالة)",
        badgeAr = "🏪 نقطة بيع (بقالة)",
        subtitleAr = "بوابة الشفافية الرقمية لمتابعة كشف الحساب والفواتير"
    );

    companion object {
        fun fromNameOrDefault(name: String?): AppUserRole {
            if (name.isNullOrBlank()) return NETWORK_OWNER
            return entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: NETWORK_OWNER
        }
    }
}

/**
 * Granular permissions controlled by the [AppUserRole.NETWORK_OWNER] for [AppUserRole.DISTRIBUTOR_AGENT].
 *
 * Hard Restriction: [AppUserRole.DISTRIBUTOR_AGENT] and [AppUserRole.POS_MERCHANT] can NEVER access
 * RouterOS IP/API settings, WiFi Spectrum, Partner Equity, Capital, Net Profit Reports, or Purchases/Assets.
 */
data class AgentPermissions(
    val canCreateSalesInvoices: Boolean = true,
    val canCollectReceipts: Boolean = true,
    val canCreateDisbursements: Boolean = false,
    val canViewAssignedStock: Boolean = true,
    val canGeneratePosCodes: Boolean = true
) {
    fun toMap(): Map<String, Any> = mapOf(
        "canCreateSalesInvoices" to canCreateSalesInvoices,
        "canCollectReceipts" to canCollectReceipts,
        "canCreateDisbursements" to canCreateDisbursements,
        "canViewAssignedStock" to canViewAssignedStock,
        "canGeneratePosCodes" to canGeneratePosCodes
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("canCreateSalesInvoices", canCreateSalesInvoices)
        put("canCollectReceipts", canCollectReceipts)
        put("canCreateDisbursements", canCreateDisbursements)
        put("canViewAssignedStock", canViewAssignedStock)
        put("canGeneratePosCodes", canGeneratePosCodes)
    }

    companion object {
        val FULL_OWNER = AgentPermissions(
            canCreateSalesInvoices = true,
            canCollectReceipts = true,
            canCreateDisbursements = true,
            canViewAssignedStock = true,
            canGeneratePosCodes = true
        )

        val READ_ONLY_NONE = AgentPermissions(
            canCreateSalesInvoices = false,
            canCollectReceipts = false,
            canCreateDisbursements = false,
            canViewAssignedStock = false,
            canGeneratePosCodes = false
        )

        fun fromMap(map: Map<String, Any?>?): AgentPermissions {
            if (map == null) return AgentPermissions()
            return AgentPermissions(
                canCreateSalesInvoices = (map["canCreateSalesInvoices"] as? Boolean) ?: true,
                canCollectReceipts = (map["canCollectReceipts"] as? Boolean) ?: true,
                canCreateDisbursements = (map["canCreateDisbursements"] as? Boolean) ?: false,
                canViewAssignedStock = (map["canViewAssignedStock"] as? Boolean) ?: true,
                canGeneratePosCodes = (map["canGeneratePosCodes"] as? Boolean) ?: true
            )
        }

        fun fromJson(json: JSONObject?): AgentPermissions {
            if (json == null) return AgentPermissions()
            return AgentPermissions(
                canCreateSalesInvoices = json.optBoolean("canCreateSalesInvoices", true),
                canCollectReceipts = json.optBoolean("canCollectReceipts", true),
                canCreateDisbursements = json.optBoolean("canCreateDisbursements", false),
                canViewAssignedStock = json.optBoolean("canViewAssignedStock", true),
                canGeneratePosCodes = json.optBoolean("canGeneratePosCodes", true)
            )
        }
    }
}

/**
 * Strict, deterministic Role Access Policy enforcing hard restrictions and granular agent flags.
 */
object RoleAccessPolicy {
    // Hard-restricted owner-only capabilities (NEVER accessible to DISTRIBUTOR_AGENT or POS_MERCHANT)
    fun canAccessRouterOsSettings(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessRouterOsTerminal(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessWifiSpectrum(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessRemoteSpectrum(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessPartnerEquityAndCapital(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessNetProfitReports(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessPurchasesAndAssets(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessCardStudioGeneration(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessTeamAndCodesManager(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessAuditAndInspection(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER
    fun canAccessYearEndClosing(role: AppUserRole): Boolean = role == AppUserRole.NETWORK_OWNER

    // Granular operational capabilities
    fun canCreateSalesInvoices(role: AppUserRole, permissions: AgentPermissions = AgentPermissions()): Boolean =
        when (role) {
            AppUserRole.NETWORK_OWNER -> true
            AppUserRole.DISTRIBUTOR_AGENT -> permissions.canCreateSalesInvoices
            AppUserRole.POS_MERCHANT -> false
        }

    fun canCollectReceipts(role: AppUserRole, permissions: AgentPermissions = AgentPermissions()): Boolean =
        when (role) {
            AppUserRole.NETWORK_OWNER -> true
            AppUserRole.DISTRIBUTOR_AGENT -> permissions.canCollectReceipts
            AppUserRole.POS_MERCHANT -> false
        }

    fun canCreateDisbursements(role: AppUserRole, permissions: AgentPermissions = AgentPermissions()): Boolean =
        when (role) {
            AppUserRole.NETWORK_OWNER -> true
            AppUserRole.DISTRIBUTOR_AGENT -> permissions.canCreateDisbursements
            AppUserRole.POS_MERCHANT -> false
        }

    fun canViewAssignedStock(role: AppUserRole, permissions: AgentPermissions = AgentPermissions()): Boolean =
        when (role) {
            AppUserRole.NETWORK_OWNER -> true
            AppUserRole.DISTRIBUTOR_AGENT -> permissions.canViewAssignedStock
            AppUserRole.POS_MERCHANT -> false
        }

    fun canGeneratePosCodes(role: AppUserRole, permissions: AgentPermissions = AgentPermissions()): Boolean =
        when (role) {
            AppUserRole.NETWORK_OWNER -> true
            AppUserRole.DISTRIBUTOR_AGENT -> permissions.canGeneratePosCodes
            AppUserRole.POS_MERCHANT -> false
        }

    fun canViewPartyStatement(
        role: AppUserRole,
        targetPartyId: String,
        boundPartyId: String?
    ): Boolean = when (role) {
        AppUserRole.NETWORK_OWNER -> true
        AppUserRole.DISTRIBUTOR_AGENT -> true
        AppUserRole.POS_MERCHANT -> !boundPartyId.isNullOrBlank() && boundPartyId == targetPartyId
    }
}

/**
 * Invite & Transparency Access Code model bound to an Agent (`AGT-XXXX`) or POS Merchant (`POS-XXXXXX`).
 * Synced to Firestore under `networks/{networkId}/access_codes/{code}` and cached locally.
 */
data class AccessCodeEntry(
    val code: String,
    val role: AppUserRole,
    val networkId: String,
    val networkName: String,
    val email: String = "",
    val agentId: String? = null,
    val agentName: String = "",
    val agentPin: String = "",
    val agentPinHash: String = "",
    val agentPhone: String = "",
    val partyId: String? = null,
    val partyName: String = "",
    val partyPhone: String = "",
    val permissions: AgentPermissions = AgentPermissions(),
    val isActive: Boolean = true,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val ownerUid: String = "",
    val assignedAgentId: String? = null,
    val assignedAgentUid: String? = null
) {
    val effectivePinHash: String
        get() = agentPinHash.ifBlank { computePinHash(code, agentPin) }

    fun requiresPinVerification(): Boolean = agentPinHash.isNotBlank() || agentPin.isNotBlank()

    fun matchesPinOrName(input: String): Boolean {
        val cleanInput = input.trim()
        if (!requiresPinVerification()) return true
        if (cleanInput.isBlank()) return false
        return if (agentPinHash.isNotBlank()) {
            verifyPinHash(code, cleanInput, agentPinHash)
        } else {
            MessageDigest.isEqual(
                cleanInput.toByteArray(Charsets.UTF_8),
                agentPin.trim().toByteArray(Charsets.UTF_8)
            )
        }
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "code" to code,
        "role" to role.name,
        "networkId" to networkId,
        "networkName" to networkName,
        "email" to email,
        "agentId" to agentId,
        "agentName" to agentName,
        "agentPinHash" to effectivePinHash,
        "agentPhone" to agentPhone,
        "partyId" to partyId,
        "partyName" to partyName,
        "partyPhone" to partyPhone,
        "permissions" to permissions.toMap(),
        "isActive" to isActive,
        "createdAtEpochMs" to createdAtEpochMs,
        "ownerUid" to ownerUid,
        "assignedAgentId" to (assignedAgentId ?: ""),
        "assignedAgentUid" to (assignedAgentUid ?: "")
    )

    fun toPublicCloudMap(): Map<String, Any?> = mapOf(
        "code" to code,
        "role" to role.name,
        "networkId" to networkId,
        "networkName" to networkName,
        "email" to email,
        "agentId" to agentId,
        "agentName" to agentName,
        "agentPinHash" to effectivePinHash,
        "agentPhone" to agentPhone,
        "partyId" to partyId,
        "partyName" to partyName,
        "partyPhone" to partyPhone,
        "permissions" to permissions.toMap(),
        "isActive" to isActive,
        "createdAtEpochMs" to createdAtEpochMs,
        "ownerUid" to ownerUid,
        "assignedAgentId" to (assignedAgentId ?: ""),
        "assignedAgentUid" to (assignedAgentUid ?: "")
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("code", code)
        put("role", role.name)
        put("networkId", networkId)
        put("networkName", networkName)
        put("email", email)
        put("agentId", agentId ?: "")
        put("agentName", agentName)
        put("agentPinHash", effectivePinHash)
        put("agentPhone", agentPhone)
        put("partyId", partyId ?: "")
        put("partyName", partyName)
        put("partyPhone", partyPhone)
        put("permissions", permissions.toJson())
        put("isActive", isActive)
        put("createdAtEpochMs", createdAtEpochMs)
        put("ownerUid", ownerUid)
        put("assignedAgentId", assignedAgentId ?: "")
        put("assignedAgentUid", assignedAgentUid ?: "")
    }

    companion object {
        private const val CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
        private const val SALTED_PIN_PREFIX = "v2"
        private const val SALT_BYTE_LENGTH = 16
        private val secureRandom = SecureRandom()

        fun computeSaltedPinHash(code: String, pin: String, saltHex: String): String {
            val cleanPin = pin.trim()
            val cleanSalt = saltHex.trim().lowercase()
            if (cleanPin.isBlank() || cleanSalt.isBlank()) return ""
            val cleanCode = code.trim().uppercase()
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest("$cleanSalt:$cleanCode:$cleanPin".toByteArray(Charsets.UTF_8))
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return "$SALTED_PIN_PREFIX$$cleanSalt$$hex"
        }

        fun computePinHash(code: String, pin: String): String {
            val cleanPin = pin.trim()
            if (cleanPin.isBlank()) return ""
            val saltBytes = ByteArray(SALT_BYTE_LENGTH)
            secureRandom.nextBytes(saltBytes)
            val saltHex = saltBytes.joinToString("") { "%02x".format(it) }
            return computeSaltedPinHash(code, cleanPin, saltHex)
        }

        private fun computeLegacyUnsaltedPinHash(code: String, pin: String): String {
            val cleanPin = pin.trim()
            if (cleanPin.isBlank()) return ""
            val cleanCode = code.trim().uppercase()
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest((cleanCode + cleanPin).toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun verifyPinHash(code: String, pinInput: String, storedHash: String): Boolean {
            val cleanInput = pinInput.trim()
            val cleanStored = storedHash.trim().lowercase()
            if (cleanInput.isBlank() || cleanStored.isBlank()) return false
            val computed = if (cleanStored.startsWith("$SALTED_PIN_PREFIX$")) {
                val parts = cleanStored.split("$")
                if (parts.size != 3 || parts[1].isBlank() || parts[2].isBlank()) return false
                computeSaltedPinHash(code, cleanInput, parts[1])
            } else {
                computeLegacyUnsaltedPinHash(code, cleanInput)
            }
            if (computed.isBlank()) return false
            return MessageDigest.isEqual(
                computed.toByteArray(Charsets.UTF_8),
                cleanStored.toByteArray(Charsets.UTF_8)
            )
        }

        /**
         * Generates a unique Agent Invite Code in `AGT-XXXX` format (or `AGT-XXXX-XXXX` if 8 chars requested).
         */
        fun generateAgentCodeFormat(existingCodes: Set<String> = emptySet(), suffixLength: Int = 4): String {
            val cleanExisting = existingCodes.map { it.trim().uppercase() }.toSet()
            repeat(50) {
                val part1 = buildString(4) {
                    repeat(4) { append(CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)]) }
                }
                val candidate = if (suffixLength > 4) {
                    val part2 = buildString(4) {
                        repeat(4) { append(CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)]) }
                    }
                    "AGT-$part1-$part2"
                } else {
                    "AGT-$part1"
                }
                if (candidate !in cleanExisting) return candidate
            }
            return "AGT-${System.nanoTime().toString(36).uppercase().takeLast(4).padStart(4, 'X')}"
        }

        /**
         * Normalizes any pasted or manually typed POS Digital Transparency Code:
         * - Converts Arabic-Indic (`٠-٩`) and Persian (`۰-۹`) digits to ASCII digits
         * - Normalizes Unicode dashes and strips spaces/bidi marks
         * - Uppercases and inserts `POS-` if omitted on a 6-char body or `POSXXXXXX`
         */
        fun normalizePosCodeInput(raw: String): String {
            if (raw.isBlank()) return ""
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                when (ch) {
                    in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - '\u0660'.code)).toChar())
                    in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - '\u06F0'.code)).toChar())
                    '\u2010', '\u2011', '\u2012', '\u2013', '\u2014', '\u2212', '\uFE58', '\uFE63', '\uFF0D' -> sb.append('-')
                    '\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E', '\u061C' -> Unit
                    else -> if (!ch.isWhitespace()) sb.append(ch)
                }
            }
            val cleaned = sb.toString().trim().uppercase()
            if (cleaned.isBlank()) return ""
            return when {
                cleaned.startsWith("POS-") -> cleaned
                cleaned.startsWith("POS") && cleaned.length > 3 -> "POS-${cleaned.substring(3).trimStart('-')}"
                !cleaned.contains('-') && !cleaned.startsWith("AGT") && cleaned.length == 6 && cleaned.all { it.isLetterOrDigit() } ->
                    "POS-$cleaned"
                else -> cleaned
            }
        }

        /**
         * Generates a unique 6-character POS Digital Transparency Code (`POS-XXXXXX`).
         */
        fun generatePosCodeFormat(existingCodes: Set<String> = emptySet()): String {
            val cleanExisting = existingCodes.map { it.trim().uppercase() }.toSet()
            repeat(50) {
                val body = buildString(6) {
                    repeat(6) { append(CODE_ALPHABET[secureRandom.nextInt(CODE_ALPHABET.length)]) }
                }
                val candidate = "POS-$body"
                if (candidate !in cleanExisting) return candidate
            }
            return "POS-${System.nanoTime().toString(36).uppercase().takeLast(6).padStart(6, 'X')}"
        }

        /**
         * Builds the official POS Digital Transparency WhatsApp message.
         */
        fun buildPosWhatsAppMessage(networkName: String, code: String): String {
            val cleanNet = networkName.trim().ifBlank { "الشبكة الرئيسية" }
            val cleanCode = code.trim().uppercase()
            return "مرحباً بك في بوابة الشفافية الرقمية لشبكة $cleanNet. كود الدخول الخاص بنقطة البيع لمتابعة كشف حسابك وفواتيرك لحظياً هو: $cleanCode"
        }

        /**
         * Builds the official Distributor/Agent Invite WhatsApp message.
         */
        fun buildAgentWhatsAppMessage(
            networkName: String,
            agentName: String,
            code: String,
            pin: String = ""
        ): String {
            val cleanNet = networkName.trim().ifBlank { "الشبكة الرئيسية" }
            val cleanAgent = agentName.trim().ifBlank { "الوكيل الميداني" }
            val cleanCode = code.trim().uppercase()
            val pinSegment = if (pin.isNotBlank()) " | رمز التحقق (PIN): $pin" else ""
            return "مرحباً $cleanAgent، تم تفويضك كوكيل/موزع ميداني في شبكة $cleanNet. كود دعوة الوكيل للدخول إلى التطبيق هو: $cleanCode$pinSegment"
        }

        @Suppress("UNCHECKED_CAST")
        fun fromMap(map: Map<String, Any?>?): AccessCodeEntry? {
            if (map == null) return null
            val rawCode = map["code"] ?: map["inviteCode"] ?: map["agentCode"] ?: map["posCode"]
            val code = rawCode?.toString()?.trim()?.uppercase().orEmpty()
            if (code.isBlank()) return null
            val roleStr = map["role"]?.toString()
            val role = AppUserRole.fromNameOrDefault(roleStr)
            val permsMap = map["permissions"] as? Map<String, Any?>
            val plainPin = map["agentPin"]?.toString().orEmpty()
            val pinHash = map["agentPinHash"]?.toString().orEmpty().ifBlank {
                computePinHash(code, plainPin)
            }
            return AccessCodeEntry(
                code = code,
                role = role,
                networkId = map["networkId"]?.toString().orEmpty().ifBlank { "DEFAULT_ORG" },
                networkName = map["networkName"]?.toString().orEmpty(),
                email = map["email"]?.toString()?.lowercase()?.trim().orEmpty(),
                agentId = map["agentId"]?.toString()?.takeIf { it.isNotBlank() },
                agentName = (map["agentName"] ?: map["displayName"])?.toString().orEmpty(),
                agentPin = "",
                agentPinHash = pinHash,
                agentPhone = map["agentPhone"]?.toString().orEmpty(),
                partyId = map["partyId"]?.toString()?.takeIf { it.isNotBlank() },
                partyName = (map["partyName"] ?: map["displayName"])?.toString().orEmpty(),
                partyPhone = map["partyPhone"]?.toString().orEmpty(),
                permissions = AgentPermissions.fromMap(permsMap),
                isActive = (map["isActive"] as? Boolean) ?: true,
                createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                ownerUid = map["ownerUid"]?.toString().orEmpty(),
                assignedAgentId = map["assignedAgentId"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                assignedAgentUid = map["assignedAgentUid"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            )
        }

        fun fromJson(json: JSONObject?): AccessCodeEntry? {
            if (json == null) return null
            val code = json.optString("code", "").trim().uppercase()
            if (code.isBlank()) return null
            val role = AppUserRole.fromNameOrDefault(json.optString("role", AppUserRole.DISTRIBUTOR_AGENT.name))
            val plainPin = json.optString("agentPin", "")
            val pinHash = json.optString("agentPinHash", "").ifBlank {
                computePinHash(code, plainPin)
            }
            return AccessCodeEntry(
                code = code,
                role = role,
                networkId = json.optString("networkId", "DEFAULT_ORG").ifBlank { "DEFAULT_ORG" },
                networkName = json.optString("networkName", ""),
                email = json.optString("email", "").trim().lowercase(),
                agentId = json.optString("agentId", "").takeIf { it.isNotBlank() },
                agentName = json.optString("agentName", ""),
                agentPin = "",
                agentPinHash = pinHash,
                agentPhone = json.optString("agentPhone", ""),
                partyId = json.optString("partyId", "").takeIf { it.isNotBlank() },
                partyName = json.optString("partyName", ""),
                partyPhone = json.optString("partyPhone", ""),
                permissions = AgentPermissions.fromJson(json.optJSONObject("permissions")),
                isActive = json.optBoolean("isActive", true),
                createdAtEpochMs = json.optLong("createdAtEpochMs", System.currentTimeMillis()),
                ownerUid = json.optString("ownerUid", ""),
                assignedAgentId = json.optString("assignedAgentId", "").trim().takeIf { it.isNotBlank() },
                assignedAgentUid = json.optString("assignedAgentUid", "").trim().takeIf { it.isNotBlank() }
            )
        }
    }
}

data class UserSession(
    val email: String,
    val displayName: String,
    val photoUrl: String? = null,
    val uid: String = "",
    val isSignedIn: Boolean = true,
    val lastLoginEpochMs: Long = System.currentTimeMillis(),
    val role: AppUserRole = AppUserRole.NETWORK_OWNER,
    val agentId: String? = null,
    val agentName: String? = null,
    val boundPartyId: String? = null,
    val boundPartyName: String? = null,
    val networkId: String = "DEFAULT_ORG",
    val networkName: String = "",
    val accessCode: String? = null,
    val agentPermissions: AgentPermissions = AgentPermissions.FULL_OWNER,
    val assignedAgentId: String? = null,
    val assignedAgentUid: String? = null
)

/**
 * Digital Handshake: Mutual Invoice & Receipt Verification Status (`التأكيد الرقمي المتبادل`).
 * Strictly a metadata layer — NEVER alters, reverses, or blocks IFRS double-entry ledger postings.
 */
enum class DocumentVerificationStatus(
    val posBadgeAr: String,
    val ownerBadgeAr: String
) {
    PENDING_POS_CONFIRMATION(
        posBadgeAr = "⏳ بانتظار تأكيد البقالة",
        ownerBadgeAr = "⏳ بانتظار تأكيد البقالة"
    ),
    CONFIRMED_BY_POS(
        posBadgeAr = "✅ مؤكد من نقطة البيع",
        ownerBadgeAr = "✅ مؤكد من البقالة"
    ),
    DISPUTED_BY_POS(
        posBadgeAr = "⚠️ يوجد ملاحظة / اعتراض",
        ownerBadgeAr = "⚠️ اعتراض من البقالة"
    );

    companion object {
        fun fromNameOrDefault(name: String?): DocumentVerificationStatus {
            if (name.isNullOrBlank()) return PENDING_POS_CONFIRMATION
            return entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
                ?: PENDING_POS_CONFIRMATION
        }
    }
}

/**
 * Metadata record representing POS Merchant verification or dispute of an issued Sales Invoice or Receipt Voucher.
 * Synced to Firestore under `networks/{networkId}/parties/{partyId}/verifications/{documentId}` with full local fallback.
 */
data class DocumentVerificationRecord(
    val documentId: String,
    val partyId: String,
    val networkId: String = "DEFAULT_ORG",
    val status: DocumentVerificationStatus = DocumentVerificationStatus.PENDING_POS_CONFIRMATION,
    val disputeNote: String = "",
    val verifiedAtEpochMs: Long = System.currentTimeMillis(),
    val verifiedByAccessCode: String = ""
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "documentId" to documentId,
        "partyId" to partyId,
        "networkId" to networkId,
        "status" to status.name,
        "disputeNote" to disputeNote,
        "verifiedAtEpochMs" to verifiedAtEpochMs,
        "verifiedByAccessCode" to verifiedByAccessCode
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("documentId", documentId)
        put("partyId", partyId)
        put("networkId", networkId)
        put("status", status.name)
        put("disputeNote", disputeNote)
        put("verifiedAtEpochMs", verifiedAtEpochMs)
        put("verifiedByAccessCode", verifiedByAccessCode)
    }

    companion object {
        fun fromMap(map: Map<String, Any?>?): DocumentVerificationRecord? {
            if (map == null) return null
            val docId = map["documentId"]?.toString()?.trim().orEmpty()
            if (docId.isBlank()) return null
            return DocumentVerificationRecord(
                documentId = docId,
                partyId = map["partyId"]?.toString()?.trim().orEmpty(),
                networkId = map["networkId"]?.toString()?.trim().orEmpty().ifBlank { "DEFAULT_ORG" },
                status = DocumentVerificationStatus.fromNameOrDefault(map["status"]?.toString()),
                disputeNote = map["disputeNote"]?.toString()?.trim().orEmpty(),
                verifiedAtEpochMs = (map["verifiedAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                verifiedByAccessCode = map["verifiedByAccessCode"]?.toString()?.trim().orEmpty()
            )
        }

        fun fromJson(json: JSONObject?): DocumentVerificationRecord? {
            if (json == null) return null
            val docId = json.optString("documentId", "").trim()
            if (docId.isBlank()) return null
            return DocumentVerificationRecord(
                documentId = docId,
                partyId = json.optString("partyId", "").trim(),
                networkId = json.optString("networkId", "DEFAULT_ORG").ifBlank { "DEFAULT_ORG" },
                status = DocumentVerificationStatus.fromNameOrDefault(json.optString("status")),
                disputeNote = json.optString("disputeNote", "").trim(),
                verifiedAtEpochMs = json.optLong("verifiedAtEpochMs", System.currentTimeMillis()),
                verifiedByAccessCode = json.optString("verifiedByAccessCode", "").trim()
            )
        }
    }
}

/**
 * Phase 3: POS Restock Order Status (`حالة طلب تغذية الكروت`).
 * Strictly an operational workflow — NEVER mutates LedgerWriter or inventory until a Sales Invoice is explicitly issued.
 */
enum class RestockOrderStatus(
    val labelAr: String,
    val badgeAr: String
) {
    PENDING(labelAr = "قيد الانتظار", badgeAr = "⏳ قيد الانتظار"),
    PREPARING(labelAr = "جاري التجهيز", badgeAr = "📦 جاري التجهيز"),
    FULFILLED(labelAr = "تم التسليم", badgeAr = "✅ تم التسليم"),
    CANCELLED(labelAr = "ملغي", badgeAr = "❌ ملغي");

    companion object {
        fun fromNameOrDefault(name: String?): RestockOrderStatus {
            if (name.isNullOrBlank()) return PENDING
            return entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: PENDING
        }
    }
}

/**
 * Individual package line item within a [PosRestockOrder].
 */
data class PosRestockOrderItem(
    val packageId: String,
    val packageName: String,
    val unitPrice: Long,
    val requestedQuantity: Int
) {
    val lineTotal: Long
        get() = unitPrice * requestedQuantity.toLong()

    fun toMap(): Map<String, Any?> = mapOf(
        "packageId" to packageId,
        "packageName" to packageName,
        "unitPrice" to unitPrice,
        "requestedQuantity" to requestedQuantity
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("packageId", packageId)
        put("packageName", packageName)
        put("unitPrice", unitPrice)
        put("requestedQuantity", requestedQuantity)
    }

    companion object {
        fun fromMap(map: Map<String, Any?>?): PosRestockOrderItem? {
            if (map == null) return null
            val pkgName = map["packageName"]?.toString()?.trim().orEmpty()
            val qty = (map["requestedQuantity"] as? Number)?.toInt() ?: 0
            if (pkgName.isBlank() || qty <= 0) return null
            return PosRestockOrderItem(
                packageId = map["packageId"]?.toString()?.trim().orEmpty(),
                packageName = pkgName,
                unitPrice = (map["unitPrice"] as? Number)?.toLong() ?: 0L,
                requestedQuantity = qty
            )
        }

        fun fromJson(json: JSONObject?): PosRestockOrderItem? {
            if (json == null) return null
            val pkgName = json.optString("packageName", "").trim()
            val qty = json.optInt("requestedQuantity", 0)
            if (pkgName.isBlank() || qty <= 0) return null
            return PosRestockOrderItem(
                packageId = json.optString("packageId", "").trim(),
                packageName = pkgName,
                unitPrice = json.optLong("unitPrice", 0L),
                requestedQuantity = qty
            )
        }
    }
}

/**
 * Individual message inside a [PosRestockOrder] conversation thread (`مراسلة طلب الكروت`).
 */
@Keep
data class PosOrderMessage(
    val messageId: String,
    val senderRole: AppUserRole = AppUserRole.NETWORK_OWNER,
    val senderName: String = "",
    val text: String,
    val createdAtEpochMs: Long = System.currentTimeMillis()
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "messageId" to messageId,
        "senderRole" to senderRole.name,
        "senderName" to senderName,
        "text" to text,
        "createdAtEpochMs" to createdAtEpochMs
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("messageId", messageId)
        put("senderRole", senderRole.name)
        put("senderName", senderName)
        put("text", text)
        put("createdAtEpochMs", createdAtEpochMs)
    }

    companion object {
        fun fromMap(map: Map<String, Any?>?): PosOrderMessage? {
            if (map == null) return null
            val text = map["text"]?.toString()?.trim().orEmpty()
            if (text.isBlank()) return null
            val role = AppUserRole.entries.firstOrNull {
                it.name.equals(map["senderRole"]?.toString()?.trim(), ignoreCase = true)
            } ?: AppUserRole.NETWORK_OWNER
            val ts = (map["createdAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
            val id = map["messageId"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: "${ts}_${text.hashCode()}"
            return PosOrderMessage(
                messageId = id,
                senderRole = role,
                senderName = map["senderName"]?.toString()?.trim().orEmpty(),
                text = text,
                createdAtEpochMs = ts
            )
        }

        fun fromJson(json: JSONObject?): PosOrderMessage? {
            if (json == null) return null
            val text = json.optString("text", "").trim()
            if (text.isBlank()) return null
            val role = AppUserRole.entries.firstOrNull {
                it.name.equals(json.optString("senderRole", "").trim(), ignoreCase = true)
            } ?: AppUserRole.NETWORK_OWNER
            val ts = json.optLong("createdAtEpochMs", System.currentTimeMillis())
            val id = json.optString("messageId", "").trim().takeIf { it.isNotBlank() }
                ?: "${ts}_${text.hashCode()}"
            return PosOrderMessage(
                messageId = id,
                senderRole = role,
                senderName = json.optString("senderName", "").trim(),
                text = text,
                createdAtEpochMs = ts
            )
        }
    }
}

/**
 * Structured In-App POS Restock Order (`طلب دفعة كروت جديدة`).
 * Synced under `networks/{networkId}/pos_orders/{orderId}` with full local storage fallback.
 */
@Keep
data class PosRestockOrder(
    val orderId: String,
    val networkId: String = "DEFAULT_ORG",
    val partyId: String,
    val partyName: String,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val items: List<PosRestockOrderItem>,
    val note: String? = null,
    val status: RestockOrderStatus = RestockOrderStatus.PENDING,
    val handledBy: String? = null,
    val updatedAtEpochMs: Long = createdAtEpochMs,
    val assignedAgentId: String? = null,
    val targetRecipientUid: String? = null,
    val senderRole: AppUserRole = AppUserRole.POS_MERCHANT,
    val senderUid: String? = null,
    val senderAgentId: String? = null,
    val targetRole: AppUserRole = if (!assignedAgentId.isNullOrBlank()) AppUserRole.DISTRIBUTOR_AGENT else AppUserRole.NETWORK_OWNER,
    val adminReply: String? = null,
    val adminReplyBy: String? = null,
    val adminReplyAtEpochMs: Long? = null,
    val messages: List<PosOrderMessage> = emptyList()
) {
    fun effectiveMessages(): List<PosOrderMessage> {
        if (messages.isNotEmpty()) {
            return messages.sortedBy { it.createdAtEpochMs }
        }
        val legacyReply = adminReply?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val responderRole = if (isFromAgent || assignedAgentId.isNullOrBlank()) {
            AppUserRole.NETWORK_OWNER
        } else {
            AppUserRole.DISTRIBUTOR_AGENT
        }
        return listOf(
            PosOrderMessage(
                messageId = "legacy_reply_$orderId",
                senderRole = responderRole,
                senderName = adminReplyBy?.takeIf { it.isNotBlank() }
                    ?: handledBy?.takeIf { it.isNotBlank() }
                    ?: responderRole.titleAr,
                text = legacyReply,
                createdAtEpochMs = adminReplyAtEpochMs ?: updatedAtEpochMs
            )
        )
    }

    fun mergeWith(other: PosRestockOrder): PosRestockOrder {
        val mergedMsgMap = LinkedHashMap<String, PosOrderMessage>()
        (effectiveMessages() + other.effectiveMessages()).forEach { msg ->
            mergedMsgMap[msg.messageId] = msg
        }
        val mergedMessages = mergedMsgMap.values.sortedBy { it.createdAtEpochMs }
        val primary = if (other.updatedAtEpochMs >= updatedAtEpochMs) other else this
        val secondary = if (primary === other) this else other
        return primary.copy(
            adminReply = primary.adminReply?.takeIf { it.isNotBlank() } ?: secondary.adminReply,
            adminReplyBy = primary.adminReplyBy?.takeIf { it.isNotBlank() } ?: secondary.adminReplyBy,
            adminReplyAtEpochMs = primary.adminReplyAtEpochMs ?: secondary.adminReplyAtEpochMs,
            messages = if (mergedMessages.isNotEmpty()) mergedMessages else primary.messages
        )
    }
    val estimatedTotal: Long
        get() = items.sumOf { it.lineTotal }

    val totalRequestedCards: Int
        get() = items.sumOf { it.requestedQuantity }

    val isFromAgent: Boolean
        get() = senderRole == AppUserRole.DISTRIBUTOR_AGENT

    fun isSentByAgent(
        currentAgentIds: Set<String> = emptySet(),
        currentUid: String? = null
    ): Boolean {
        if (!isFromAgent) return false
        val normalizedIds = currentAgentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val cleanUid = currentUid?.trim().orEmpty()
        val orderSenderUid = senderUid?.trim().orEmpty()
        val orderSenderAgent = senderAgentId?.trim().orEmpty()
        val matchesSenderUid = cleanUid.isNotBlank() && orderSenderUid.equals(cleanUid, ignoreCase = true)
        val matchesSenderAgent = orderSenderAgent.isNotBlank() && normalizedIds.any { it.equals(orderSenderAgent, ignoreCase = true) }
        val matchesPartyAsAgent = partyId.isNotBlank() && normalizedIds.any { it.equals(partyId.trim(), ignoreCase = true) }
        return matchesSenderUid || matchesSenderAgent || matchesPartyAsAgent
    }

    fun isIncomingToAgent(
        currentAgentIds: Set<String> = emptySet(),
        currentUid: String? = null,
        assignedPartyIds: Set<String> = emptySet()
    ): Boolean {
        if (isFromAgent) return false
        val normalizedIds = currentAgentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val cleanUid = currentUid?.trim().orEmpty()
        val orderAgent = assignedAgentId?.trim().orEmpty()
        val orderTargetUid = targetRecipientUid?.trim().orEmpty()
        val matchesAgent = orderAgent.isNotBlank() && normalizedIds.any { it.equals(orderAgent, ignoreCase = true) }
        val matchesTargetUid = cleanUid.isNotBlank() && orderTargetUid.equals(cleanUid, ignoreCase = true)
        val matchesAssignedParty = partyId.isNotBlank() && assignedPartyIds.contains(partyId)
        return matchesAgent || matchesTargetUid || matchesAssignedParty
    }

    fun isVisibleToRole(
        role: AppUserRole,
        currentAgentIds: Set<String> = emptySet(),
        currentUid: String? = null,
        boundPartyId: String? = null,
        assignedPartyIds: Set<String> = emptySet()
    ): Boolean {
        return when (role) {
            AppUserRole.NETWORK_OWNER -> true
            AppUserRole.DISTRIBUTOR_AGENT -> {
                isIncomingToAgent(currentAgentIds, currentUid, assignedPartyIds) ||
                    isSentByAgent(currentAgentIds, currentUid)
            }
            AppUserRole.POS_MERCHANT -> {
                val cleanParty = boundPartyId?.trim().orEmpty()
                !isFromAgent && cleanParty.isNotBlank() && partyId.trim() == cleanParty
            }
        }
    }

    fun buildWhatsAppReminderMessage(networkName: String = ""): String {
        val itemsSummary = items.joinToString(" + ") { "${it.requestedQuantity} × ${it.packageName}" }
        val notePart = if (!note.isNullOrBlank()) "\nملاحظة: $note" else ""
        val netPart = if (networkName.isNotBlank()) " ($networkName)" else ""
        val senderLabel = if (isFromAgent) "وكيل التوزيع: $partyName" else "نقطة البيع: $partyName"
        return "تذكير بطلب دفعة كروت رقم #$orderId من $senderLabel$netPart\n" +
            "الحالة الحالية: ${status.badgeAr}\n" +
            "الأصناف المطلوبة: $itemsSummary\n" +
            "الإجمالي التقديري: $estimatedTotal ر.ي$notePart"
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "orderId" to orderId,
        "networkId" to networkId,
        "partyId" to partyId,
        "partyName" to partyName,
        "createdAtEpochMs" to createdAtEpochMs,
        "items" to items.map { it.toMap() },
        "note" to (note ?: ""),
        "status" to status.name,
        "handledBy" to (handledBy ?: ""),
        "updatedAtEpochMs" to updatedAtEpochMs,
        "assignedAgentId" to (assignedAgentId ?: ""),
        "targetRecipientUid" to (targetRecipientUid ?: ""),
        "senderRole" to senderRole.name,
        "senderUid" to (senderUid ?: ""),
        "senderAgentId" to (senderAgentId ?: ""),
        "targetRole" to targetRole.name,
        "adminReply" to (adminReply ?: ""),
        "adminReplyBy" to (adminReplyBy ?: ""),
        "adminReplyAtEpochMs" to (adminReplyAtEpochMs ?: -1L),
        "messages" to messages.map { it.toMap() }
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("orderId", orderId)
        put("networkId", networkId)
        put("partyId", partyId)
        put("partyName", partyName)
        put("createdAtEpochMs", createdAtEpochMs)
        val itemsArr = org.json.JSONArray()
        items.forEach { itemsArr.put(it.toJson()) }
        put("items", itemsArr)
        put("note", note ?: "")
        put("status", status.name)
        put("handledBy", handledBy ?: "")
        put("updatedAtEpochMs", updatedAtEpochMs)
        put("assignedAgentId", assignedAgentId ?: "")
        put("targetRecipientUid", targetRecipientUid ?: "")
        put("senderRole", senderRole.name)
        put("senderUid", senderUid ?: "")
        put("senderAgentId", senderAgentId ?: "")
        put("targetRole", targetRole.name)
        put("adminReply", adminReply ?: "")
        put("adminReplyBy", adminReplyBy ?: "")
        put("adminReplyAtEpochMs", adminReplyAtEpochMs ?: -1L)
        val msgArr = org.json.JSONArray()
        messages.forEach { msgArr.put(it.toJson()) }
        put("messages", msgArr)
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(map: Map<String, Any?>?): PosRestockOrder? {
            if (map == null) return null
            val id = map["orderId"]?.toString()?.trim().orEmpty()
            if (id.isBlank()) return null
            val rawItems = map["items"] as? List<Map<String, Any?>> ?: emptyList()
            val parsedItems = rawItems.mapNotNull { PosRestockOrderItem.fromMap(it) }
            val rawMessages = map["messages"] as? List<Map<String, Any?>> ?: emptyList()
            val parsedMessages = rawMessages.mapNotNull { PosOrderMessage.fromMap(it) }
                .sortedBy { it.createdAtEpochMs }
            val created = (map["createdAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
            val parsedAssignedAgent = map["assignedAgentId"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            val parsedSenderRole = AppUserRole.entries.firstOrNull {
                it.name.equals(map["senderRole"]?.toString()?.trim(), ignoreCase = true)
            } ?: AppUserRole.POS_MERCHANT
            val parsedTargetRole = AppUserRole.entries.firstOrNull {
                it.name.equals(map["targetRole"]?.toString()?.trim(), ignoreCase = true)
            } ?: if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT || parsedAssignedAgent.isNullOrBlank()) {
                AppUserRole.NETWORK_OWNER
            } else {
                AppUserRole.DISTRIBUTOR_AGENT
            }
            val replyAtRaw = (map["adminReplyAtEpochMs"] as? Number)?.toLong() ?: -1L
            return PosRestockOrder(
                orderId = id,
                networkId = map["networkId"]?.toString()?.trim().orEmpty().ifBlank { "DEFAULT_ORG" },
                partyId = map["partyId"]?.toString()?.trim().orEmpty(),
                partyName = map["partyName"]?.toString()?.trim().orEmpty().ifBlank {
                    if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT) "وكيل توزيع" else "نقطة بيع"
                },
                createdAtEpochMs = created,
                items = parsedItems,
                note = map["note"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                status = RestockOrderStatus.fromNameOrDefault(map["status"]?.toString()),
                handledBy = map["handledBy"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                updatedAtEpochMs = (map["updatedAtEpochMs"] as? Number)?.toLong() ?: created,
                assignedAgentId = parsedAssignedAgent,
                targetRecipientUid = map["targetRecipientUid"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                senderRole = parsedSenderRole,
                senderUid = map["senderUid"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                senderAgentId = map["senderAgentId"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                targetRole = parsedTargetRole,
                adminReply = map["adminReply"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                adminReplyBy = map["adminReplyBy"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                adminReplyAtEpochMs = replyAtRaw.takeIf { it > 0L },
                messages = parsedMessages
            )
        }

        fun fromJson(json: JSONObject?): PosRestockOrder? {
            if (json == null) return null
            val id = json.optString("orderId", "").trim()
            if (id.isBlank()) return null
            val arr = json.optJSONArray("items")
            val parsedItems = mutableListOf<PosRestockOrderItem>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    PosRestockOrderItem.fromJson(arr.optJSONObject(i))?.let { parsedItems.add(it) }
                }
            }
            val msgArr = json.optJSONArray("messages")
            val parsedMessages = mutableListOf<PosOrderMessage>()
            if (msgArr != null) {
                for (i in 0 until msgArr.length()) {
                    PosOrderMessage.fromJson(msgArr.optJSONObject(i))?.let { parsedMessages.add(it) }
                }
            }
            val created = json.optLong("createdAtEpochMs", System.currentTimeMillis())
            val parsedAssignedAgent = json.optString("assignedAgentId", "").trim().takeIf { it.isNotBlank() }
            val parsedSenderRole = AppUserRole.entries.firstOrNull {
                it.name.equals(json.optString("senderRole", "").trim(), ignoreCase = true)
            } ?: AppUserRole.POS_MERCHANT
            val parsedTargetRole = AppUserRole.entries.firstOrNull {
                it.name.equals(json.optString("targetRole", "").trim(), ignoreCase = true)
            } ?: if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT || parsedAssignedAgent.isNullOrBlank()) {
                AppUserRole.NETWORK_OWNER
            } else {
                AppUserRole.DISTRIBUTOR_AGENT
            }
            val replyAtRaw = json.optLong("adminReplyAtEpochMs", -1L)
            return PosRestockOrder(
                orderId = id,
                networkId = json.optString("networkId", "DEFAULT_ORG").ifBlank { "DEFAULT_ORG" },
                partyId = json.optString("partyId", "").trim(),
                partyName = json.optString("partyName", "").trim().ifBlank {
                    if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT) "وكيل توزيع" else "نقطة بيع"
                },
                createdAtEpochMs = created,
                items = parsedItems,
                note = json.optString("note", "").trim().takeIf { it.isNotBlank() },
                status = RestockOrderStatus.fromNameOrDefault(json.optString("status")),
                handledBy = json.optString("handledBy", "").trim().takeIf { it.isNotBlank() },
                updatedAtEpochMs = json.optLong("updatedAtEpochMs", created),
                assignedAgentId = parsedAssignedAgent,
                targetRecipientUid = json.optString("targetRecipientUid", "").trim().takeIf { it.isNotBlank() },
                senderRole = parsedSenderRole,
                senderUid = json.optString("senderUid", "").trim().takeIf { it.isNotBlank() },
                senderAgentId = json.optString("senderAgentId", "").trim().takeIf { it.isNotBlank() },
                targetRole = parsedTargetRole,
                adminReply = json.optString("adminReply", "").trim().takeIf { it.isNotBlank() },
                adminReplyBy = json.optString("adminReplyBy", "").trim().takeIf { it.isNotBlank() },
                adminReplyAtEpochMs = replyAtRaw.takeIf { it > 0L },
                messages = parsedMessages.sortedBy { it.createdAtEpochMs }
            )
        }
    }
}

/**
 * Phase 3: Support & Complaint Ticket Category (`تصنيف البلاغ أو الشكوى`).
 */
enum class TicketCategory(val labelAr: String) {
    NETWORK_SIGNAL("ضعف أو انقطاع الشبكة"),
    VOUCHER_ISSUE("مشكلة في كرت"),
    BILLING_INQUIRY("مراجعة مالية"),
    OTHER("أخرى");

    companion object {
        fun fromNameOrDefault(name: String?): TicketCategory {
            if (name.isNullOrBlank()) return OTHER
            return entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: OTHER
        }
    }
}

/**
 * Phase 3: Support & Complaint Ticket Status (`حالة البلاغ`).
 */
enum class TicketStatus(
    val labelAr: String,
    val badgeAr: String
) {
    OPEN(labelAr = "مفتوح", badgeAr = "🔴 مفتوح"),
    IN_PROGRESS(labelAr = "قيد المعالجة", badgeAr = "⏳ قيد المعالجة"),
    RESOLVED(labelAr = "تم الحل", badgeAr = "✅ تم الحل");

    companion object {
        fun fromNameOrDefault(name: String?): TicketStatus {
            if (name.isNullOrBlank()) return OPEN
            return entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: OPEN
        }
    }
}

/**
 * Direct Support & Complaint Ticket (`بلاغ أو شكوى من نقطة البيع أو وكيل التوزيع`).
 * Synced under `networks/{networkId}/pos_tickets/{ticketId}` with full local storage fallback.
 */
data class PosSupportTicket(
    val ticketId: String,
    val networkId: String = "DEFAULT_ORG",
    val partyId: String,
    val partyName: String,
    val category: TicketCategory = TicketCategory.OTHER,
    val voucherCode: String? = null,
    val message: String,
    val status: TicketStatus = TicketStatus.OPEN,
    val adminReply: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val resolvedAtEpochMs: Long? = null,
    val assignedAgentId: String? = null,
    val targetRecipientUid: String? = null,
    val senderRole: AppUserRole = AppUserRole.POS_MERCHANT,
    val senderUid: String? = null,
    val senderAgentId: String? = null,
    val targetRole: AppUserRole = if (!assignedAgentId.isNullOrBlank()) AppUserRole.DISTRIBUTOR_AGENT else AppUserRole.NETWORK_OWNER
) {
    val isFromAgent: Boolean
        get() = senderRole == AppUserRole.DISTRIBUTOR_AGENT

    fun isSentByAgent(
        currentAgentIds: Set<String> = emptySet(),
        currentUid: String? = null
    ): Boolean {
        if (!isFromAgent) return false
        val normalizedIds = currentAgentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val cleanUid = currentUid?.trim().orEmpty()
        val ticketSenderUid = senderUid?.trim().orEmpty()
        val ticketSenderAgent = senderAgentId?.trim().orEmpty()
        val matchesSenderUid = cleanUid.isNotBlank() && ticketSenderUid.equals(cleanUid, ignoreCase = true)
        val matchesSenderAgent = ticketSenderAgent.isNotBlank() && normalizedIds.any { it.equals(ticketSenderAgent, ignoreCase = true) }
        val matchesPartyAsAgent = partyId.isNotBlank() && normalizedIds.any { it.equals(partyId.trim(), ignoreCase = true) }
        return matchesSenderUid || matchesSenderAgent || matchesPartyAsAgent
    }

    fun isIncomingToAgent(
        currentAgentIds: Set<String> = emptySet(),
        currentUid: String? = null,
        assignedPartyIds: Set<String> = emptySet()
    ): Boolean {
        if (isFromAgent) return false
        val normalizedIds = currentAgentIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val cleanUid = currentUid?.trim().orEmpty()
        val ticketAgent = assignedAgentId?.trim().orEmpty()
        val ticketTargetUid = targetRecipientUid?.trim().orEmpty()
        val matchesAgent = ticketAgent.isNotBlank() && normalizedIds.any { it.equals(ticketAgent, ignoreCase = true) }
        val matchesTargetUid = cleanUid.isNotBlank() && ticketTargetUid.equals(cleanUid, ignoreCase = true)
        val matchesAssignedParty = partyId.isNotBlank() && assignedPartyIds.contains(partyId)
        return matchesAgent || matchesTargetUid || matchesAssignedParty
    }

    fun isVisibleToRole(
        role: AppUserRole,
        currentAgentIds: Set<String> = emptySet(),
        currentUid: String? = null,
        boundPartyId: String? = null,
        assignedPartyIds: Set<String> = emptySet()
    ): Boolean {
        return when (role) {
            AppUserRole.NETWORK_OWNER -> true
            AppUserRole.DISTRIBUTOR_AGENT -> {
                isIncomingToAgent(currentAgentIds, currentUid, assignedPartyIds) ||
                    isSentByAgent(currentAgentIds, currentUid)
            }
            AppUserRole.POS_MERCHANT -> {
                val cleanParty = boundPartyId?.trim().orEmpty()
                !isFromAgent && cleanParty.isNotBlank() && partyId.trim() == cleanParty
            }
        }
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "ticketId" to ticketId,
        "networkId" to networkId,
        "partyId" to partyId,
        "partyName" to partyName,
        "category" to category.name,
        "voucherCode" to (voucherCode ?: ""),
        "message" to message,
        "status" to status.name,
        "adminReply" to (adminReply ?: ""),
        "createdAtEpochMs" to createdAtEpochMs,
        "resolvedAtEpochMs" to (resolvedAtEpochMs ?: -1L),
        "assignedAgentId" to (assignedAgentId ?: ""),
        "targetRecipientUid" to (targetRecipientUid ?: ""),
        "senderRole" to senderRole.name,
        "senderUid" to (senderUid ?: ""),
        "senderAgentId" to (senderAgentId ?: ""),
        "targetRole" to targetRole.name
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("ticketId", ticketId)
        put("networkId", networkId)
        put("partyId", partyId)
        put("partyName", partyName)
        put("category", category.name)
        put("voucherCode", voucherCode ?: "")
        put("message", message)
        put("status", status.name)
        put("adminReply", adminReply ?: "")
        put("createdAtEpochMs", createdAtEpochMs)
        put("resolvedAtEpochMs", resolvedAtEpochMs ?: -1L)
        put("assignedAgentId", assignedAgentId ?: "")
        put("targetRecipientUid", targetRecipientUid ?: "")
        put("senderRole", senderRole.name)
        put("senderUid", senderUid ?: "")
        put("senderAgentId", senderAgentId ?: "")
        put("targetRole", targetRole.name)
    }

    companion object {
        fun fromMap(map: Map<String, Any?>?): PosSupportTicket? {
            if (map == null) return null
            val id = map["ticketId"]?.toString()?.trim().orEmpty()
            if (id.isBlank()) return null
            val resolvedRaw = (map["resolvedAtEpochMs"] as? Number)?.toLong() ?: -1L
            val parsedAssignedAgent = map["assignedAgentId"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            val parsedSenderRole = AppUserRole.entries.firstOrNull {
                it.name.equals(map["senderRole"]?.toString()?.trim(), ignoreCase = true)
            } ?: AppUserRole.POS_MERCHANT
            val parsedTargetRole = AppUserRole.entries.firstOrNull {
                it.name.equals(map["targetRole"]?.toString()?.trim(), ignoreCase = true)
            } ?: if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT || parsedAssignedAgent.isNullOrBlank()) {
                AppUserRole.NETWORK_OWNER
            } else {
                AppUserRole.DISTRIBUTOR_AGENT
            }
            return PosSupportTicket(
                ticketId = id,
                networkId = map["networkId"]?.toString()?.trim().orEmpty().ifBlank { "DEFAULT_ORG" },
                partyId = map["partyId"]?.toString()?.trim().orEmpty(),
                partyName = map["partyName"]?.toString()?.trim().orEmpty().ifBlank {
                    if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT) "وكيل توزيع" else "نقطة بيع"
                },
                category = TicketCategory.fromNameOrDefault(map["category"]?.toString()),
                voucherCode = map["voucherCode"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                message = map["message"]?.toString()?.trim().orEmpty(),
                status = TicketStatus.fromNameOrDefault(map["status"]?.toString()),
                adminReply = map["adminReply"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                createdAtEpochMs = (map["createdAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                resolvedAtEpochMs = resolvedRaw.takeIf { it > 0L },
                assignedAgentId = parsedAssignedAgent,
                targetRecipientUid = map["targetRecipientUid"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                senderRole = parsedSenderRole,
                senderUid = map["senderUid"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                senderAgentId = map["senderAgentId"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                targetRole = parsedTargetRole
            )
        }

        fun fromJson(json: JSONObject?): PosSupportTicket? {
            if (json == null) return null
            val id = json.optString("ticketId", "").trim()
            if (id.isBlank()) return null
            val resolvedRaw = json.optLong("resolvedAtEpochMs", -1L)
            val parsedAssignedAgent = json.optString("assignedAgentId", "").trim().takeIf { it.isNotBlank() }
            val parsedSenderRole = AppUserRole.entries.firstOrNull {
                it.name.equals(json.optString("senderRole", "").trim(), ignoreCase = true)
            } ?: AppUserRole.POS_MERCHANT
            val parsedTargetRole = AppUserRole.entries.firstOrNull {
                it.name.equals(json.optString("targetRole", "").trim(), ignoreCase = true)
            } ?: if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT || parsedAssignedAgent.isNullOrBlank()) {
                AppUserRole.NETWORK_OWNER
            } else {
                AppUserRole.DISTRIBUTOR_AGENT
            }
            return PosSupportTicket(
                ticketId = id,
                networkId = json.optString("networkId", "DEFAULT_ORG").ifBlank { "DEFAULT_ORG" },
                partyId = json.optString("partyId", "").trim(),
                partyName = json.optString("partyName", "").trim().ifBlank {
                    if (parsedSenderRole == AppUserRole.DISTRIBUTOR_AGENT) "وكيل توزيع" else "نقطة بيع"
                },
                category = TicketCategory.fromNameOrDefault(json.optString("category")),
                voucherCode = json.optString("voucherCode", "").trim().takeIf { it.isNotBlank() },
                message = json.optString("message", "").trim(),
                status = TicketStatus.fromNameOrDefault(json.optString("status")),
                adminReply = json.optString("adminReply", "").trim().takeIf { it.isNotBlank() },
                createdAtEpochMs = json.optLong("createdAtEpochMs", System.currentTimeMillis()),
                resolvedAtEpochMs = resolvedRaw.takeIf { it > 0L },
                assignedAgentId = parsedAssignedAgent,
                targetRecipientUid = json.optString("targetRecipientUid", "").trim().takeIf { it.isNotBlank() },
                senderRole = parsedSenderRole,
                senderUid = json.optString("senderUid", "").trim().takeIf { it.isNotBlank() },
                senderAgentId = json.optString("senderAgentId", "").trim().takeIf { it.isNotBlank() },
                targetRole = parsedTargetRole
            )
        }
    }
}

/**
 * Cloud Identity Binding stored in Firestore under `users_by_email/{sanitizedEmail}`.
 * Links a user's verified email address to their active SaaS role (`NETWORK_OWNER`, `DISTRIBUTOR_AGENT`, or `POS_MERCHANT`),
 * `networkId`, and bound invite/transparency code (`AGT-XXXX` or `POS-XXXXXX`) for automatic new-device recovery.
 */
data class CloudUserIdentityBinding(
    val email: String,
    val role: AppUserRole,
    val networkId: String = "DEFAULT_ORG",
    val networkName: String = "",
    val agentCode: String? = null,
    val posCode: String? = null,
    val partyId: String? = null,
    val partyName: String? = null,
    val agentId: String? = null,
    val agentName: String? = null,
    val permissions: AgentPermissions = AgentPermissions(),
    val displayName: String = "",
    val uid: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val isActive: Boolean = true
) {
    val sanitizedEmail: String
        get() = sanitizeEmailKey(email)

    val boundCode: String?
        get() = agentCode?.takeIf { it.isNotBlank() } ?: posCode?.takeIf { it.isNotBlank() }

    fun toMap(): Map<String, Any?> = mapOf(
        "email" to email.trim().lowercase(),
        "sanitizedEmail" to sanitizedEmail,
        "role" to role.name,
        "networkId" to networkId.ifBlank { "DEFAULT_ORG" },
        "networkName" to networkName,
        "agentCode" to (agentCode ?: ""),
        "posCode" to (posCode ?: ""),
        "partyId" to (partyId ?: ""),
        "partyName" to (partyName ?: ""),
        "agentId" to (agentId ?: ""),
        "agentName" to (agentName ?: ""),
        "permissions" to permissions.toMap(),
        "displayName" to displayName,
        "uid" to uid,
        "updatedAt" to updatedAt,
        "isActive" to isActive
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("email", email.trim().lowercase())
        put("sanitizedEmail", sanitizedEmail)
        put("role", role.name)
        put("networkId", networkId.ifBlank { "DEFAULT_ORG" })
        put("networkName", networkName)
        put("agentCode", agentCode ?: "")
        put("posCode", posCode ?: "")
        put("partyId", partyId ?: "")
        put("partyName", partyName ?: "")
        put("agentId", agentId ?: "")
        put("agentName", agentName ?: "")
        put("permissions", permissions.toJson())
        put("displayName", displayName)
        put("uid", uid)
        put("updatedAt", updatedAt)
        put("isActive", isActive)
    }

    companion object {
        fun sanitizeEmailKey(email: String): String {
            return email.trim().lowercase()
                .replace("@", "_at_")
                .replace(".", "_")
                .replace(Regex("[^a-z0-9_\\-]"), "_")
                .trim('_')
        }

        @Suppress("UNCHECKED_CAST")
        fun fromMap(map: Map<String, Any?>?): CloudUserIdentityBinding? {
            if (map == null) return null
            val rawEmail = map["email"]?.toString()?.trim()?.lowercase().orEmpty()
            if (rawEmail.isBlank()) return null
            val role = AppUserRole.fromNameOrDefault(map["role"]?.toString())
            val permsMap = map["permissions"] as? Map<String, Any?>
            val defaultPerms = when (role) {
                AppUserRole.NETWORK_OWNER -> AgentPermissions.FULL_OWNER
                AppUserRole.DISTRIBUTOR_AGENT -> AgentPermissions()
                AppUserRole.POS_MERCHANT -> AgentPermissions.READ_ONLY_NONE
            }
            return CloudUserIdentityBinding(
                email = rawEmail,
                role = role,
                networkId = map["networkId"]?.toString()?.trim().orEmpty().ifBlank { "DEFAULT_ORG" },
                networkName = map["networkName"]?.toString()?.trim().orEmpty(),
                agentCode = map["agentCode"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                posCode = map["posCode"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                partyId = map["partyId"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                partyName = map["partyName"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                agentId = map["agentId"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                agentName = map["agentName"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                permissions = if (permsMap != null) AgentPermissions.fromMap(permsMap) else defaultPerms,
                displayName = map["displayName"]?.toString()?.trim().orEmpty().ifBlank { rawEmail.substringBefore("@") },
                uid = map["uid"]?.toString()?.trim().orEmpty().ifBlank { sanitizeEmailKey(rawEmail) },
                updatedAt = (map["updatedAt"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                isActive = (map["isActive"] as? Boolean) ?: true
            )
        }

        fun fromJson(json: JSONObject?): CloudUserIdentityBinding? {
            if (json == null) return null
            val rawEmail = json.optString("email", "").trim().lowercase()
            if (rawEmail.isBlank()) return null
            val role = AppUserRole.fromNameOrDefault(json.optString("role"))
            val permsJson = json.optJSONObject("permissions")
            val defaultPerms = when (role) {
                AppUserRole.NETWORK_OWNER -> AgentPermissions.FULL_OWNER
                AppUserRole.DISTRIBUTOR_AGENT -> AgentPermissions()
                AppUserRole.POS_MERCHANT -> AgentPermissions.READ_ONLY_NONE
            }
            return CloudUserIdentityBinding(
                email = rawEmail,
                role = role,
                networkId = json.optString("networkId", "DEFAULT_ORG").ifBlank { "DEFAULT_ORG" },
                networkName = json.optString("networkName", "").trim(),
                agentCode = json.optString("agentCode", "").trim().takeIf { it.isNotBlank() },
                posCode = json.optString("posCode", "").trim().takeIf { it.isNotBlank() },
                partyId = json.optString("partyId", "").trim().takeIf { it.isNotBlank() },
                partyName = json.optString("partyName", "").trim().takeIf { it.isNotBlank() },
                agentId = json.optString("agentId", "").trim().takeIf { it.isNotBlank() },
                agentName = json.optString("agentName", "").trim().takeIf { it.isNotBlank() },
                permissions = if (permsJson != null) AgentPermissions.fromJson(permsJson) else defaultPerms,
                displayName = json.optString("displayName", "").trim().ifBlank { rawEmail.substringBefore("@") },
                uid = json.optString("uid", "").trim().ifBlank { sanitizeEmailKey(rawEmail) },
                updatedAt = json.optLong("updatedAt", System.currentTimeMillis()),
                isActive = json.optBoolean("isActive", true)
            )
        }
    }
}

/**
 * Outcome of checking/binding a user's email during Splash Role Gateway onboarding or new-device recovery.
 */
sealed class EmailIdentityResolution {
    data class RestoredFromCloud(
        val session: UserSession,
        val binding: CloudUserIdentityBinding
    ) : EmailIdentityResolution()

    data class NewOwnerSessionCreated(
        val session: UserSession,
        val binding: CloudUserIdentityBinding
    ) : EmailIdentityResolution()

    data class NewPosSessionCreated(
        val session: UserSession
    ) : EmailIdentityResolution()

    data class RequiresRoleCode(
        val email: String,
        val role: AppUserRole
    ) : EmailIdentityResolution()
}

/**
 * Multi-Network POS Portal Link (`users/{uid}/linked_pos_networks/{networkId}`).
 * Enables a POS merchant / grocery owner to sign in once with Google and link one or more
 * ISP/distributor networks via their `POS-XXXXXX` transparency codes.
 */
data class LinkedPosNetwork(
    val networkId: String,
    val networkName: String,
    val partyId: String,
    val partyName: String,
    val accessCode: String,
    val boundAtEpochMs: Long = System.currentTimeMillis(),
    val isActive: Boolean = true,
    val ownerUid: String = "",
    val assignedAgentId: String? = null,
    val assignedAgentUid: String? = null
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "networkId" to networkId,
        "networkName" to networkName,
        "partyId" to partyId,
        "partyName" to partyName,
        "accessCode" to accessCode,
        "boundAtEpochMs" to boundAtEpochMs,
        "isActive" to isActive,
        "ownerUid" to ownerUid,
        "assignedAgentId" to (assignedAgentId ?: ""),
        "assignedAgentUid" to (assignedAgentUid ?: "")
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("networkId", networkId)
        put("networkName", networkName)
        put("partyId", partyId)
        put("partyName", partyName)
        put("accessCode", accessCode)
        put("boundAtEpochMs", boundAtEpochMs)
        put("isActive", isActive)
        put("ownerUid", ownerUid)
        put("assignedAgentId", assignedAgentId ?: "")
        put("assignedAgentUid", assignedAgentUid ?: "")
    }

    companion object {
        fun fromMap(map: Map<String, Any?>?): LinkedPosNetwork? {
            if (map == null) return null
            val networkId = map["networkId"]?.toString()?.trim().orEmpty()
            val partyId = map["partyId"]?.toString()?.trim().orEmpty()
            val accessCode = AccessCodeEntry.normalizePosCodeInput(map["accessCode"]?.toString().orEmpty())
            if (networkId.isBlank() || partyId.isBlank() || accessCode.isBlank()) return null
            return LinkedPosNetwork(
                networkId = networkId,
                networkName = map["networkName"]?.toString()?.trim().orEmpty().ifBlank { "شبكة $networkId" },
                partyId = partyId,
                partyName = map["partyName"]?.toString()?.trim().orEmpty().ifBlank { "نقطة بيع" },
                accessCode = accessCode,
                boundAtEpochMs = (map["boundAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
                isActive = (map["isActive"] as? Boolean) ?: true,
                ownerUid = map["ownerUid"]?.toString()?.trim().orEmpty(),
                assignedAgentId = map["assignedAgentId"]?.toString()?.trim()?.takeIf { it.isNotBlank() },
                assignedAgentUid = map["assignedAgentUid"]?.toString()?.trim()?.takeIf { it.isNotBlank() }
            )
        }

        fun fromJson(json: JSONObject?): LinkedPosNetwork? {
            if (json == null) return null
            val networkId = json.optString("networkId", "").trim()
            val partyId = json.optString("partyId", "").trim()
            val accessCode = AccessCodeEntry.normalizePosCodeInput(json.optString("accessCode", ""))
            if (networkId.isBlank() || partyId.isBlank() || accessCode.isBlank()) return null
            return LinkedPosNetwork(
                networkId = networkId,
                networkName = json.optString("networkName", "").trim().ifBlank { "شبكة $networkId" },
                partyId = partyId,
                partyName = json.optString("partyName", "").trim().ifBlank { "نقطة بيع" },
                accessCode = accessCode,
                boundAtEpochMs = json.optLong("boundAtEpochMs", System.currentTimeMillis()),
                isActive = json.optBoolean("isActive", true),
                ownerUid = json.optString("ownerUid", "").trim(),
                assignedAgentId = json.optString("assignedAgentId", "").trim().takeIf { it.isNotBlank() },
                assignedAgentUid = json.optString("assignedAgentUid", "").trim().takeIf { it.isNotBlank() }
            )
        }
    }
}

@Keep
data class PosPortalDocumentItemDto(
    val description: String,
    val quantity: Int,
    val unitPriceMinor: Long,
    val totalMinor: Long
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "description" to description,
        "quantity" to quantity,
        "unitPriceMinor" to unitPriceMinor,
        "totalMinor" to totalMinor
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("description", description)
        put("quantity", quantity)
        put("unitPriceMinor", unitPriceMinor)
        put("totalMinor", totalMinor)
    }

    companion object {
        fun fromMap(map: Map<String, Any?>?): PosPortalDocumentItemDto? {
            if (map == null) return null
            val desc = map["description"]?.toString()?.trim().orEmpty()
            val qty = (map["quantity"] as? Number)?.toInt() ?: 0
            val unitPrice = (map["unitPriceMinor"] as? Number)?.toLong() ?: 0L
            val total = (map["totalMinor"] as? Number)?.toLong() ?: (qty.toLong() * unitPrice)
            if (desc.isBlank() && qty <= 0 && total <= 0L) return null
            return PosPortalDocumentItemDto(
                description = desc.ifBlank { "كروت إنترنت" },
                quantity = qty,
                unitPriceMinor = unitPrice,
                totalMinor = total
            )
        }

        fun fromJson(json: JSONObject?): PosPortalDocumentItemDto? {
            if (json == null) return null
            val desc = json.optString("description", "").trim()
            val qty = json.optInt("quantity", 0)
            val unitPrice = json.optLong("unitPriceMinor", 0L)
            val total = json.optLong("totalMinor", qty.toLong() * unitPrice)
            if (desc.isBlank() && qty <= 0 && total <= 0L) return null
            return PosPortalDocumentItemDto(
                description = desc.ifBlank { "كروت إنترنت" },
                quantity = qty,
                unitPriceMinor = unitPrice,
                totalMinor = total
            )
        }
    }
}

@Keep
data class PosPortalDocumentDto(
    val docId: String,
    val docType: String,
    val docNumber: Long,
    val docDateEpochDay: Long,
    val currency: String,
    val totalOrigMinor: Long,
    val totalBaseMinor: Long,
    val status: String,
    val memo: String = "",
    val exchangeRateMicros: Long = 1_000_000L,
    val items: List<PosPortalDocumentItemDto> = emptyList(),
    val settledBaseMinor: Long = 0L,
    val treasuryName: String = "",
    val allocationNote: String = ""
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "docId" to docId,
        "docType" to docType,
        "docNumber" to docNumber,
        "docDateEpochDay" to docDateEpochDay,
        "currency" to currency,
        "totalOrigMinor" to totalOrigMinor,
        "totalBaseMinor" to totalBaseMinor,
        "status" to status,
        "memo" to memo,
        "exchangeRateMicros" to exchangeRateMicros,
        "items" to items.map { it.toMap() },
        "settledBaseMinor" to settledBaseMinor,
        "treasuryName" to treasuryName,
        "allocationNote" to allocationNote
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(map: Map<String, Any?>?): PosPortalDocumentDto? {
            if (map == null) return null
            val docId = map["docId"]?.toString()?.trim().orEmpty()
            if (docId.isBlank()) return null
            val rawItems = map["items"] as? List<Map<String, Any?>> ?: emptyList()
            val parsedItems = rawItems.mapNotNull { PosPortalDocumentItemDto.fromMap(it) }
            return PosPortalDocumentDto(
                docId = docId,
                docType = map["docType"]?.toString()?.trim().orEmpty(),
                docNumber = (map["docNumber"] as? Number)?.toLong() ?: 0L,
                docDateEpochDay = (map["docDateEpochDay"] as? Number)?.toLong() ?: 0L,
                currency = map["currency"]?.toString()?.trim().orEmpty().ifBlank { "YER" },
                totalOrigMinor = (map["totalOrigMinor"] as? Number)?.toLong() ?: 0L,
                totalBaseMinor = (map["totalBaseMinor"] as? Number)?.toLong() ?: 0L,
                status = map["status"]?.toString()?.trim().orEmpty().ifBlank { "POSTED" },
                memo = map["memo"]?.toString()?.trim().orEmpty(),
                exchangeRateMicros = (map["exchangeRateMicros"] as? Number)?.toLong()?.takeIf { it > 0L } ?: 1_000_000L,
                items = parsedItems,
                settledBaseMinor = (map["settledBaseMinor"] as? Number)?.toLong() ?: 0L,
                treasuryName = map["treasuryName"]?.toString()?.trim().orEmpty(),
                allocationNote = map["allocationNote"]?.toString()?.trim().orEmpty()
            )
        }
    }
}

data class PosPortalPackageDto(
    val id: String,
    val name: String,
    val priceMinor: Long,
    val currencyCode: String = "YER",
    val validityHours: Int = 0
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "priceMinor" to priceMinor,
        "currencyCode" to currencyCode,
        "validityHours" to validityHours
    )

    companion object {
        fun fromMap(map: Map<String, Any?>?): PosPortalPackageDto? {
            if (map == null) return null
            val id = map["id"]?.toString()?.trim().orEmpty()
            val name = map["name"]?.toString()?.trim().orEmpty()
            if (id.isBlank() || name.isBlank()) return null
            return PosPortalPackageDto(
                id = id,
                name = name,
                priceMinor = (map["priceMinor"] as? Number)?.toLong() ?: 0L,
                currencyCode = map["currencyCode"]?.toString()?.trim().orEmpty().ifBlank { "YER" },
                validityHours = (map["validityHours"] as? Number)?.toInt() ?: 0
            )
        }
    }
}

data class PosPortalStatementLineDto(
    val entryId: String,
    val docId: String,
    val entryDateEpochDay: Long,
    val docType: String,
    val docNumber: Long,
    val memo: String,
    val baseDebitMinor: Long,
    val baseCreditMinor: Long,
    val origMinor: Long,
    val currency: String,
    val runningBalanceMinor: Long
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "entryId" to entryId,
        "docId" to docId,
        "entryDateEpochDay" to entryDateEpochDay,
        "docType" to docType,
        "docNumber" to docNumber,
        "memo" to memo,
        "baseDebitMinor" to baseDebitMinor,
        "baseCreditMinor" to baseCreditMinor,
        "origMinor" to origMinor,
        "currency" to currency,
        "runningBalanceMinor" to runningBalanceMinor
    )

    fun toStatementItem(): com.example.domain.usecase.StatementItem =
        com.example.domain.usecase.StatementItem(
            entryId = entryId,
            docId = docId,
            entryDateEpochDay = entryDateEpochDay,
            docType = docType,
            docNumber = docNumber,
            memo = memo,
            baseDebitMinor = baseDebitMinor,
            baseCreditMinor = baseCreditMinor,
            origMinor = origMinor,
            currency = currency,
            runningBalanceMinor = runningBalanceMinor
        )

    companion object {
        fun fromMap(map: Map<String, Any?>?): PosPortalStatementLineDto? {
            if (map == null) return null
            val entryId = map["entryId"]?.toString()?.trim().orEmpty()
            val docId = map["docId"]?.toString()?.trim().orEmpty()
            if (entryId.isBlank() && docId.isBlank()) return null
            return PosPortalStatementLineDto(
                entryId = entryId.ifBlank { docId },
                docId = docId,
                entryDateEpochDay = (map["entryDateEpochDay"] as? Number)?.toLong() ?: 0L,
                docType = map["docType"]?.toString()?.trim().orEmpty(),
                docNumber = (map["docNumber"] as? Number)?.toLong() ?: 0L,
                memo = map["memo"]?.toString()?.trim().orEmpty(),
                baseDebitMinor = (map["baseDebitMinor"] as? Number)?.toLong() ?: 0L,
                baseCreditMinor = (map["baseCreditMinor"] as? Number)?.toLong() ?: 0L,
                origMinor = (map["origMinor"] as? Number)?.toLong() ?: 0L,
                currency = map["currency"]?.toString()?.trim().orEmpty().ifBlank { "YER" },
                runningBalanceMinor = (map["runningBalanceMinor"] as? Number)?.toLong() ?: 0L
            )
        }
    }
}

/**
 * One archived historical page (`portal_snapshot/archive_p{pageNumber}`) for a POS party
 * whose ledger exceeds the active window size.
 */
data class PosPortalArchivePage(
    val pageNumber: Int,
    val networkId: String,
    val partyId: String,
    val ownerUid: String = "",
    val publishedByRole: String = AppUserRole.NETWORK_OWNER.name,
    val openingBalanceMinor: Long = 0L,
    val statementLines: List<PosPortalStatementLineDto> = emptyList(),
    val documents: List<PosPortalDocumentDto> = emptyList(),
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "pageNumber" to pageNumber,
        "networkId" to networkId,
        "partyId" to partyId,
        "ownerUid" to ownerUid,
        "publishedByRole" to publishedByRole,
        "openingBalanceMinor" to openingBalanceMinor,
        "statementLines" to statementLines.map { it.toMap() },
        "documents" to documents.map { it.toMap() },
        "updatedAtEpochMs" to updatedAtEpochMs
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(map: Map<String, Any?>?): PosPortalArchivePage? {
            if (map == null) return null
            val pageNumber = (map["pageNumber"] as? Number)?.toInt() ?: return null
            val networkId = map["networkId"]?.toString()?.trim().orEmpty()
            val partyId = map["partyId"]?.toString()?.trim().orEmpty()
            if (pageNumber <= 0 || networkId.isBlank() || partyId.isBlank()) return null
            val rawLines = map["statementLines"] as? List<Map<String, Any?>> ?: emptyList()
            val rawDocs = map["documents"] as? List<Map<String, Any?>> ?: emptyList()
            return PosPortalArchivePage(
                pageNumber = pageNumber,
                networkId = networkId,
                partyId = partyId,
                ownerUid = map["ownerUid"]?.toString()?.trim().orEmpty(),
                publishedByRole = map["publishedByRole"]?.toString()?.trim().orEmpty()
                    .ifBlank { AppUserRole.NETWORK_OWNER.name },
                openingBalanceMinor = (map["openingBalanceMinor"] as? Number)?.toLong() ?: 0L,
                statementLines = rawLines.mapNotNull { PosPortalStatementLineDto.fromMap(it) },
                documents = rawDocs.mapNotNull { PosPortalDocumentDto.fromMap(it) },
                updatedAtEpochMs = (map["updatedAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
            )
        }
    }
}

/**
 * Read-only financial transparency snapshot published by Network Owner / authorized Agent
 * at `networks/{networkId}/parties/{partyId}/portal_snapshot/latest` so standalone POS phones
 * can display real balances, statement lines, documents, and packages without requiring a full backup restore.
 *
 * Supports:
 * - Brought-forward [openingBalanceMinor] for exact accounting continuity.
 * - Paginated historical archive (`archive_p1..archive_pN`) via [archivePageCount] & [mergeArchivePage].
 * - Full JSON serialization (`toJson`/`fromJson`) for local Offline Cache on POS devices.
 * - [publishedByRole] guard to prevent an Agent's partial local DB from overwriting Owner's full history.
 */
data class PosPortalSnapshot(
    val networkId: String,
    val networkName: String,
    val partyId: String,
    val partyName: String,
    val ownerUid: String = "",
    val openingBalanceMinor: Long = 0L,
    val closingBalanceMinor: Long = 0L,
    val totalDebitMinor: Long = 0L,
    val totalCreditMinor: Long = 0L,
    val statementLines: List<PosPortalStatementLineDto> = emptyList(),
    val documents: List<PosPortalDocumentDto> = emptyList(),
    val packages: List<PosPortalPackageDto> = emptyList(),
    val totalStatementLinesCount: Int = statementLines.size,
    val totalDocumentsCount: Int = documents.size,
    val archivePageCount: Int = 0,
    val loadedArchivePages: Int = 0,
    val publishedByRole: String = AppUserRole.NETWORK_OWNER.name,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    val hasMoreArchivePages: Boolean
        get() = archivePageCount > loadedArchivePages

    val remainingArchivePages: Int
        get() = (archivePageCount - loadedArchivePages).coerceAtLeast(0)

    fun toMap(): Map<String, Any?> = mapOf(
        "networkId" to networkId,
        "networkName" to networkName,
        "partyId" to partyId,
        "partyName" to partyName,
        "ownerUid" to ownerUid,
        "openingBalanceMinor" to openingBalanceMinor,
        "closingBalanceMinor" to closingBalanceMinor,
        "totalDebitMinor" to totalDebitMinor,
        "totalCreditMinor" to totalCreditMinor,
        "statementLines" to statementLines.map { it.toMap() },
        "documents" to documents.map { it.toMap() },
        "packages" to packages.map { it.toMap() },
        "totalStatementLinesCount" to totalStatementLinesCount,
        "totalDocumentsCount" to totalDocumentsCount,
        "archivePageCount" to archivePageCount,
        "publishedByRole" to publishedByRole,
        "updatedAtEpochMs" to updatedAtEpochMs
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("networkId", networkId)
        put("networkName", networkName)
        put("partyId", partyId)
        put("partyName", partyName)
        put("ownerUid", ownerUid)
        put("openingBalanceMinor", openingBalanceMinor)
        put("closingBalanceMinor", closingBalanceMinor)
        put("totalDebitMinor", totalDebitMinor)
        put("totalCreditMinor", totalCreditMinor)
        put("totalStatementLinesCount", totalStatementLinesCount)
        put("totalDocumentsCount", totalDocumentsCount)
        put("archivePageCount", archivePageCount)
        put("loadedArchivePages", loadedArchivePages)
        put("publishedByRole", publishedByRole)
        put("updatedAtEpochMs", updatedAtEpochMs)
        put("statementLines", org.json.JSONArray().apply {
            statementLines.forEach { line ->
                put(JSONObject().apply {
                    put("entryId", line.entryId)
                    put("docId", line.docId)
                    put("entryDateEpochDay", line.entryDateEpochDay)
                    put("docType", line.docType)
                    put("docNumber", line.docNumber)
                    put("memo", line.memo)
                    put("baseDebitMinor", line.baseDebitMinor)
                    put("baseCreditMinor", line.baseCreditMinor)
                    put("origMinor", line.origMinor)
                    put("currency", line.currency)
                    put("runningBalanceMinor", line.runningBalanceMinor)
                })
            }
        })
        put("documents", org.json.JSONArray().apply {
            documents.forEach { doc ->
                put(JSONObject().apply {
                    put("docId", doc.docId)
                    put("docType", doc.docType)
                    put("docNumber", doc.docNumber)
                    put("docDateEpochDay", doc.docDateEpochDay)
                    put("currency", doc.currency)
                    put("totalOrigMinor", doc.totalOrigMinor)
                    put("totalBaseMinor", doc.totalBaseMinor)
                    put("status", doc.status)
                    put("memo", doc.memo)
                    put("exchangeRateMicros", doc.exchangeRateMicros)
                    put("settledBaseMinor", doc.settledBaseMinor)
                    put("treasuryName", doc.treasuryName)
                    put("allocationNote", doc.allocationNote)
                    put("items", org.json.JSONArray().apply {
                        doc.items.forEach { item -> put(item.toJson()) }
                    })
                })
            }
        })
        put("packages", org.json.JSONArray().apply {
            packages.forEach { pkg ->
                put(JSONObject().apply {
                    put("id", pkg.id)
                    put("name", pkg.name)
                    put("priceMinor", pkg.priceMinor)
                    put("currencyCode", pkg.currencyCode)
                    put("validityHours", pkg.validityHours)
                })
            }
        })
    }

    /**
     * Merges an older [PosPortalArchivePage] into this snapshot, preserving deduplicated
     * chronological order for statement lines and newest-first order for documents.
     */
    fun mergeArchivePage(page: PosPortalArchivePage): PosPortalSnapshot {
        val mergedLinesMap = LinkedHashMap<String, PosPortalStatementLineDto>()
        page.statementLines.forEach { mergedLinesMap[it.entryId] = it }
        statementLines.forEach { mergedLinesMap[it.entryId] = it }
        val mergedLines = mergedLinesMap.values.sortedWith(
            compareBy<PosPortalStatementLineDto> { it.entryDateEpochDay }.thenBy { it.docNumber }
        )

        val mergedDocsMap = LinkedHashMap<String, PosPortalDocumentDto>()
        documents.forEach { mergedDocsMap[it.docId] = it }
        page.documents.forEach { if (it.docId !in mergedDocsMap) mergedDocsMap[it.docId] = it }
        val mergedDocs = mergedDocsMap.values.sortedWith(
            compareByDescending<PosPortalDocumentDto> { it.docDateEpochDay }.thenByDescending { it.docNumber }
        )

        return copy(
            openingBalanceMinor = page.openingBalanceMinor,
            statementLines = mergedLines,
            documents = mergedDocs,
            loadedArchivePages = maxOf(loadedArchivePages, page.pageNumber)
        )
    }

    /**
     * Converts this snapshot into a [com.example.domain.usecase.StatementOfAccountReport],
     * accurately applying optional [startDateEpochDay] / [endDateEpochDay] filters and computing
     * the exact period opening/closing balances.
     */
    fun toStatementOfAccountReport(
        startDateEpochDay: Long? = null,
        endDateEpochDay: Long? = null
    ): com.example.domain.usecase.StatementOfAccountReport {
        if (startDateEpochDay == null && endDateEpochDay == null) {
            return com.example.domain.usecase.StatementOfAccountReport(
                partyId = partyId,
                partyName = partyName,
                controlAccountCode = "1131",
                startDateEpochDay = null,
                endDateEpochDay = null,
                openingBalanceMinor = openingBalanceMinor,
                totalDebitMinor = totalDebitMinor,
                totalCreditMinor = totalCreditMinor,
                closingBalanceMinor = closingBalanceMinor,
                items = statementLines.map { it.toStatementItem() }
            )
        }

        val beforeStart = if (startDateEpochDay != null) {
            statementLines.filter { it.entryDateEpochDay < startDateEpochDay }
        } else emptyList()

        val periodOpening = beforeStart.lastOrNull()?.runningBalanceMinor ?: openingBalanceMinor

        val filtered = statementLines.filter { line ->
            val afterStart = startDateEpochDay == null || line.entryDateEpochDay >= startDateEpochDay
            val beforeEnd = endDateEpochDay == null || line.entryDateEpochDay <= endDateEpochDay
            afterStart && beforeEnd
        }

        val periodDebit = filtered.sumOf { it.baseDebitMinor }
        val periodCredit = filtered.sumOf { it.baseCreditMinor }
        val periodClosing = filtered.lastOrNull()?.runningBalanceMinor
            ?: (periodOpening + periodDebit - periodCredit)

        return com.example.domain.usecase.StatementOfAccountReport(
            partyId = partyId,
            partyName = partyName,
            controlAccountCode = "1131",
            startDateEpochDay = startDateEpochDay,
            endDateEpochDay = endDateEpochDay,
            openingBalanceMinor = periodOpening,
            totalDebitMinor = periodDebit,
            totalCreditMinor = periodCredit,
            closingBalanceMinor = periodClosing,
            items = filtered.map { it.toStatementItem() }
        )
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(map: Map<String, Any?>?): PosPortalSnapshot? {
            if (map == null) return null
            val networkId = map["networkId"]?.toString()?.trim().orEmpty()
            val partyId = map["partyId"]?.toString()?.trim().orEmpty()
            if (networkId.isBlank() || partyId.isBlank()) return null
            val rawLines = map["statementLines"] as? List<Map<String, Any?>> ?: emptyList()
            val rawDocs = map["documents"] as? List<Map<String, Any?>> ?: emptyList()
            val rawPkgs = map["packages"] as? List<Map<String, Any?>> ?: emptyList()
            val parsedLines = rawLines.mapNotNull { PosPortalStatementLineDto.fromMap(it) }
            val parsedDocs = rawDocs.mapNotNull { PosPortalDocumentDto.fromMap(it) }
            val parsedPkgs = rawPkgs.mapNotNull { PosPortalPackageDto.fromMap(it) }
            return PosPortalSnapshot(
                networkId = networkId,
                networkName = map["networkName"]?.toString()?.trim().orEmpty(),
                partyId = partyId,
                partyName = map["partyName"]?.toString()?.trim().orEmpty().ifBlank { "نقطة بيع" },
                ownerUid = map["ownerUid"]?.toString()?.trim().orEmpty(),
                openingBalanceMinor = (map["openingBalanceMinor"] as? Number)?.toLong() ?: 0L,
                closingBalanceMinor = (map["closingBalanceMinor"] as? Number)?.toLong() ?: 0L,
                totalDebitMinor = (map["totalDebitMinor"] as? Number)?.toLong() ?: 0L,
                totalCreditMinor = (map["totalCreditMinor"] as? Number)?.toLong() ?: 0L,
                statementLines = parsedLines,
                documents = parsedDocs,
                packages = parsedPkgs,
                totalStatementLinesCount = (map["totalStatementLinesCount"] as? Number)?.toInt() ?: parsedLines.size,
                totalDocumentsCount = (map["totalDocumentsCount"] as? Number)?.toInt() ?: parsedDocs.size,
                archivePageCount = (map["archivePageCount"] as? Number)?.toInt() ?: 0,
                loadedArchivePages = 0,
                publishedByRole = map["publishedByRole"]?.toString()?.trim().orEmpty()
                    .ifBlank { AppUserRole.NETWORK_OWNER.name },
                updatedAtEpochMs = (map["updatedAtEpochMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
            )
        }

        fun fromJson(json: JSONObject?): PosPortalSnapshot? {
            if (json == null) return null
            val networkId = json.optString("networkId", "").trim()
            val partyId = json.optString("partyId", "").trim()
            if (networkId.isBlank() || partyId.isBlank()) return null

            val lines = mutableListOf<PosPortalStatementLineDto>()
            val linesArr = json.optJSONArray("statementLines")
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    val o = linesArr.optJSONObject(i) ?: continue
                    val entryId = o.optString("entryId", "").trim()
                    val docId = o.optString("docId", "").trim()
                    if (entryId.isBlank() && docId.isBlank()) continue
                    lines.add(
                        PosPortalStatementLineDto(
                            entryId = entryId.ifBlank { docId },
                            docId = docId,
                            entryDateEpochDay = o.optLong("entryDateEpochDay", 0L),
                            docType = o.optString("docType", ""),
                            docNumber = o.optLong("docNumber", 0L),
                            memo = o.optString("memo", ""),
                            baseDebitMinor = o.optLong("baseDebitMinor", 0L),
                            baseCreditMinor = o.optLong("baseCreditMinor", 0L),
                            origMinor = o.optLong("origMinor", 0L),
                            currency = o.optString("currency", "YER").ifBlank { "YER" },
                            runningBalanceMinor = o.optLong("runningBalanceMinor", 0L)
                        )
                    )
                }
            }

            val docs = mutableListOf<PosPortalDocumentDto>()
            val docsArr = json.optJSONArray("documents")
            if (docsArr != null) {
                for (i in 0 until docsArr.length()) {
                    val o = docsArr.optJSONObject(i) ?: continue
                    val docId = o.optString("docId", "").trim()
                    if (docId.isBlank()) continue
                    val itemList = mutableListOf<PosPortalDocumentItemDto>()
                    val itemsArr = o.optJSONArray("items")
                    if (itemsArr != null) {
                        for (j in 0 until itemsArr.length()) {
                            PosPortalDocumentItemDto.fromJson(itemsArr.optJSONObject(j))?.let { itemList.add(it) }
                        }
                    }
                    docs.add(
                        PosPortalDocumentDto(
                            docId = docId,
                            docType = o.optString("docType", "SALES_INVOICE"),
                            docNumber = o.optLong("docNumber", 0L),
                            docDateEpochDay = o.optLong("docDateEpochDay", 0L),
                            currency = o.optString("currency", "YER").ifBlank { "YER" },
                            totalOrigMinor = o.optLong("totalOrigMinor", 0L),
                            totalBaseMinor = o.optLong("totalBaseMinor", 0L),
                            status = o.optString("status", "POSTED"),
                            memo = o.optString("memo", ""),
                            exchangeRateMicros = o.optLong("exchangeRateMicros", 1_000_000L).takeIf { it > 0L } ?: 1_000_000L,
                            items = itemList,
                            settledBaseMinor = o.optLong("settledBaseMinor", 0L),
                            treasuryName = o.optString("treasuryName", ""),
                            allocationNote = o.optString("allocationNote", "")
                        )
                    )
                }
            }

            val pkgs = mutableListOf<PosPortalPackageDto>()
            val pkgsArr = json.optJSONArray("packages")
            if (pkgsArr != null) {
                for (i in 0 until pkgsArr.length()) {
                    val o = pkgsArr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    val name = o.optString("name", "").trim()
                    if (id.isBlank() || name.isBlank()) continue
                    pkgs.add(
                        PosPortalPackageDto(
                            id = id,
                            name = name,
                            priceMinor = o.optLong("priceMinor", 0L),
                            currencyCode = o.optString("currencyCode", "YER").ifBlank { "YER" },
                            validityHours = o.optInt("validityHours", 0)
                        )
                    )
                }
            }

            return PosPortalSnapshot(
                networkId = networkId,
                networkName = json.optString("networkName", "").trim(),
                partyId = partyId,
                partyName = json.optString("partyName", "نقطة بيع").trim().ifBlank { "نقطة بيع" },
                ownerUid = json.optString("ownerUid", "").trim(),
                openingBalanceMinor = json.optLong("openingBalanceMinor", 0L),
                closingBalanceMinor = json.optLong("closingBalanceMinor", 0L),
                totalDebitMinor = json.optLong("totalDebitMinor", 0L),
                totalCreditMinor = json.optLong("totalCreditMinor", 0L),
                statementLines = lines,
                documents = docs,
                packages = pkgs,
                totalStatementLinesCount = json.optInt("totalStatementLinesCount", lines.size),
                totalDocumentsCount = json.optInt("totalDocumentsCount", docs.size),
                archivePageCount = json.optInt("archivePageCount", 0),
                loadedArchivePages = json.optInt("loadedArchivePages", 0),
                publishedByRole = json.optString("publishedByRole", AppUserRole.NETWORK_OWNER.name)
                    .ifBlank { AppUserRole.NETWORK_OWNER.name },
                updatedAtEpochMs = json.optLong("updatedAtEpochMs", System.currentTimeMillis())
            )
        }
    }
}

/**
 * Packages a POS party's complete historical ledger and documents into:
 * - Active `portal_snapshot/latest` (latest 100 statement lines + latest 80 documents + exact brought-forward opening balance)
 * - Paginated archive documents (`portal_snapshot/archive_p1..archive_pN`) preserving 100% of prior history
 *   without exceeding Firestore's 1 MB document limit.
 */
object PosPortalSnapshotPackager {
    const val ACTIVE_LINES_PAGE_SIZE = 100
    const val ACTIVE_DOCS_PAGE_SIZE = 80

    data class PackagedPortalSnapshot(
        val latest: PosPortalSnapshot,
        val archivePages: List<PosPortalArchivePage>
    )

    fun packageFullHistory(
        networkId: String,
        networkName: String,
        partyId: String,
        partyName: String,
        ownerUid: String = "",
        publisherRole: AppUserRole = AppUserRole.NETWORK_OWNER,
        baseOpeningBalanceMinor: Long = 0L,
        closingBalanceMinor: Long,
        totalDebitMinor: Long,
        totalCreditMinor: Long,
        allStatementLinesChronological: List<PosPortalStatementLineDto>,
        allDocumentsNewestFirst: List<PosPortalDocumentDto>,
        packages: List<PosPortalPackageDto>,
        linesPageSize: Int = ACTIVE_LINES_PAGE_SIZE,
        docsPageSize: Int = ACTIVE_DOCS_PAGE_SIZE,
        updatedAtEpochMs: Long = System.currentTimeMillis()
    ): PackagedPortalSnapshot {
        val safeLinesPageSize = linesPageSize.coerceAtLeast(1)
        val safeDocsPageSize = docsPageSize.coerceAtLeast(1)

        val totalLines = allStatementLinesChronological.size
        val totalDocs = allDocumentsNewestFirst.size

        val activeLinesStartIdx = (totalLines - safeLinesPageSize).coerceAtLeast(0)
        val activeLines = allStatementLinesChronological.subList(activeLinesStartIdx, totalLines)
        val olderLinesAll = allStatementLinesChronological.subList(0, activeLinesStartIdx)

        val latestOpeningBalance = if (activeLinesStartIdx > 0) {
            allStatementLinesChronological[activeLinesStartIdx - 1].runningBalanceMinor
        } else {
            baseOpeningBalanceMinor
        }

        val activeDocs = allDocumentsNewestFirst.take(safeDocsPageSize)
        val olderDocsAll = if (totalDocs > safeDocsPageSize) {
            allDocumentsNewestFirst.subList(safeDocsPageSize, totalDocs)
        } else emptyList()

        // Split older lines from newest-older backwards into pages (page 1 = right before active window)
        val olderLineChunks = mutableListOf<Pair<Long, List<PosPortalStatementLineDto>>>()
        var cursorEnd = olderLinesAll.size
        while (cursorEnd > 0) {
            val cursorStart = (cursorEnd - safeLinesPageSize).coerceAtLeast(0)
            val chunkOpening = if (cursorStart > 0) {
                olderLinesAll[cursorStart - 1].runningBalanceMinor
            } else {
                baseOpeningBalanceMinor
            }
            olderLineChunks.add(chunkOpening to olderLinesAll.subList(cursorStart, cursorEnd))
            cursorEnd = cursorStart
        }

        val olderDocChunks = olderDocsAll.chunked(safeDocsPageSize)
        val archiveCount = maxOf(olderLineChunks.size, olderDocChunks.size)

        val archivePages = (0 until archiveCount).map { idx ->
            val pageNum = idx + 1
            val linePair = olderLineChunks.getOrNull(idx)
            val docChunk = olderDocChunks.getOrNull(idx).orEmpty()
            PosPortalArchivePage(
                pageNumber = pageNum,
                networkId = networkId,
                partyId = partyId,
                ownerUid = ownerUid,
                publishedByRole = publisherRole.name,
                openingBalanceMinor = linePair?.first ?: baseOpeningBalanceMinor,
                statementLines = linePair?.second.orEmpty(),
                documents = docChunk,
                updatedAtEpochMs = updatedAtEpochMs
            )
        }

        val latest = PosPortalSnapshot(
            networkId = networkId,
            networkName = networkName,
            partyId = partyId,
            partyName = partyName,
            ownerUid = ownerUid,
            openingBalanceMinor = latestOpeningBalance,
            closingBalanceMinor = closingBalanceMinor,
            totalDebitMinor = totalDebitMinor,
            totalCreditMinor = totalCreditMinor,
            statementLines = activeLines,
            documents = activeDocs,
            packages = packages,
            totalStatementLinesCount = totalLines,
            totalDocumentsCount = totalDocs,
            archivePageCount = archivePages.size,
            loadedArchivePages = 0,
            publishedByRole = publisherRole.name,
            updatedAtEpochMs = updatedAtEpochMs
        )

        return PackagedPortalSnapshot(latest = latest, archivePages = archivePages)
    }

    /**
     * Owner History Guard:
     * Prevents a [AppUserRole.DISTRIBUTOR_AGENT] with a partial local database from overwriting
     * a fuller or Owner-authored [PosPortalSnapshot] in Firestore.
     */
    fun shouldAllowOverwrite(
        existingCloud: PosPortalSnapshot?,
        incoming: PosPortalSnapshot,
        publisherRole: AppUserRole
    ): Boolean {
        if (publisherRole == AppUserRole.NETWORK_OWNER) return true
        if (existingCloud == null) return true
        if (existingCloud.publishedByRole.equals(AppUserRole.NETWORK_OWNER.name, ignoreCase = true)) {
            return false
        }
        if (existingCloud.totalStatementLinesCount > incoming.totalStatementLinesCount ||
            existingCloud.totalDocumentsCount > incoming.totalDocumentsCount
        ) {
            return false
        }
        return true
    }
}




