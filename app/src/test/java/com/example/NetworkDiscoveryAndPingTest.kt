package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceSaveResult
import com.example.data.network.DeviceStatus
import com.example.data.network.MikrotikApiClient
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.network.RouterNeighborDevice
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkDiscoveryAndPingTest {

    private fun testClient(): MikrotikApiClient = MikrotikApiClient(
        host = "10.0.0.1",
        apiPort = 8728,
        username = "admin",
        password = ""
    )

    @Test
    fun testParseRouterOsRttMsFormats() {
        val client = testClient()
        assertEquals(2.0, client.parseRouterOsRttMs("2ms") ?: -1.0, 0.001)
        assertEquals(14.0, client.parseRouterOsRttMs("14ms") ?: -1.0, 0.001)
        assertEquals(0.8, client.parseRouterOsRttMs("840us") ?: -1.0, 0.001)
        assertEquals(2.4, client.parseRouterOsRttMs("2ms415us") ?: -1.0, 0.001)
        assertEquals(1200.0, client.parseRouterOsRttMs("1s200ms") ?: -1.0, 0.001)
        assertEquals(0.0, client.parseRouterOsRttMs("0ms") ?: -1.0, 0.001)
        assertEquals(0.1, client.parseRouterOsRttMs("5us") ?: -1.0, 0.001)
        assertNull(client.parseRouterOsRttMs(null))
        assertNull(client.parseRouterOsRttMs("   "))
    }

    @Test
    fun testParsePingSentencesSuccessAndTimeout() {
        val client = testClient()

        val replyRows = listOf(
            mapOf("seq" to "0", "host" to "10.0.0.94", "time" to "2ms100us", "ttl" to "64", "sent" to "1", "received" to "1"),
            mapOf("seq" to "1", "host" to "10.0.0.94", "time" to "4ms200us", "ttl" to "64", "sent" to "2", "received" to "2", "min-rtt" to "2ms100us", "avg-rtt" to "3ms150us", "max-rtt" to "4ms200us")
        )
        val success = client.parsePingSentences("10.0.0.94", replyRows, defaultSent = 2)
        assertEquals(2, success.sentCount)
        assertEquals(2, success.receivedCount)
        assertEquals(3.2, success.avgRttMs ?: -1.0, 0.001)
        assertEquals(2.1, success.minRttMs ?: -1.0, 0.001)
        assertEquals(4.2, success.maxRttMs ?: -1.0, 0.001)

        val timeoutRows = listOf(
            mapOf("seq" to "0", "host" to "10.0.0.250", "status" to "timeout", "sent" to "1", "received" to "0"),
            mapOf("seq" to "1", "host" to "10.0.0.250", "status" to "timeout", "sent" to "2", "received" to "0")
        )
        val timeout = client.parsePingSentences("10.0.0.250", timeoutRows, defaultSent = 2)
        assertEquals(2, timeout.sentCount)
        assertEquals(0, timeout.receivedCount)
        assertNull(timeout.avgRttMs)

        val empty = client.parsePingSentences("10.0.0.251", emptyList(), defaultSent = 2)
        assertEquals(0, empty.receivedCount)
        assertNull(empty.avgRttMs)
    }

    @Test
    fun testParseNeighborRowsExtractsRouterOsFields() {
        val client = testClient()
        val raw = listOf(
            mapOf(
                ".id" to "*1",
                "identity" to "Sector-North",
                "address" to "10.0.0.94",
                "mac-address" to "4C:5E:0C:11:22:33",
                "platform" to "MikroTik",
                "board" to "RB912UAG-5HPnD",
                "interface" to "ether2-Sectors",
                "uptime" to "4d12h15m",
                "version" to "6.49.10"
            ),
            mapOf(
                ".id" to "*2",
                "identity" to "",
                "address4" to "10.0.0.106",
                "mac-address" to "78:8A:20:AA:BB:CC",
                "platform" to "Ubiquiti",
                "system-description" to "PowerBeam 5AC Gen2",
                "interface" to "bridge1"
            ),
            mapOf("identity" to "", "address" to "", "mac-address" to "")
        )

        val parsed = client.parseNeighborRows(raw)
        assertEquals(2, parsed.size)
        assertEquals("Sector-North", parsed[0].identity)
        assertEquals("10.0.0.94", parsed[0].ipAddress)
        assertEquals("4C:5E:0C:11:22:33", parsed[0].macAddress)
        assertEquals("MikroTik", parsed[0].platform)
        assertEquals("RB912UAG-5HPnD", parsed[0].board)
        assertEquals("ether2-Sectors", parsed[0].interfaceName)
        assertEquals("4d12h15m", parsed[0].uptime)
        assertEquals("6.49.10", parsed[0].version)

        assertEquals("PowerBeam 5AC Gen2", parsed[1].identity)
        assertEquals("10.0.0.106", parsed[1].ipAddress)
    }

    @Test
    fun testParseArpRowsInitializesUncheckedWithoutFakeLatency() {
        val client = testClient()
        val raw = listOf(
            mapOf(
                ".id" to "*A1",
                "address" to "10.0.0.44",
                "mac-address" to "AA:BB:CC:DD:EE:FF",
                "interface" to "bridge-hotspot",
                "comment" to "AP-East",
                "complete" to "true",
                "dynamic" to "true"
            ),
            mapOf(
                ".id" to "*A2",
                "address" to "10.0.0.45",
                "mac-address" to "",
                "interface" to "ether1",
                "status" to "failed"
            )
        )

        val parsed = client.parseArpRows(raw)
        assertEquals(2, parsed.size)
        assertEquals("AP-East", parsed[0].name)
        assertEquals(DeviceStatus.UNCHECKED, parsed[0].status)
        assertNull(parsed[0].pingLatencyMs)
        assertEquals("لم يُفحص بعد", parsed[0].lastCheckedTime)
        assertEquals("مكتمل · ديناميكي", parsed[0].arpStatusText)

        assertEquals("10.0.0.45", parsed[1].name)
        assertEquals(DeviceStatus.UNCHECKED, parsed[1].status)
        assertNull(parsed[1].pingLatencyMs)
        assertEquals("فشل (Failed)", parsed[1].arpStatusText)
    }

    @Test
    fun testRepositoryHasNoFakeArpOrFakePingDefaultsAndImportsNeighborsSafely() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = NetworkRepository(context)

        // No hardcoded fake ARP rows before router sync
        assertTrue(repo.arpDiscoveredDevices.value.isEmpty())

        // All seeded devices start UNCHECKED with null latency (never fake 0.8ms)
        assertTrue(repo.devices.value.isNotEmpty())
        assertTrue(repo.devices.value.all { it.status == DeviceStatus.UNCHECKED && it.pingLatencyMs == null })

        // Import Neighbor
        val neighbor = RouterNeighborDevice(
            id = "n-1",
            identity = "Sector-Test-North",
            ipAddress = "10.99.88.77",
            macAddress = "11:22:33:44:55:66",
            platform = "MikroTik",
            board = "LHG 5",
            interfaceName = "ether3",
            uptime = "2d3h",
            version = "7.15"
        )
        val firstImport = repo.importFromNeighbor(neighbor)
        assertTrue(firstImport is DeviceSaveResult.Success)
        val saved = (firstImport as DeviceSaveResult.Success).device
        assertEquals(DeviceStatus.UNCHECKED, saved.status)
        assertNull(saved.pingLatencyMs)
        assertEquals("مستورد من الجيران", saved.source)

        // Importing same neighbor IP again must detect conflict
        val duplicateImport = repo.importFromNeighbor(neighbor)
        assertTrue(duplicateImport is DeviceSaveResult.IpConflict)

        // Pinging when no active router is reachable must return OFFLINE with null latency, never fake latency
        val pinged: NetworkDevice = repo.pingDevice(saved)
        assertNotNull(pinged)
        assertEquals(DeviceStatus.OFFLINE, pinged.status)
        assertNull(pinged.pingLatencyMs)
    }
}
