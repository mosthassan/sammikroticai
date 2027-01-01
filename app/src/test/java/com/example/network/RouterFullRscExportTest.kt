package com.example.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.FullRouterRscExportResult
import com.example.data.network.RouterBackupScriptBuilder
import com.example.data.network.RouterRscExportSource
import com.example.data.network.UserManagerVersion
import com.example.util.RouterRscFileExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouterFullRscExportTest {

    @Test
    fun buildRscBackupScript_includesAllComprehensiveRouterOsSectionsAndFiltersDynamicEntries() {
        val script = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "Core-RB5009",
            boardName = "RB5009UG+S+",
            routerOsVersion = "6.49.15",
            host = "192.168.88.1",
            timestampEpochMs = 1_798_820_400_000L, // 2027-01-01 16:20:00 UTC
            ethernets = listOf(mapOf("default-name" to "ether1", "name" to "ether1-WAN", "comment" to "Starlink")),
            vlans = listOf(mapOf("name" to "vlan10-hs", "vlan-id" to "10", "interface" to "bridge-lan")),
            interfaceLists = listOf(mapOf("name" to "WAN"), mapOf("name" to "all", "builtin" to "true")),
            interfaceListMembers = listOf(mapOf("list" to "WAN", "interface" to "ether1-WAN")),
            bridges = listOf(mapOf("name" to "bridge-lan", "protocol-mode" to "rstp")),
            bridgePorts = listOf(mapOf("bridge" to "bridge-lan", "interface" to "ether2")),
            wireguardInterfaces = listOf(mapOf("name" to "wg-sam", "listen-port" to "51820", "private-key" to "WG_PRIV_KEY_123")),
            wireguardPeers = listOf(mapOf("interface" to "wg-sam", "public-key" to "WG_PUB_ABC", "preshared-key" to "WG_PSK_456", "allowed-address" to "100.96.0.1/32")),
            wirelessInterfaces = listOf(mapOf("name" to "wlan1", "ssid" to "TowerA", "wpa2-pre-shared-key" to "WIFI_SECRET_99")),
            ipPools = listOf(mapOf("name" to "hs-pool", "ranges" to "10.10.0.2-10.10.3.254")),
            ipAddresses = listOf(
                mapOf("address" to "10.10.0.1/22", "interface" to "vlan10-hs"),
                mapOf("address" to "172.16.0.2/30", "interface" to "ether1-WAN", "dynamic" to "true")
            ),
            ipRoutes = listOf(
                mapOf("dst-address" to "0.0.0.0/0", "gateway" to "192.168.1.1", "distance" to "1"),
                mapOf("dst-address" to "10.10.0.0/22", "gateway" to "vlan10-hs", "dynamic" to "true")
            ),
            dhcpServers = listOf(mapOf("name" to "dhcp-hs", "interface" to "vlan10-hs", "address-pool" to "hs-pool")),
            dhcpNetworks = listOf(mapOf("address" to "10.10.0.0/22", "gateway" to "10.10.0.1", "dns-server" to "8.8.8.8")),
            dhcpStaticLeases = listOf(
                mapOf("address" to "10.10.0.50", "mac-address" to "AA:BB:CC:DD:EE:01", "comment" to "Sector-1"),
                mapOf("address" to "10.10.0.99", "mac-address" to "AA:BB:CC:DD:EE:99", "dynamic" to "true")
            ),
            dnsSettings = mapOf("servers" to "1.1.1.1,8.8.8.8", "allow-remote-requests" to "yes"),
            firewallFilter = listOf(
                mapOf("chain" to "input", "action" to "accept", "protocol" to "tcp", "dst-port" to "8728", "comment" to "allow-api"),
                mapOf("chain" to "forward", "action" to "passthrough", "dynamic" to "true", "comment" to "dynamic-skip")
            ),
            firewallNat = listOf(mapOf("chain" to "srcnat", "action" to "masquerade", "out-interface" to "ether1-WAN")),
            firewallMangle = listOf(mapOf("chain" to "prerouting", "action" to "mark-packet", "new-packet-mark" to "gaming")),
            firewallRaw = listOf(mapOf("chain" to "prerouting", "action" to "drop", "src-address-list" to "blocklist")),
            firewallAddressLists = listOf(mapOf("list" to "blocklist", "address" to "198.51.100.10")),
            firewallLayer7Protocols = listOf(mapOf("name" to "video-l7", "regexp" to "^.*youtube.*$")),
            queueTypes = listOf(mapOf("name" to "pcq-down", "kind" to "pcq", "pcq-classifier" to "dst-address")),
            simpleQueues = listOf(mapOf("name" to "q-vip", "target" to "10.10.0.50/32", "max-limit" to "10M/10M")),
            queueTrees = listOf(mapOf("name" to "qt-gaming", "parent" to "global", "packet-mark" to "gaming", "max-limit" to "20M")),
            hotspotIpBindings = listOf(mapOf("mac-address" to "AA:BB:CC:DD:EE:01", "address" to "10.10.0.50", "type" to "bypassed")),
            hotspotWalledGarden = listOf(mapOf("dst-host" to "*.samtecai.com", "action" to "allow")),
            hotspotWalledGardenIp = listOf(mapOf("dst-address" to "100.96.0.1", "action" to "allow")),
            pppSecrets = listOf(mapOf("name" to "pppoe-user1", "password" to "PPP_PASS_777", "service" to "pppoe")),
            ipServices = listOf(mapOf("name" to "api", "port" to "8728", "disabled" to "no")),
            systemClock = mapOf("time-zone-name" to "Asia/Aden"),
            ntpClient = mapOf("enabled" to "yes", "servers" to "pool.ntp.org"),
            systemScripts = listOf(mapOf("name" to "daily-check", "source" to ":log info \"ok\"")),
            systemSchedulers = listOf(mapOf("name" to "sched-daily", "interval" to "1d", "on-event" to "daily-check")),
            toolNetwatch = listOf(mapOf("host" to "8.8.8.8", "interval" to "30s")),
            showSensitive = true
        )

        assertTrue(script.contains("/interface vlan"))
        assertTrue(script.contains("vlan-id=\"10\""))
        assertTrue(script.contains("/interface wireguard"))
        assertTrue(script.contains("/interface wireguard peers"))
        assertTrue(script.contains("/ip route"))
        assertTrue(script.contains("dst-address=\"0.0.0.0/0\""))
        assertFalse("Dynamic route must be excluded", script.contains("dst-address=\"10.10.0.0/22\""))
        assertFalse("Dynamic IP address must be excluded", script.contains("172.16.0.2/30"))
        assertTrue(script.contains("/ip dhcp-server lease"))
        assertTrue(script.contains("10.10.0.50"))
        assertFalse("Dynamic DHCP lease must be excluded", script.contains("10.10.0.99"))
        assertTrue(script.contains("/ip firewall filter"))
        assertFalse("Dynamic firewall filter must be excluded", script.contains("dynamic-skip"))
        assertTrue(script.contains("/ip firewall mangle"))
        assertTrue(script.contains("/ip firewall raw"))
        assertTrue(script.contains("/ip firewall address-list"))
        assertTrue(script.contains("/ip firewall layer7-protocol"))
        assertTrue(script.contains("/queue type"))
        assertTrue(script.contains("/queue simple"))
        assertTrue(script.contains("/queue tree"))
        assertTrue(script.contains("/ip hotspot ip-binding"))
        assertTrue(script.contains("/ip hotspot walled-garden"))
        assertTrue(script.contains("/ip hotspot walled-garden ip"))
        assertTrue(script.contains("/system script"))
        assertTrue(script.contains("/system scheduler"))
        assertTrue(script.contains("/tool netwatch"))
        assertTrue(RouterBackupScriptBuilder.countScriptSections(script) >= 25)
    }

    @Test
    fun buildRscBackupScript_redactsSecretsWhenShowSensitiveFalseAndIncludesWhenTrue() {
        val wireguard = listOf(mapOf("name" to "wg0", "private-key" to "SUPER_PRIVATE_WG_KEY"))
        val peers = listOf(mapOf("interface" to "wg0", "public-key" to "PUB_OK", "preshared-key" to "SUPER_PSK_KEY"))
        val wireless = listOf(mapOf("name" to "wlan1", "ssid" to "Net1", "wpa2-pre-shared-key" to "WIFI_WPA2_PASS", "passphrase" to "WIFI_PHRASE"))
        val pppSecrets = listOf(mapOf("name" to "client1", "password" to "PPP_SECRET_PASS"))
        val l2tp = listOf(mapOf("name" to "l2tp-1", "user" to "u1", "password" to "L2TP_PASS", "secret" to "L2TP_SEC"))
        val hotspotUsers = listOf(mapOf("name" to "VOUCHER1", "password" to "V_PASS_99", "profile" to "p1"))

        val hiddenScript = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "SafeRouter",
            boardName = "RB4011",
            routerOsVersion = "7.15",
            host = "192.168.88.1",
            timestampEpochMs = 1_798_820_400_000L,
            wireguardInterfaces = wireguard,
            wireguardPeers = peers,
            wirelessInterfaces = wireless,
            pppSecrets = pppSecrets,
            l2tpClients = l2tp,
            hotspotUsers = hotspotUsers,
            showSensitive = false
        )

        assertFalse(hiddenScript.contains("SUPER_PRIVATE_WG_KEY"))
        assertFalse(hiddenScript.contains("SUPER_PSK_KEY"))
        assertFalse(hiddenScript.contains("WIFI_WPA2_PASS"))
        assertFalse(hiddenScript.contains("WIFI_PHRASE"))
        assertFalse(hiddenScript.contains("PPP_SECRET_PASS"))
        assertFalse(hiddenScript.contains("L2TP_PASS"))
        assertFalse(hiddenScript.contains("L2TP_SEC"))
        assertFalse(hiddenScript.contains("V_PASS_99"))
        assertTrue(hiddenScript.contains("private-key=\"${RouterBackupScriptBuilder.HIDDEN_SECRET_PLACEHOLDER}\""))
        assertTrue(hiddenScript.contains("preshared-key=\"${RouterBackupScriptBuilder.HIDDEN_SECRET_PLACEHOLDER}\""))
        assertTrue(hiddenScript.contains("password=\"${RouterBackupScriptBuilder.HIDDEN_SECRET_PLACEHOLDER}\""))
        assertTrue(hiddenScript.contains("secret=\"${RouterBackupScriptBuilder.HIDDEN_SECRET_PLACEHOLDER}\""))
        assertTrue(hiddenScript.contains("public-key=\"PUB_OK\""))

        val visibleScript = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "SafeRouter",
            boardName = "RB4011",
            routerOsVersion = "7.15",
            host = "192.168.88.1",
            timestampEpochMs = 1_798_820_400_000L,
            wireguardInterfaces = wireguard,
            wireguardPeers = peers,
            wirelessInterfaces = wireless,
            pppSecrets = pppSecrets,
            l2tpClients = l2tp,
            hotspotUsers = hotspotUsers,
            showSensitive = true
        )

        assertTrue(visibleScript.contains("private-key=\"SUPER_PRIVATE_WG_KEY\""))
        assertTrue(visibleScript.contains("preshared-key=\"SUPER_PSK_KEY\""))
        assertTrue(visibleScript.contains("wpa2-pre-shared-key=\"WIFI_WPA2_PASS\""))
        assertTrue(visibleScript.contains("password=\"PPP_SECRET_PASS\""))
        assertTrue(visibleScript.contains("secret=\"L2TP_SEC\""))
        assertFalse(visibleScript.contains(RouterBackupScriptBuilder.HIDDEN_SECRET_PLACEHOLDER))
    }

    @Test
    fun routerRscFileExporter_buildsCleanAsciiFileNameAndPrunesOldCachedFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ts = 1_798_830_000_000L // 2027-01-01 19:00 UTC

        val suggested = RouterRscFileExporter.buildSuggestedFileName("Core / Tower #1 (Main)", ts)
        assertTrue(suggested.startsWith("SamMikrotik_Core_Tower_1_Main_"))
        assertTrue(suggested.endsWith(".rsc"))
        assertTrue("Filename must be strictly ASCII", suggested.matches(Regex("^[A-Za-z0-9._-]+$")))

        val fallbackName = RouterRscFileExporter.buildSuggestedFileName("شبكة السبعين", ts)
        assertEquals("SamMikrotik_Router_20270101_1900.rsc", fallbackName)

        val scriptsDir = File(context.cacheDir, "scripts").apply {
            if (exists()) listFiles()?.forEach { it.delete() }
        }

        val createdFiles = mutableListOf<File>()
        for (i in 1..5) {
            val res = RouterRscFileExporter.createCacheShareFile(
                context = context,
                fileName = "SamMikrotik_Test_00$i.rsc",
                rscContent = "# script $i\n/system identity set name=\"R$i\"\n",
                keepLatest = 3
            )
            assertTrue(res.isSuccess)
            val file = res.getOrThrow()
            file.setLastModified(1_798_830_000_000L + (i * 10_000L))
            createdFiles.add(file)
        }

        val remaining = scriptsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".rsc") }.orEmpty()
        assertEquals("Cache scripts dir must prune to latest 3 files", 3, remaining.size)
        assertTrue(createdFiles.last().exists())
        assertTrue(createdFiles.last().readText(Charsets.UTF_8).contains("name=\"R5\""))
    }

    @Test
    fun fullRouterRscExportResult_andNativeDocumentPreserveLinesCountsAndSource() {
        val rawNative = """
            # jan/01/2027 19:00:00 by RouterOS 7.16
            /interface bridge
            add name=bridge-hs
            /ip firewall filter
            add action=accept chain=input comment="winbox" dst-port=8291 protocol=tcp
        """.trimIndent()

        val doc = RouterBackupScriptBuilder.buildNativeExportDocument(
            identity = "Main-CCR2004",
            boardName = "CCR2004-1G-12S+2XS",
            routerOsVersion = "7.16",
            host = "10.0.0.1",
            timestampEpochMs = 1_798_830_000_000L,
            showSensitive = false,
            nativeExportBody = rawNative,
            includeUserManagerAppendix = true,
            userManagerVersion = UserManagerVersion.V7,
            userManagerProfiles = listOf(mapOf("name" to "Gold-1D", "validity" to "1d")),
            userManagerUsers = listOf(mapOf("name" to "55667788", "password" to "UM_SECRET_1"))
        )

        val result = FullRouterRscExportResult(
            identity = "Main-CCR2004",
            boardName = "CCR2004-1G-12S+2XS",
            routerOsVersion = "7.16",
            host = "10.0.0.1",
            timestampEpochMs = 1_798_830_000_000L,
            source = RouterRscExportSource.NATIVE_EXPORT_FULL,
            showSensitive = false,
            includeUserManagerAppendix = true,
            rscScript = doc,
            sizeBytes = doc.toByteArray(Charsets.UTF_8).size,
            lineCount = doc.lines().size,
            sectionsCount = RouterBackupScriptBuilder.countScriptSections(doc),
            userManagerProfilesCount = 1,
            userManagerUsersCount = 1
        )

        assertEquals(RouterRscExportSource.NATIVE_EXPORT_FULL, result.source)
        assertTrue(result.sizeBytes > rawNative.toByteArray(Charsets.UTF_8).size)
        assertTrue(result.lineCount >= 12)
        assertEquals(4, result.sectionsCount) // bridge, firewall filter, um profile, um user
        assertTrue(result.rscScript.contains("add action=accept chain=input comment=\"winbox\" dst-port=8291 protocol=tcp"))
        assertTrue(result.rscScript.contains("/user-manager profile"))
        assertFalse(result.rscScript.contains("UM_SECRET_1"))
        assertTrue(result.rscScript.contains("password=\"${RouterBackupScriptBuilder.HIDDEN_SECRET_PLACEHOLDER}\""))
    }
}
