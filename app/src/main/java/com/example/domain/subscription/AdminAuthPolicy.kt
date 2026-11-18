package com.example.domain.subscription

/**
 * Security policy for identifying SamMikrotik System Administrators.
 * Grants super-user privileges, unlimited PRO status, and in-app Admin Dashboard access.
 */
object AdminAuthPolicy {

    // Primary administrator emails
    private val ADMIN_EMAILS = setOf(
        "mosthassan.ye@gmail.com",
        "mosthassan.ye4@gmail.com"
    )

    /**
     * Checks if the given email has administrative privileges.
     * Strictly requires an exact match with authorized administrator emails.
     */
    fun isAdmin(email: String?): Boolean {
        if (email.isNullOrBlank()) return false
        val clean = email.trim().lowercase()
        return ADMIN_EMAILS.contains(clean)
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
