package com.example

import com.example.data.network.BridgeHostEntry
import com.example.data.network.DiagnosticCategory
import com.example.data.network.DiagnosticSeverity
import com.example.data.network.InterfaceBroadcastStat
import com.example.data.network.MacPortObservation
import com.example.data.network.NetworkDiagnosticSnapshot
import com.example.data.network.NetworkDiagnosticsSnapshotStore
import com.example.data.network.OuiVendorLookup
import com.example.data.network.ReadOnlyRouterCommandExecutor
import com.example.data.network.SafeNetworkDiagnosticsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class NetworkDiagnosticsUnitTest {

    @Test
    fun strictMacFlapping_ignoresSingleRoamingAToB_andDetectsTrueLoopAToBToA() {
        val engine = SafeNetworkDiagnosticsEngine()
        val now = 1_760_000_030_000L

        // Case 1: Normal client roaming between two sectors (ether2 -> ether3) -> MUST NOT alert
        val roamingObservations = listOf(
            MacPortObservation("C8:3A:35:11:22:33", "ether2", now - 20_000L),
            MacPortObservation("C8:3A:35:11:22:33", "ether2", now - 15_000L),
            MacPortObservation("C8:3A:35:11:22:33", "ether3", now - 5_000L)
        )
        val roamingFlaps = engine.detectStrictMacFlapping(roamingObservations)
        assertTrue("Single A->B roaming must NOT trigger a loop alarm", roamingFlaps.isEmpty())

        // Case 2: Repeated back-and-forth oscillation (ether2 -> ether4 -> ether2) within 30s -> CONFIRMED LOOP
        val loopObservations = listOf(
            MacPortObservation("14:CC:20:AA:BB:CC", "ether2", now - 22_000L),
            MacPortObservation("14:CC:20:AA:BB:CC", "ether4", now - 12_000L),
            MacPortObservation("14:CC:20:AA:BB:CC", "ether2", now - 2_000L)
        )
        val loopFlaps = engine.detectStrictMacFlapping(loopObservations)
        assertEquals(1, loopFlaps.size)
        val flap = loopFlaps.first()
        assertEquals("14:CC:20:AA:BB:CC", flap.macAddress)
        assertEquals("TP-Link", flap.vendor)
        assertEquals(listOf("ether2", "ether4"), flap.ports)
        assertEquals(2, flap.transitionCount)
        assertTrue(flap.sequenceSummary.contains("ether2"))
        assertTrue(flap.sequenceSummary.contains("ether4"))
    }

    @Test
    fun broadcastStormDetection_detectsSevereStormAndAbnormalBaselineSpike() {
        val engine = SafeNetworkDiagnosticsEngine()

        val rawInterfaces = listOf(
            mapOf("name" to "ether1-wan", "running" to "true", "rx-broadcast" to "100", "tx-broadcast" to "100"),
            mapOf("name" to "ether2-sector1", "running" to "true", "rx-broadcast" to "4000", "tx-broadcast" to "500"),
            mapOf("name" to "ether3-sector2", "running" to "true", "rx-broadcast" to "1200", "tx-broadcast" to "200")
        )
        val prevPackets = mapOf(
            "ether1-wan" to 150L,
            "ether2-sector1" to 1500L, // +3000 packets in 15s = 200 pps -> CRITICAL severe storm
            "ether3-sector2" to 500L   // +900 packets in 15s = 60 pps vs 10 pps baseline (6x) -> WARNING spike
        )

        val stats = engine.parseInterfaceBroadcastStats(
            rawInterfaces = rawInterfaces,
            previousPacketsByInterface = prevPackets,
            elapsedSeconds = 15L
        )
        val findings = engine.detectBroadcastStorms(
            currentStats = stats,
            baselinePpsByInterface = mapOf(
                "ether1-wan" to 5L,
                "ether2-sector1" to 12L,
                "ether3-sector2" to 10L
            )
        )

        assertEquals(2, findings.size)
        val severe = findings.first { it.affectedPort == "ether2-sector1" }
        assertEquals(DiagnosticCategory.BROADCAST_STORM, severe.category)
        assertEquals(DiagnosticSeverity.CRITICAL, severe.severity)
        assertTrue(severe.titleAr.contains("200"))

        val spike = findings.first { it.affectedPort == "ether3-sector2" }
        assertEquals(DiagnosticCategory.BROADCAST_STORM, spike.category)
        assertEquals(DiagnosticSeverity.WARNING, spike.severity)
    }

    @Test
    fun ouiVendorLookup_resolvesMajorMarketVendorsAndNormalizesFormats() {
        assertEquals("MikroTik", OuiVendorLookup.lookupVendor("4c:5e:0c:12:34:56"))
        assertEquals("Ubiquiti", OuiVendorLookup.lookupVendor("78-8A-20-AA-BB-CC"))
        assertEquals("TP-Link", OuiVendorLookup.lookupVendor("14cc.2011.2233"))
        assertEquals("Huawei", OuiVendorLookup.lookupVendor("00:E0:FC:01:02:03"))
        assertEquals("Tenda", OuiVendorLookup.lookupVendor("C8:3A:35:99:88:77"))
        assertEquals("Totolink", OuiVendorLookup.lookupVendor("78:44:76:11:22:33"))
        assertEquals("D-Link", OuiVendorLookup.lookupVendor("1C:7E:E5:44:55:66"))
        assertEquals("Netis", OuiVendorLookup.lookupVendor("04:8D:38:77:88:99"))
        assertEquals("Ruijie", OuiVendorLookup.lookupVendor("58:69:6C:10:20:30"))
        assertEquals("Xiaomi", OuiVendorLookup.lookupVendor("28:6C:07:AA:BB:CC"))
        assertEquals("Cisco", OuiVendorLookup.lookupVendor("00:00:0C:11:22:33"))
        assertEquals("Cambium", OuiVendorLookup.lookupVendor("00:04:56:44:55:66"))
        assertEquals(OuiVendorLookup.UNKNOWN_VENDOR_AR, OuiVendorLookup.lookupVendor("02:FF:EE:11:22:33"))
    }

    @Test
    fun nativeRogueDhcpDetector_pinpointsExactPortViaBridgeHosts_andSuggestsEnableWhenUnconfigured() {
        val engine = SafeNetworkDiagnosticsEngine()

        // 1. Unconfigured dhcp-server alert -> INFO finding with copyable manual command
        val (configuredEmpty, emptyFindings) = engine.analyzeRogueDhcp(emptyList(), emptyList())
        assertFalse(configuredEmpty)
        assertEquals(1, emptyFindings.size)
        assertEquals(DiagnosticCategory.DHCP_ALERT_INACTIVE, emptyFindings.first().category)
        assertTrue(emptyFindings.first().copyableCommand.orEmpty().contains("/ip dhcp-server alert add"))

        // 2. Rogue TP-Link router detected on bridge1, pinpointed to ether5 via bridge host table
        val alerts = listOf(
            mapOf("interface" to "bridge1", "unknown-server" to "14:CC:20:DE:AD:BE", "disabled" to "false")
        )
        val hosts = listOf(
            BridgeHostEntry(macAddress = "14:CC:20:DE:AD:BE", onInterface = "ether5-tower-south", bridge = "bridge1")
        )
        val (configured, rogueFindings) = engine.analyzeRogueDhcp(alerts, hosts)
        assertTrue(configured)
        assertEquals(1, rogueFindings.size)
        val rogue = rogueFindings.first()
        assertEquals(DiagnosticCategory.ROGUE_DHCP, rogue.category)
        assertEquals(DiagnosticSeverity.CRITICAL, rogue.severity)
        assertEquals("ether5-tower-south", rogue.affectedPort)
        assertTrue(rogue.suspectDeviceAr.contains("TP-Link"))
        assertTrue(rogue.whereLocationAr.contains("ether5-tower-south"))
    }

    @Test
    fun snapshotDiffAndRollingBufferStore_computeExactDeltasAndCapAt24Snapshots() {
        val tempDir: File = Files.createTempDirectory("net_diag_test").toFile()
        try {
            val store = NetworkDiagnosticsSnapshotStore(tempDir)
            val engine = SafeNetworkDiagnosticsEngine(store)

            val baseline = NetworkDiagnosticSnapshot(
                id = "snap_base",
                routerHost = "192.168.88.1",
                capturedAtMillis = 1_760_000_000_000L,
                cpuLoadPercent = 20,
                healthScore = 100,
                neighborCount = 2,
                dhcpLeaseCount = 40,
                macToPortMap = mapOf(
                    "4C:5E:0C:00:00:01" to "ether2",
                    "78:8A:20:00:00:02" to "ether3"
                ),
                broadcastPpsByInterface = mapOf("ether2" to 10L, "ether3" to 8L),
                neighborMacs = setOf("4C:5E:0C:00:00:01", "78:8A:20:00:00:02"),
                isHealthyBaseline = true
            )

            val current = NetworkDiagnosticSnapshot(
                id = "snap_now",
                routerHost = "192.168.88.1",
                capturedAtMillis = 1_760_000_060_000L,
                cpuLoadPercent = 45,
                healthScore = 65,
                neighborCount = 2,
                dhcpLeaseCount = 52,
                macToPortMap = mapOf(
                    "4C:5E:0C:00:00:01" to "ether4", // Moved from ether2 -> ether4
                    "C8:3A:35:00:00:03" to "ether5"  // New Tenda device on ether5 (78:8A:20 disappeared)
                ),
                broadcastPpsByInterface = mapOf("ether2" to 12L, "ether3" to 80L), // ether3 jumped 10x
                neighborMacs = setOf("4C:5E:0C:00:00:01", "C8:3A:35:00:00:03"),
                isHealthyBaseline = false
            )

            val diff = engine.computeSnapshotDiff(baseline, current)
            assertTrue(diff.hasChanges)
            assertEquals(1, diff.broadcastSpikes.size)
            assertEquals("ether3", diff.broadcastSpikes.first().interfaceName)
            assertEquals(1, diff.newDevices.size)
            assertEquals("C8:3A:35:00:00:03", diff.newDevices.first().macAddress)
            assertEquals("ether5", diff.newDevices.first().currentPort)
            assertEquals("Tenda", diff.newDevices.first().vendor)
            assertEquals(1, diff.missingDevices.size)
            assertEquals("78:8A:20:00:00:02", diff.missingDevices.first().macAddress)
            assertEquals(1, diff.movedDevices.size)
            assertEquals("ether2", diff.movedDevices.first().previousPort)
            assertEquals("ether4", diff.movedDevices.first().currentPort)
            assertEquals(12, diff.leaseDelta)

            // Verify rolling buffer caps at 24 snapshots
            for (i in 1..30) {
                store.saveSnapshot(
                    baseline.copy(
                        id = "snap_$i",
                        capturedAtMillis = 1_760_000_000_000L + (i * 15_000L)
                    )
                )
            }
            val stored = store.getSnapshotsForRouter("192.168.88.1")
            assertEquals(NetworkDiagnosticsSnapshotStore.MAX_SNAPSHOTS, stored.size)
            assertEquals("snap_7", stored.first().id)
            assertEquals("snap_30", stored.last().id)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun readOnlySafetyGuardrail_blocksAllMutatingCommands_andCpuGuardAbortsAbove85Percent() {
        val engine = SafeNetworkDiagnosticsEngine()

        // 1. Explicitly forbidden commands MUST throw SecurityException
        val forbiddenCommands = listOf(
            listOf("/interface/disable", "=.id=*1"),
            listOf("/interface/bridge/set", "=dhcp-snooping=yes"),
            listOf("/tool/sniffer/start"),
            listOf("/tool/flood-ping", "=address=192.168.88.1"),
            listOf("/ip/dhcp-server/alert/add", "=interface=bridge1"),
            listOf("/ip/hotspot/user/remove", "=.id=*2")
        )
        for (cmd in forbiddenCommands) {
            try {
                SafeNetworkDiagnosticsEngine.validateReadOnlyCommand(cmd)
                fail("Expected SecurityException for forbidden command: $cmd")
            } catch (_: SecurityException) {
                // Expected guardrail enforcement
            }
        }

        // 2. Full scan dispatches ONLY allowlisted read-only `print` commands
        val executedCommands = mutableListOf<List<String>>()
        val safeExecutor = ReadOnlyRouterCommandExecutor { words ->
            executedCommands.add(words)
            when (words.first()) {
                "/system/resource/print" -> listOf(mapOf("cpu-load" to "25"))
                "/ip/dhcp-server/alert/print" -> listOf(mapOf("interface" to "bridge1", "disabled" to "false"))
                "/interface/bridge/host/print" -> emptyList()
                "/interface/print" -> listOf(mapOf("name" to "ether1", "running" to "true", "rx-broadcast" to "10", "tx-broadcast" to "5"))
                "/ip/neighbor/print" -> emptyList()
                "/ip/arp/print" -> emptyList()
                "/ip/dhcp-server/lease/print" -> emptyList()
                else -> emptyList()
            }
        }
        val (normalReport, _) = engine.runDiagnosticsWithExecutor(safeExecutor, "192.168.88.1")
        assertFalse(normalReport.cpuGuardTriggered)
        assertTrue(executedCommands.isNotEmpty())
        assertTrue(
            "Every executed command must be strictly in ALLOWED_READ_ONLY_COMMANDS",
            executedCommands.all { it.first() in SafeNetworkDiagnosticsEngine.ALLOWED_READ_ONLY_COMMANDS }
        )

        // 3. CPU Guard: when CPU > 85%, abort immediately after `/system/resource/print`
        val highCpuCommands = mutableListOf<List<String>>()
        val highCpuExecutor = ReadOnlyRouterCommandExecutor { words ->
            highCpuCommands.add(words)
            when (words.first()) {
                "/system/resource/print" -> listOf(mapOf("cpu-load" to "91"))
                else -> {
                    fail("Heavy table query should NOT run when CPU > 85%: $words")
                    emptyList()
                }
            }
        }
        val (cpuGuardReport, _) = engine.runDiagnosticsWithExecutor(highCpuExecutor, "192.168.88.1")
        assertTrue(cpuGuardReport.cpuGuardTriggered)
        assertEquals(1, highCpuCommands.size)
        assertEquals("/system/resource/print", highCpuCommands.first().first())
        assertNotNull(cpuGuardReport.findings.firstOrNull { it.category == DiagnosticCategory.ROUTER_CPU_GUARD })
    }
}
