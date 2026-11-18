package com.example

import com.example.data.network.LiveTrafficManager
import com.example.util.AppIntegrityGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppHardeningUnitTest {

    @Test
    fun appIntegrityGuard_allowsDebugBuildsEvenWithDebuggerOrDebugCert() {
        val report = AppIntegrityGuard.evaluateIntegrity(
            isReleaseBuild = false,
            isDebuggerAttached = true,
            actualCertSha256 = "AA:BB:CC",
            isDebugCertificateSubject = true,
            expectedCertSha256Allowlist = setOf("112233")
        )
        assertFalse(report.isReleaseBuild)
        assertFalse(report.isCompromised)
        assertTrue(report.signatureValid)
    }

    @Test
    fun appIntegrityGuard_flagsDebuggerInReleaseBuild() {
        val report = AppIntegrityGuard.evaluateIntegrity(
            isReleaseBuild = true,
            isDebuggerAttached = true,
            actualCertSha256 = "AABBCCDD",
            isDebugCertificateSubject = false,
            expectedCertSha256Allowlist = setOf("AABBCCDD")
        )
        assertTrue(report.isCompromised)
        assertTrue(report.debuggerDetected)
    }

    @Test
    fun appIntegrityGuard_flagsDebugCertificateInReleaseBuild() {
        val report = AppIntegrityGuard.evaluateIntegrity(
            isReleaseBuild = true,
            isDebuggerAttached = false,
            actualCertSha256 = "AABBCCDD",
            isDebugCertificateSubject = true,
            expectedCertSha256Allowlist = emptySet()
        )
        assertTrue(report.isCompromised)
        assertFalse(report.signatureValid)
    }

    @Test
    fun appIntegrityGuard_flagsMismatchedSignatureInReleaseBuild() {
        val report = AppIntegrityGuard.evaluateIntegrity(
            isReleaseBuild = true,
            isDebuggerAttached = false,
            actualCertSha256 = "DEADBEEF",
            isDebugCertificateSubject = false,
            expectedCertSha256Allowlist = setOf("CAFEBABE")
        )
        assertTrue(report.isCompromised)
        assertFalse(report.signatureValid)
    }

    @Test
    fun appIntegrityGuard_passesValidReleaseSignatureWithoutDebugger() {
        val report = AppIntegrityGuard.evaluateIntegrity(
            isReleaseBuild = true,
            isDebuggerAttached = false,
            actualCertSha256 = "ca:fe:ba:be",
            isDebugCertificateSubject = false,
            expectedCertSha256Allowlist = setOf("CAFEBABE")
        )
        assertFalse(report.isCompromised)
        assertTrue(report.signatureValid)
        assertEquals("CAFEBABE", report.detectedCertSha256)
    }

    @Test
    fun liveTrafficManager_staysPausedWhenScreenInactiveOrBackgrounded() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val manager = LiveTrafficManager(scope)
            manager.setAuthenticatedState("Connected")
            // Screen inactive by default -> polling must NOT be active
            assertFalse(manager.isPollingActive)

            manager.setMonitoringActive(true)
            manager.setAppForeground(false)
            assertFalse(manager.isPollingActive)

            manager.pauseInterfacePolling()
            assertFalse(manager.isPollingActive)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun hardeningArtifacts_adminSignerRemovedAndR8FullModeConfigured() {
        val projectRoot = resolveProjectRoot()
        val removedSigner = File(projectRoot, "app/src/main/java/com/example/util/AdminLicenseSigner.kt")
        assertFalse("AdminLicenseSigner.kt must be removed from client APK", removedSigner.exists())

        val archivedRef = File(projectRoot, "admin-panel/AdminLicenseSigner.reference.kt")
        assertTrue("AdminLicenseSigner reference should exist in admin-panel/", archivedRef.exists())

        val dupJpg = File(projectRoot, "app/src/main/res/drawable/sammikrotik_ai_logo_1791682432718.jpg")
        val dupPng = File(projectRoot, "app/src/main/res/drawable/ic_sammikrotik_logo.png")
        assertFalse("Duplicate JPG logo must be deleted", dupJpg.exists())
        assertFalse("Duplicate PNG logo must be deleted", dupPng.exists())

        val gradleProps = File(projectRoot, "gradle.properties").readText()
        assertTrue("R8 full mode must be enabled", gradleProps.contains("android.enableR8.fullMode=true"))

        val proguard = File(projectRoot, "app/proguard-rules.pro").readText()
        assertTrue("Repackaging must be enabled", proguard.contains("-repackageclasses 'o'"))
        assertTrue("Allow access modification must be enabled", proguard.contains("-allowaccessmodification"))
        assertFalse("LicenseManager must not be kept un-obfuscated", proguard.contains("-keep class com.example.util.LicenseManager"))
        assertFalse("Domain models must not be broadly kept", proguard.contains("-keep class com.example.domain.model.**"))
    }

    private fun resolveProjectRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return if (File(cwd, "gradle.properties").exists()) cwd else cwd.parentFile ?: cwd
    }
}
