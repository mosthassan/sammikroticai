package com.example.domain.subscription

import java.security.MessageDigest

/**
 * Security policy for identifying SamMikrotik System Administrators.
 * Grants super-user privileges, unlimited PRO status, and in-app Admin Dashboard access.
 */
object AdminAuthPolicy {

    // SHA-256 digests of authorized administrator emails (avoids embedding plaintext admin emails in bytecode)
    private val ADMIN_EMAIL_SHA256 = setOf(
        "77006d1ffef18199f012aeb21479a5c588fa79ccfb4f28581a3b91f421c4a409",
        "6714cd36e499ce4fd6b58fa598deb10ab87427929773bd27e1c7c8592e336310"
    )

    /**
     * Checks if the given email has administrative privileges.
     * Strictly requires an exact SHA-256 match with authorized administrator emails.
     */
    fun isAdmin(email: String?): Boolean {
        if (email.isNullOrBlank()) return false
        val clean = email.trim().lowercase()
        val digestHex = runCatching {
            MessageDigest.getInstance("SHA-256")
                .digest(clean.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }.getOrNull() ?: return false
        return ADMIN_EMAIL_SHA256.contains(digestHex)
    }

    /**
     * Only authorized System Administrators can create/edit resellers, recharge quotas, or settle balances.
     */
    fun canManageAppResellers(email: String?): Boolean = isAdmin(email)

    /**
     * Checks if a user has an active approved App Reseller profile.
     */
    fun isActiveReseller(profile: AppResellerProfile?): Boolean {
        return profile != null && profile.isActive && profile.resellerUid.isNotBlank()
    }
}
