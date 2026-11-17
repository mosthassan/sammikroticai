package com.example.util

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.subscription.LicenseTokenPayload
import org.json.JSONArray
import org.json.JSONObject

data class GeneratedLicenseResult(
    val token: String,
    val payload: LicenseTokenPayload,
    val expiryFormatted: String,
    val issuedAtFormatted: String
)

data class AdminIssuedLicense(
    val id: Long,
    val deviceId: String,
    val customerName: String,
    val durationMonths: Int,
    val issuedAtEpochMs: Long,
    val expirationEpochMs: Long?,
    val token: String
)

/**
 * Hardened Admin License Service:
 * Cryptographic token signing has been completely decoupled from the client APK.
 * The private signing key resides strictly in the secure backend / cloud admin authority.
 */
class AdminLicenseSigner(private val context: Context) {

    companion object {
        private const val PREFS_KEY_ISSUED_HISTORY = "admin_issued_licenses_json"
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences("sammikrotik_admin_signer_prefs", Context.MODE_PRIVATE)
    }

    /**
     * Client-side token generation is disabled for system security and monetization protection.
     * Administrators manage licenses via Firebase Cloud Subscriptions.
     */
    fun generateLicenseToken(
        deviceId: String,
        durationMonths: Int = 12,
        customerName: String = ""
    ): Result<GeneratedLicenseResult> {
        return Result.failure(
            SecurityException(
                "تم تحصين التطبيق أمنياً: تم إلغاء التوقيع المحلي من تطبيق العميل ونقله إلى لوحة الإدارة السحابية الموثقة (Cloud Activation)."
            )
        )
    }

    fun getIssuedLicenses(): List<AdminIssuedLicense> {
        val raw = prefs.getString(PREFS_KEY_ISSUED_HISTORY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val list = mutableListOf<AdminIssuedLicense>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val exp = obj.optLong("expirationEpochMs", -1L)
                list.add(
                    AdminIssuedLicense(
                        id = obj.optLong("id"),
                        deviceId = obj.optString("deviceId"),
                        customerName = obj.optString("customerName"),
                        durationMonths = obj.optInt("durationMonths"),
                        issuedAtEpochMs = obj.optLong("issuedAtEpochMs"),
                        expirationEpochMs = if (exp > 0) exp else null,
                        token = obj.optString("token")
                    )
                )
            }
            list.sortedByDescending { it.issuedAtEpochMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveIssuedLicense(license: AdminIssuedLicense) {
        val current = getIssuedLicenses().toMutableList()
        current.add(0, license)
        val array = JSONArray()
        current.take(100).forEach { item ->
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("deviceId", item.deviceId)
            obj.put("customerName", item.customerName)
            obj.put("durationMonths", item.durationMonths)
            obj.put("issuedAtEpochMs", item.issuedAtEpochMs)
            obj.put("expirationEpochMs", item.expirationEpochMs ?: -1L)
            obj.put("token", item.token)
            array.put(obj)
        }
        prefs.edit().putString(PREFS_KEY_ISSUED_HISTORY, array.toString()).apply()
    }

    fun deleteIssuedLicense(id: Long) {
        val current = getIssuedLicenses().filter { it.id != id }
        val array = JSONArray()
        current.forEach { item ->
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("deviceId", item.deviceId)
            obj.put("customerName", item.customerName)
            obj.put("durationMonths", item.durationMonths)
            obj.put("issuedAtEpochMs", item.issuedAtEpochMs)
            obj.put("expirationEpochMs", item.expirationEpochMs ?: -1L)
            obj.put("token", item.token)
            array.put(obj)
        }
        prefs.edit().putString(PREFS_KEY_ISSUED_HISTORY, array.toString()).apply()
    }
}
