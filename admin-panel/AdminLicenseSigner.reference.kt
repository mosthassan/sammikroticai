/*
 * ARCHIVED REFERENCE ONLY — REMOVED FROM ANDROID CLIENT APK (app/src/main)
 *
 * Security Policy:
 * All RSA-2048 private key signing MUST execute strictly outside the Android APK
 * using the offline/server-side tool in `admin-panel/generate_license.js`
 * or via Cloud Subscriptions / Reseller Activation Vouchers in Firestore.
 *
 * The Android client (`LicenseManager.kt`) is strictly Verify-Only using the
 * embedded X.509 RSA-2048 public key.
 */
package adminpanel.reference

data class AdminIssuedLicenseReference(
    val id: Long,
    val deviceId: String,
    val customerName: String,
    val durationMonths: Int,
    val issuedAtEpochMs: Long,
    val expirationEpochMs: Long?,
    val token: String
)
