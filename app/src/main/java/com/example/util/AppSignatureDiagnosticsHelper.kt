package com.example.util

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.Keep
import com.google.firebase.FirebaseApp
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale

@Keep
data class SigningDiagnosticsReport(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val runtimeSha1ColonSeparated: String,
    val runtimeSha1RawHex: String,
    val runtimeSha256ColonSeparated: String,
    val activeWebClientId: String,
    val webClientIdSource: WebClientIdSource,
    val firebaseProjectId: String,
    val firebaseAppId: String,
    val bundledPackageNames: List<String>,
    val bundledCertHashesRawHex: List<String>,
    val isRuntimeSha1MatchedInBundledConfig: Boolean
) {
    val bundledCertHashesColonSeparated: List<String>
        get() = bundledCertHashesRawHex.map { AppSignatureDiagnosticsHelper.rawHexToColonSeparated(it) }
}

@Keep
object AppSignatureDiagnosticsHelper {

    fun collectDiagnostics(context: Context): SigningDiagnosticsReport {
        val pkgName = context.packageName
        val pkgInfo = getPackageInfoWithSignatures(context, pkgName)
        val versionName = pkgInfo?.versionName ?: "-"
        val versionCode = if (pkgInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
        } else 0L

        val certBytes = extractFirstSignerBytes(pkgInfo)
        val runtimeSha1RawHex = if (certBytes != null) {
            computeDigestRawHex(certBytes, "SHA-1")
        } else ""
        val runtimeSha1Colon = if (runtimeSha1RawHex.isNotBlank()) {
            rawHexToColonSeparated(runtimeSha1RawHex)
        } else "غير متاح في هذه البيئة"

        val runtimeSha256RawHex = if (certBytes != null) {
            computeDigestRawHex(certBytes, "SHA-256")
        } else ""
        val runtimeSha256Colon = if (runtimeSha256RawHex.isNotBlank()) {
            rawHexToColonSeparated(runtimeSha256RawHex)
        } else "غير متاح في هذه البيئة"

        val webClientResolution = GoogleServicesConfigHelper.resolveWebClientId(context)

        val fbApp = runCatching {
            com.example.core.firebase.FirebaseInitializer.ensureInitialized(context)
            FirebaseApp.getInstance()
        }.getOrNull()

        val jsonText = loadGoogleServicesJsonText(context)
        val parsedMeta = parseBundledGoogleServicesMetadata(jsonText, pkgName)

        val firebaseProjectId = fbApp?.options?.projectId?.takeIf { it.isNotBlank() }
            ?: parsedMeta.projectId.ifBlank { "sam-mikrotic" }
        val firebaseAppId = fbApp?.options?.applicationId?.takeIf { it.isNotBlank() }
            ?: parsedMeta.appId.ifBlank { "-" }

        val isMatched = runtimeSha1RawHex.isNotBlank() && parsedMeta.certHashesForPackage.any {
            it.equals(runtimeSha1RawHex, ignoreCase = true)
        }

        return SigningDiagnosticsReport(
            packageName = pkgName,
            versionName = versionName,
            versionCode = versionCode,
            runtimeSha1ColonSeparated = runtimeSha1Colon,
            runtimeSha1RawHex = runtimeSha1RawHex,
            runtimeSha256ColonSeparated = runtimeSha256Colon,
            activeWebClientId = webClientResolution.clientId,
            webClientIdSource = webClientResolution.source,
            firebaseProjectId = firebaseProjectId,
            firebaseAppId = firebaseAppId,
            bundledPackageNames = parsedMeta.allPackageNames,
            bundledCertHashesRawHex = parsedMeta.certHashesForPackage,
            isRuntimeSha1MatchedInBundledConfig = isMatched
        )
    }

    internal data class BundledGoogleServicesMetadata(
        val projectId: String = "",
        val appId: String = "",
        val allPackageNames: List<String> = emptyList(),
        val certHashesForPackage: List<String> = emptyList()
    )

    internal fun parseBundledGoogleServicesMetadata(
        jsonString: String?,
        targetPackageName: String
    ): BundledGoogleServicesMetadata {
        if (jsonString.isNullOrBlank()) return BundledGoogleServicesMetadata()
        return runCatching {
            val root = JSONObject(jsonString)
            val projectId = root.optJSONObject("project_info")?.optString("project_id", "").orEmpty()
            val clientArr = root.optJSONArray("client") ?: return BundledGoogleServicesMetadata(projectId = projectId)

            val allPkgs = mutableListOf<String>()
            val matchedHashes = mutableListOf<String>()
            var resolvedAppId = ""

            for (i in 0 until clientArr.length()) {
                val clientObj = clientArr.getJSONObject(i)
                val clientInfo = clientObj.optJSONObject("client_info")
                val pkgName = clientInfo?.optJSONObject("android_client_info")?.optString("package_name", "").orEmpty()
                if (pkgName.isNotBlank()) allPkgs.add(pkgName)

                if (pkgName == targetPackageName) {
                    if (resolvedAppId.isBlank()) {
                        resolvedAppId = clientInfo?.optString("mobilesdk_app_id", "").orEmpty()
                    }
                    val oauthArr = clientObj.optJSONArray("oauth_client")
                    if (oauthArr != null) {
                        for (j in 0 until oauthArr.length()) {
                            val oauthObj = oauthArr.getJSONObject(j)
                            if (oauthObj.optInt("client_type") == 1) {
                                val certHash = oauthObj.optJSONObject("android_info")
                                    ?.optString("certificate_hash", "")
                                    ?.replace(":", "")
                                    ?.trim()
                                    ?.lowercase(Locale.US)
                                    .orEmpty()
                                if (certHash.isNotBlank() && !matchedHashes.contains(certHash)) {
                                    matchedHashes.add(certHash)
                                }
                            }
                        }
                    }
                }
            }

            BundledGoogleServicesMetadata(
                projectId = projectId,
                appId = resolvedAppId,
                allPackageNames = allPkgs.distinct(),
                certHashesForPackage = matchedHashes
            )
        }.getOrDefault(BundledGoogleServicesMetadata())
    }

    internal fun computeDigestRawHex(bytes: ByteArray, algorithm: String): String {
        return runCatching {
            val md = MessageDigest.getInstance(algorithm)
            val digest = md.digest(bytes)
            digest.joinToString("") { "%02x".format(Locale.US, it) }
        }.getOrDefault("")
    }

    internal fun rawHexToColonSeparated(rawHex: String): String {
        val clean = rawHex.replace(":", "").trim().uppercase(Locale.US)
        if (clean.isEmpty()) return ""
        return clean.chunked(2).joinToString(":")
    }

    private fun loadGoogleServicesJsonText(context: Context): String? {
        return runCatching {
            context.assets.open("google-services.json").bufferedReader().use { it.readText() }
        }.getOrNull() ?: runCatching {
            listOf(
                File("app/google-services.json"),
                File("/app/google-services.json"),
                File("app/src/main/assets/google-services.json")
            ).firstOrNull { it.exists() }?.readText()
        }.getOrNull()
    }

    private fun getPackageInfoWithSignatures(context: Context, packageName: String): PackageInfo? {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()
    }

    private fun extractFirstSignerBytes(pkgInfo: PackageInfo?): ByteArray? {
        if (pkgInfo == null) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo
            val signers = if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
            } else null
            val first = signers?.firstOrNull()
            if (first != null) return first.toByteArray()
        }
        @Suppress("DEPRECATION")
        return pkgInfo.signatures?.firstOrNull()?.toByteArray()
    }
}
