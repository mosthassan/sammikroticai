package com.example.data.reseller

import com.example.data.auth.AppUserRole
import com.example.data.auth.CloudUserIdentityBinding
import java.util.Locale

/**
 * Pure, deterministic helper for normalizing admin-entered Email/UID values and safely
 * extracting a real Firebase Auth UID from Firestore identity/user documents without
 * risking cross-user attribution (e.g. never returning an owner's UID for an agent/POS doc).
 */
object ResellerEmailUidResolver {

    sealed class UidCandidate {
        data class Valid(val uid: String) : UidCandidate()
        data class LocalPlaceholderOnly(val rawId: String) : UidCandidate()
        object None : UidCandidate()
    }

    private val invisibleControlRegex = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]")

    fun normalizeInput(raw: String): String {
        return raw.replace(invisibleControlRegex, "").trim()
    }

    fun normalizeEmail(raw: String): String {
        return normalizeInput(raw).lowercase(Locale.US)
    }

    fun isEmail(normalizedInput: String): Boolean {
        return normalizedInput.contains("@")
    }

    fun sanitizeEmailDocId(normalizedEmail: String): String {
        return CloudUserIdentityBinding.sanitizeEmailKey(normalizedEmail)
    }

    private val legacySanitizedEmailRegex = Regex("^[a-z0-9._-]+_at_[a-z0-9._-]+$", RegexOption.IGNORE_CASE)

    fun isLegacySanitizedEmailId(candidate: String?): Boolean {
        val clean = candidate?.let(::normalizeInput).orEmpty()
        if (clean.isBlank()) return false
        return legacySanitizedEmailRegex.matches(clean)
    }

    fun isLocalPlaceholderUid(candidate: String?): Boolean {
        val clean = candidate?.let(::normalizeInput).orEmpty()
        if (clean.isBlank()) return false
        val upper = clean.uppercase(Locale.US)
        return upper == "DEFAULT_ORG" ||
            upper.startsWith("LOCAL_") ||
            upper.startsWith("OWNER_LOCAL_") ||
            upper.startsWith("OFFLINE_")
    }

    private val hardwareDeviceIdRegex = Regex("^SAM-[A-Z0-9-]{4,}$", RegexOption.IGNORE_CASE)

    fun isHardwareDeviceId(candidate: String?): Boolean {
        val clean = candidate?.let(::normalizeInput).orEmpty()
        if (clean.isBlank()) return false
        return hardwareDeviceIdRegex.matches(clean)
    }

    fun isValidFirebaseAuthUid(candidate: String?): Boolean {
        val clean = candidate?.let(::normalizeInput).orEmpty()
        if (clean.length < 6) return false
        if (clean.any { it.isWhitespace() } || clean.contains("@") || clean.contains("/")) return false
        if (isLocalPlaceholderUid(clean)) return false
        if (isLegacySanitizedEmailId(clean)) return false
        if (isHardwareDeviceId(clean)) return false
        return true
    }

    /**
     * Extracts the user's own Firebase Auth UID from a `users_by_email/{sanitizedEmail}`
     * or legacy `users_by_email/{email}` document.
     */
    fun extractUidFromUsersByEmailDoc(data: Map<String, Any?>?): UidCandidate {
        if (data.isNullOrEmpty()) return UidCandidate.None
        val directCandidates = listOf(
            data["uid"]?.toString(),
            data["userId"]?.toString(),
            data["firebaseUid"]?.toString()
        )
        var localFallback: String? = null
        for (raw in directCandidates) {
            val clean = raw?.let(::normalizeInput).orEmpty()
            if (isValidFirebaseAuthUid(clean)) return UidCandidate.Valid(clean)
            if (localFallback == null && (isLocalPlaceholderUid(clean) || isLegacySanitizedEmailId(clean))) {
                localFallback = clean
            }
        }

        // Only allow ownerUid/networkId fallback when the document belongs to a NETWORK_OWNER
        // (never for DISTRIBUTOR_AGENT or POS_MERCHANT where networkId/ownerUid is the owner's UID).
        val roleRaw = data["role"]?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
        val isOwnerOrLegacyOwner = roleRaw.isBlank() || roleRaw == AppUserRole.NETWORK_OWNER.name
        if (isOwnerOrLegacyOwner) {
            val ownerCandidates = listOf(
                data["ownerUid"]?.toString(),
                data["networkId"]?.toString()
            )
            for (raw in ownerCandidates) {
                val clean = raw?.let(::normalizeInput).orEmpty()
                if (isValidFirebaseAuthUid(clean)) return UidCandidate.Valid(clean)
                if (localFallback == null && (isLocalPlaceholderUid(clean) || isLegacySanitizedEmailId(clean))) {
                    localFallback = clean
                }
            }
        }

        return localFallback?.let { UidCandidate.LocalPlaceholderOnly(it) } ?: UidCandidate.None
    }

    /**
     * Extracts the user's own Firebase Auth UID from a `global_role_directory/{email}` document.
     */
    fun extractUidFromGlobalRoleDirectoryDoc(data: Map<String, Any?>?): UidCandidate {
        if (data.isNullOrEmpty()) return UidCandidate.None
        val directCandidates = listOf(
            data["uid"]?.toString(),
            data["userId"]?.toString(),
            data["firebaseUid"]?.toString()
        )
        var localFallback: String? = null
        for (raw in directCandidates) {
            val clean = raw?.let(::normalizeInput).orEmpty()
            if (isValidFirebaseAuthUid(clean)) return UidCandidate.Valid(clean)
            if (localFallback == null && (isLocalPlaceholderUid(clean) || isLegacySanitizedEmailId(clean))) {
                localFallback = clean
            }
        }

        val roleRaw = data["role"]?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
        if (roleRaw == AppUserRole.NETWORK_OWNER.name) {
            val ownerCandidates = listOf(
                data["ownerUid"]?.toString(),
                data["networkId"]?.toString()
            )
            for (raw in ownerCandidates) {
                val clean = raw?.let(::normalizeInput).orEmpty()
                if (isValidFirebaseAuthUid(clean)) return UidCandidate.Valid(clean)
                if (localFallback == null && (isLocalPlaceholderUid(clean) || isLegacySanitizedEmailId(clean))) {
                    localFallback = clean
                }
            }
        }

        return localFallback?.let { UidCandidate.LocalPlaceholderOnly(it) } ?: UidCandidate.None
    }

    /**
     * Extracts a Firebase Auth UID from a `users/{uid}` document if any stored email field matches.
     */
    fun extractUidFromUsersDoc(
        docId: String,
        data: Map<String, Any?>?,
        targetEmailLower: String
    ): UidCandidate {
        if (data.isNullOrEmpty()) return UidCandidate.None
        val cleanTarget = normalizeEmail(targetEmailLower)
        if (cleanTarget.isBlank()) return UidCandidate.None

        val docEmails = listOf(
            data["email"]?.toString(),
            data["userEmail"]?.toString(),
            data["emailLower"]?.toString()
        ).mapNotNull { it?.let(::normalizeEmail)?.takeIf(String::isNotBlank) }

        if (cleanTarget !in docEmails) return UidCandidate.None

        val candidates = listOf(docId, data["uid"]?.toString(), data["userId"]?.toString())
        for (raw in candidates) {
            val clean = raw?.let(::normalizeInput).orEmpty()
            if (isValidFirebaseAuthUid(clean)) return UidCandidate.Valid(clean)
        }
        val local = candidates.mapNotNull { it?.let(::normalizeInput) }.firstOrNull(::isLocalPlaceholderUid)
        return local?.let { UidCandidate.LocalPlaceholderOnly(it) } ?: UidCandidate.None
    }

    /**
     * Extracts a Firebase Auth UID from a `subscription_requests/{id}` document matching the email.
     */
    fun extractUidFromSubscriptionRequestDoc(
        data: Map<String, Any?>?,
        targetEmailLower: String
    ): UidCandidate {
        if (data.isNullOrEmpty()) return UidCandidate.None
        val cleanTarget = normalizeEmail(targetEmailLower)
        if (cleanTarget.isBlank()) return UidCandidate.None

        val docEmails = listOf(
            data["userEmail"]?.toString(),
            data["email"]?.toString()
        ).mapNotNull { it?.let(::normalizeEmail)?.takeIf(String::isNotBlank) }

        if (cleanTarget !in docEmails) return UidCandidate.None

        val candidates = listOf(data["userId"]?.toString(), data["uid"]?.toString())
        for (raw in candidates) {
            val clean = raw?.let(::normalizeInput).orEmpty()
            if (isValidFirebaseAuthUid(clean)) return UidCandidate.Valid(clean)
        }
        val local = candidates.mapNotNull { it?.let(::normalizeInput) }.firstOrNull(::isLocalPlaceholderUid)
        return local?.let { UidCandidate.LocalPlaceholderOnly(it) } ?: UidCandidate.None
    }

    /**
     * Extracts a Firebase Auth UID from an existing `app_resellers/{resellerUid}` document matching the email.
     */
    fun extractUidFromResellerDoc(
        docId: String,
        data: Map<String, Any?>?,
        targetEmailLower: String
    ): UidCandidate {
        if (data.isNullOrEmpty()) return UidCandidate.None
        val cleanTarget = normalizeEmail(targetEmailLower)
        if (cleanTarget.isBlank()) return UidCandidate.None

        val storedEmail = data["email"]?.toString()?.let(::normalizeEmail).orEmpty()
        if (storedEmail != cleanTarget) return UidCandidate.None

        val candidates = listOf(docId, data["resellerUid"]?.toString())
        for (raw in candidates) {
            val clean = raw?.let(::normalizeInput).orEmpty()
            if (isValidFirebaseAuthUid(clean)) return UidCandidate.Valid(clean)
        }
        return UidCandidate.None
    }
}
