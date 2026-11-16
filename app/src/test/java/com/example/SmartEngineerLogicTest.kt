package com.example

import com.example.data.network.AuditSeverity
import com.example.data.network.RouterHealthAuditReport
import com.example.data.network.RouterOsMajorVersion
import com.example.data.network.SmartEngineerLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartEngineerLogicTest {

    @Test
    fun parseRouterOsMajorVersion_distinguishesV6AndV7() {
        assertEquals(RouterOsMajorVersion.V6, RouterOsMajorVersion.parse("6.49.10 (long-term)"))
        assertEquals(RouterOsMajorVersion.V7, RouterOsMajorVersion.parse("7.14.3 (stable)"))
        assertEquals(RouterOsMajorVersion.V7, RouterOsMajorVersion.parse("RouterOS v7.16"))
        assertEquals(RouterOsMajorVersion.UNKNOWN, RouterOsMajorVersion.parse("MikroTik"))
    }

    @Test
    fun isExhaustedHotspotUser_detectsBytesOutLimitAndProtectsActiveUsers() {
        val exhaustedByBytesOut = mapOf(
            ".id" to "*1A",
            "name" to "user101",
            "bytes-out" to "104857600",
            "limit-bytes-out" to "104857600",
            "disabled" to "false"
        )
        assertTrue(SmartEngineerLogic.isExhaustedHotspotUser(exhaustedByBytesOut, emptySet()))
        // Currently active users must never be marked for deletion
        assertFalse(SmartEngineerLogic.isExhaustedHotspotUser(exhaustedByBytesOut, setOf("user101")))

        val healthyUser = mapOf(
            ".id" to "*1B",
            "name" to "user102",
            "bytes-out" to "5242880",
            "limit-bytes-out" to "104857600",
            "disabled" to "false"
        )
        assertFalse(SmartEngineerLogic.isExhaustedHotspotUser(healthyUser, emptySet()))

        val defaultTrial = mapOf(
            ".id" to "*1C",
            "name" to "default-trial",
            "disabled" to "true"
        )
        assertFalse(SmartEngineerLogic.isExhaustedHotspotUser(defaultTrial, emptySet()))
    }

    @Test
    fun subnetMatcher_flagsForeignIpsOutsideRouterSubnets() {
        val cidrs = listOf("192.168.88.1/24", "10.10.0.1/16")
        assertTrue(SmartEngineerLogic.isIpInAnySubnet("192.168.88.55", cidrs))
        assertTrue(SmartEngineerLogic.isIpInAnySubnet("10.10.200.4", cidrs))
        assertFalse(SmartEngineerLogic.isIpInAnySubnet("192.168.1.1", cidrs))
        assertFalse(SmartEngineerLogic.isIpInAnySubnet("169.254.12.9", cidrs))
    }

    @Test
    fun detectInvalid1970Clock_matchesV6AndV7Formats() {
        assertTrue(SmartEngineerLogic.detectInvalid1970Clock("jan/01/1970"))
        assertTrue(SmartEngineerLogic.detectInvalid1970Clock("1970-01-01"))
        assertFalse(SmartEngineerLogic.detectInvalid1970Clock("2026-11-16"))
    }

    @Test
    fun versionAwareCommands_buildValidAsciiRouterOsCommandsForV6AndV7() {
        val v7Queue = SmartEngineerLogic.buildAntiBufferbloatQueueTypeCommand(RouterOsMajorVersion.V7)
        val v6Queue = SmartEngineerLogic.buildAntiBufferbloatQueueTypeCommand(RouterOsMajorVersion.V6)
        assertTrue(v7Queue.contains("=kind=fq-codel"))
        assertTrue(v6Queue.contains("=kind=sfq"))

        val v7Ntp = SmartEngineerLogic.buildNtpClientSetCommand(RouterOsMajorVersion.V7, emptyList())
        val v6Ntp = SmartEngineerLogic.buildNtpClientSetCommand(
            RouterOsMajorVersion.V6,
            listOf("216.239.35.0", "162.159.200.1")
        )
        assertTrue(v7Ntp.any { it.startsWith("=servers=") })
        assertTrue(v6Ntp.contains("=primary-ntp=216.239.35.0"))
        assertTrue(v6Ntp.contains("=secondary-ntp=162.159.200.1"))

        val v7MultiWan = SmartEngineerLogic.buildMultiWanCommands(
            majorVersion = RouterOsMajorVersion.V7,
            wan1 = "ether1",
            wan2 = "ether2",
            gateway1 = "192.168.1.1",
            gateway2 = "192.168.2.1"
        )
        val v6MultiWan = SmartEngineerLogic.buildMultiWanCommands(
            majorVersion = RouterOsMajorVersion.V6,
            wan1 = "ether1",
            wan2 = "ether2",
            gateway1 = "192.168.1.1",
            gateway2 = "192.168.2.1"
        )
        assertTrue(v7MultiWan.any { it.firstOrNull() == "/routing/table/add" })
        assertFalse(v6MultiWan.any { it.firstOrNull() == "/routing/table/add" })
        assertTrue(v7MultiWan.any { cmd -> cmd.contains("=routing-table=to_WAN1") })
        assertTrue(v6MultiWan.any { cmd -> cmd.contains("=routing-mark=to_WAN1") })
        assertTrue((v7MultiWan + v6MultiWan).flatten().all { word -> word.all { ch -> ch.code in 0x20..0x7E } })
    }

    @Test
    fun auditReport_autoFixableAndMetricsComputeCorrectSeverity() {
        val report = RouterHealthAuditReport(
            routerHost = "10.0.0.1",
            boardName = "RB4011iGS+",
            routerOsVersionRaw = "7.14.3",
            majorVersion = RouterOsMajorVersion.V7,
            cpuLoadPercent = 35,
            ramUsedPercent = 42,
            ramUsedMb = 420f,
            ramTotalMb = 1024f,
            uptime = "3d12h",
            totalHotspotUsers = 500,
            activeHotspotUsers = 40,
            exhaustedHotspotUsersCount = 120,
            exhaustedUserIds = listOf("*1", "*2"),
            ntpEnabled = false,
            ntpStatus = "stopped",
            routerClockDate = "1970-01-01",
            routerClockTime = "00:02:11",
            routerTimeZone = "manual",
            isClockInvalid1970 = true,
            insecureEnabledServices = listOf("telnet", "www"),
            rogueDhcpServers = emptyList(),
            foreignSubnetIps = emptyList(),
            localSubnets = listOf("10.0.0.1/24")
        )
        assertTrue(report.hasAutoFixableIssues)
        assertEquals(AuditSeverity.CRITICAL, report.overallSeverity)
        assertEquals(4, report.toMetricItems().size)
    }
}
