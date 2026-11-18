package com.example.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import com.example.BuildConfig
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale

/**
 * Runtime App Integrity & Anti-Tampering Guard.
 *
 * Active in release builds (`!BuildConfig.DEBUG`) to protect paid features and licensing:
 * 1. APK Signing Certificate SHA-256 verification (detects repackaged / re-signed APKs
 *    and debug-signed release builds).
 * 2. Active debugger / JDWP attachment detection.
 *
 * In debug builds (`BuildConfig.DEBUG == true`), checks run in non-blocking diagnostic mode
 * so local development, Robolectric tests, and emulator previews remain unaffected.
 */
object AppIntegrityGuard {

    data class IntegrityReport(
        val isReleaseBuild: Boolean,
        val isCompromised: Boolean,
        val debuggerDetected: Boolean,
        val signatureValid: Boolean,
        val detectedCertSha256: String?,
        val reason: String? = null
    )

    /**
     * Trusted production release signing certificate SHA-256 fingerprints (uppercase hex, no colons).
     * When populated with the Play App Signing / upload key SHA-256, any APK signed by another key
     * is immediately flagged as compromised in release builds.
     */
    private val TRUSTED_RELEASE_CERT_SHA256: Set<String> = emptySet()

    @Volatile
    private var cachedReport: IntegrityReport = IntegrityReport(
        isReleaseBuild = !BuildConfig.DEBUG,
        isCompromised = false,
        debuggerDetected = false,
        signatureValid = true,
        detectedCertSha256 = null,
        reason = null
    )

    val currentReport: IntegrityReport
        get() = cachedReport

    /**
     * Runs full integrity verification and caches the result.
     * Should be invoked early in `SamMikrotikApp.onCreate()`.
     */
    fun verify(context: Context): IntegrityReport {
        val isRelease = !BuildConfig.DEBUG
        val debuggerAttached = Debug.isDebuggerConnected() || Debug.waitingForDebugger()
        val certInfo = extractSigningCertificateInfo(context)

        val report = evaluateIntegrity(
            isReleaseBuild = isRelease,
            isDebuggerAttached = debuggerAttached,
            actualCertSha256 = certInfo?.sha256Hex,
            isDebugCertificateSubject = certInfo?.isDebugSubject == true,
            expectedCertSha256Allowlist = TRUSTED_RELEASE_CERT_SHA256
        )
        cachedReport = report
        return report
    }

    /**
     * Returns true if the current runtime is compromised (tampered APK or attached debugger
     * in a release build). Also performs a live debugger check in release builds.
     */
    fun isCompromised(): Boolean {
        if (BuildConfig.DEBUG) return false
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) {
            cachedReport = cachedReport.copy(
                isCompromised = true,
                debuggerDetected = true,
                reason = "Debugger attached in release build"
            )
            return true
        }
        return cachedReport.isCompromised
    }

    /**
     * Pure deterministic evaluator for runtime integrity, exposed for unit testing.
     */
    fun evaluateIntegrity(
        isReleaseBuild: Boolean,
        isDebuggerAttached: Boolean,
        actualCertSha256: String?,
        isDebugCertificateSubject: Boolean,
        expectedCertSha256Allowlist: Set<String> = TRUSTED_RELEASE_CERT_SHA256
    ): IntegrityReport {
        val normalizedActual = actualCertSha256
            ?.replace(":", "")
            ?.trim()
            ?.uppercase(Locale.US)
            ?.takeIf { it.isNotEmpty() }

        val normalizedAllowlist = expectedCertSha256Allowlist
            .map { it.replace(":", "").trim().uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()

        if (!isReleaseBuild) {
            return IntegrityReport(
                isReleaseBuild = false,
                isCompromised = false,
                debuggerDetected = isDebuggerAttached,
                signatureValid = true,
                detectedCertSha256 = normalizedActual,
                reason = null
            )
        }

        if (isDebuggerAttached) {
            return IntegrityReport(
                isReleaseBuild = true,
                isCompromised = true,
                debuggerDetected = true,
                signatureValid = !isDebugCertificateSubject,
                detectedCertSha256 = normalizedActual,
                reason = "Debugger attached in release build"
            )
        }

        if (normalizedActual == null) {
            return IntegrityReport(
                isReleaseBuild = true,
                isCompromised = true,
                debuggerDetected = false,
                signatureValid = false,
                detectedCertSha256 = null,
                reason = "Missing APK signing certificate"
            )
        }

        if (isDebugCertificateSubject) {
            return IntegrityReport(
                isReleaseBuild = true,
                isCompromised = true,
                debuggerDetected = false,
                signatureValid = false,
                detectedCertSha256 = normalizedActual,
                reason = "Release build signed with debug certificate"
            )
        }

        if (normalizedAllowlist.isNotEmpty() && normalizedActual !in normalizedAllowlist) {
            return IntegrityReport(
                isReleaseBuild = true,
                isCompromised = true,
                debuggerDetected = false,
                signatureValid = false,
                detectedCertSha256 = normalizedActual,
                reason = "APK signing certificate SHA-256 mismatch"
            )
        }

        return IntegrityReport(
            isReleaseBuild = true,
            isCompromised = false,
            debuggerDetected = false,
            signatureValid = true,
            detectedCertSha256 = normalizedActual,
            reason = null
        )
    }

    private data class CertInfo(
        val sha256Hex: String,
        val isDebugSubject: Boolean
    )

    @Suppress("DEPRECATION")
    private fun extractSigningCertificateInfo(context: Context): CertInfo? {
        return try {
            val pm = context.packageManager
            val packageName = context.packageName
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pkgInfo = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = pkgInfo.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val pkgInfo = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                pkgInfo.signatures?.firstOrNull()?.toByteArray()
            }

            if (certBytes == null || certBytes.isEmpty()) return null

            val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
            val sha256Hex = digest.joinToString("") { byte ->
                "%02X".format(Locale.US, byte)
            }

            val isDebugSubject = try {
                val cf = CertificateFactory.getInstance("X.509")
                val x509 = cf.generateCertificate(ByteArrayInputStream(certBytes)) as? X509Certificate
                val subject = x509?.subjectX500Principal?.name.orEmpty()
                subject.contains("CN=Android Debug", ignoreCase = true)
            } catch (_: Throwable) {
                false
            }

            CertInfo(sha256Hex = sha256Hex, isDebugSubject = isDebugSubject)
        } catch (_: Throwable) {
            null
        }
    }
}
