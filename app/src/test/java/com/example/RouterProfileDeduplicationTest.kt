package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.DeviceStatus
import com.example.data.network.RouterConnectMode
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.RouterLinkFilter
import com.example.data.network.RouterLinkMode
import com.example.data.network.RouterProfileDeduplicator
import com.example.data.network.RouterProfilesRepository
import com.example.data.network.remote.NetworkTransportKind
import com.example.data.network.remote.ResolvedRouteKind
import com.example.data.network.remote.SmartAutoRouteResolver
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouterProfileDeduplicationTest {

    private lateinit var context: Context
    private lateinit var repository: RouterProfilesRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        repository = RouterProfilesRepository(context)
        repository.resetForNewTenant()
    }

    @Test
    fun `merges legacy Talqa-Net cloud entry and duplicate IP entry into single DUAL profile`() {
        val cloudTalqa = RouterConnectionProfile(
            id = "id-talqa-cloud",
            name = "Talqa-Net",
            connectionType = RouterConnectionType.CLOUD,
            host = "10.0.0.1",
            apiPort = 8728,
            username = "admin",
            password = "secret-password",
            isRememberPassword = true,
            status = DeviceStatus.ONLINE,
            lastLatencyMs = 4114L,
            lastConnectedAt = 2_000L,
            cloudRouterId = "11111111-2222-3333-4444-a251d6053cec",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        val duplicateIp = RouterConnectionProfile(
            id = "id-talqa-ip",
            name = "10.0.0.1",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            routerMac = "AA:BB:CC:DD:EE:FF",
            apiPort = 8728,
            username = "admin",
            password = "",
            status = DeviceStatus.OFFLINE,
            lastLatencyMs = 12L,
            lastConnectedAt = 1_000L
        )

        val mergedList = RouterProfileDeduplicator.deduplicateProfiles(listOf(cloudTalqa, duplicateIp))
        assertEquals(1, mergedList.size)
        val merged = mergedList.single()
        assertEquals("id-talqa-cloud", merged.id)
        assertEquals("Talqa-Net", merged.name)
        assertEquals("10.0.0.1", merged.effectiveLanHost)
        assertEquals("11111111-2222-3333-4444-a251d6053cec", merged.cloudRouterId)
        assertEquals("wss://relay.samtecai.com", merged.cloudRelayEndpoint)
        assertTrue(merged.cloudTunnelEnabled)
        assertEquals("secret-password", merged.password)
        assertEquals("AA:BB:CC:DD:EE:FF", merged.routerMac)
        assertEquals(DeviceStatus.ONLINE, merged.status)
        assertEquals(RouterLinkMode.DUAL, merged.linkMode)
        assertTrue(merged.connectionPathLabelAr().contains("10.0.0.1:8728"))
        assertTrue(merged.connectionPathLabelAr().contains("عن بُعد"))
    }

    @Test
    fun `matches legacy cloud entry storing cloudRouterId in host`() {
        val cloudId = "22222222-3333-4444-5555-666666666666"
        val legacyCloudOnly = RouterConnectionProfile(
            id = "legacy-cloud",
            name = cloudId,
            connectionType = RouterConnectionType.CLOUD,
            host = cloudId,
            apiPort = 8728,
            username = "admin",
            cloudRouterId = "",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        val updatedWithLan = RouterConnectionProfile(
            id = "new-uuid",
            name = "Main Tower",
            connectionType = RouterConnectionType.CLOUD,
            host = "192.168.88.1",
            apiPort = 8728,
            username = "admin",
            cloudRouterId = cloudId,
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )

        val (list, merged) = RouterProfileDeduplicator.upsertAndMerge(listOf(legacyCloudOnly), updatedWithLan)
        assertEquals(1, list.size)
        assertEquals("Main Tower", merged.name)
        assertEquals("192.168.88.1", merged.effectiveLanHost)
        assertEquals(cloudId, merged.cloudRouterId)
        assertEquals(RouterLinkMode.DUAL, merged.linkMode)
    }

    @Test
    fun `does not merge distinct cloud routers sharing the same default LAN IP`() {
        val routerA = RouterConnectionProfile(
            id = "a",
            name = "Site A",
            connectionType = RouterConnectionType.CLOUD,
            host = "192.168.88.1",
            apiPort = 8728,
            username = "admin",
            cloudRouterId = "aaaaaaaa-1111-2222-3333-444444444444",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        val routerB = RouterConnectionProfile(
            id = "b",
            name = "Site B",
            connectionType = RouterConnectionType.CLOUD,
            host = "192.168.88.1",
            apiPort = 8728,
            username = "admin",
            cloudRouterId = "bbbbbbbb-1111-2222-3333-444444444444",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )

        assertFalse(RouterProfileDeduplicator.areSameRouter(routerA, routerB))
        assertEquals(2, RouterProfileDeduplicator.deduplicateProfiles(listOf(routerA, routerB)).size)
    }

    @Test
    fun `unpair with allowClearCloudConfig clears cloud fields without resurrection`() {
        val paired = RouterConnectionProfile(
            id = "r1",
            name = "Tower 1",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            apiPort = 8728,
            username = "admin",
            password = "pw",
            cloudRouterId = "12345678-1234-1234-1234-1234567890ab",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true,
            cloudTunnelProtocol = "wireguard"
        )
        val cleared = paired.copy(
            cloudRouterId = "",
            cloudTunnelEnabled = false,
            cloudTunnelProtocol = "",
            routerTlsCertSha256 = ""
        )

        val (list, merged) = RouterProfileDeduplicator.upsertAndMerge(
            existingList = listOf(paired),
            incoming = cleared,
            allowClearCloudConfig = true
        )
        assertEquals(1, list.size)
        assertEquals(RouterLinkMode.LOCAL_ONLY, merged.linkMode)
        assertFalse(merged.hasCloudRelayConfig)
        assertEquals("", merged.cloudRouterId)
        assertEquals("pw", merged.password)
    }

    @Test
    fun `link mode labels, status bar text, and filter chips work accurately`() {
        val localOnly = RouterConnectionProfile(
            id = "l",
            name = "Local",
            connectionType = RouterConnectionType.IP,
            host = "172.17.100.1",
            apiPort = 8731
        )
        val cloudOnly = RouterConnectionProfile(
            id = "c",
            name = "Cloud",
            connectionType = RouterConnectionType.CLOUD,
            host = "cccccccc-1111-2222-3333-abcdef123456",
            cloudRouterId = "cccccccc-1111-2222-3333-abcdef123456",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        val dual = RouterConnectionProfile(
            id = "d",
            name = "Dual",
            connectionType = RouterConnectionType.CLOUD,
            host = "10.0.0.1",
            apiPort = 8728,
            cloudRouterId = "dddddddd-1111-2222-3333-fedcba654321",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )

        assertEquals(RouterLinkMode.LOCAL_ONLY, localOnly.linkMode)
        assertEquals("محلي (LAN)", localOnly.linkMode.labelArabic)
        assertEquals("حالة الربط: محلي فقط", localOnly.credentialsBindingStatusAr())
        assertEquals("مسار الاتصال: محلي • 172.17.100.1:8731", localOnly.connectionPathLabelAr())

        assertEquals(RouterLinkMode.CLOUD_ONLY, cloudOnly.linkMode)
        assertEquals("سحابي (عن بُعد)", cloudOnly.linkMode.labelArabic)
        assertEquals("حالة الربط: سحابي فقط", cloudOnly.credentialsBindingStatusAr())
        assertTrue(cloudOnly.connectionPathLabelAr().startsWith("مسار الاتصال: عن بُعد • عبر كلاود SamMikrotik"))

        assertEquals(RouterLinkMode.DUAL, dual.linkMode)
        assertEquals("تلقائي (محلي + عن بُعد)", dual.linkMode.labelArabic)
        assertEquals("حالة الربط: محفوظ تلقائياً (محلي + سحابي)", dual.credentialsBindingStatusAr())

        val all = listOf(localOnly, cloudOnly, dual)
        assertEquals(3, all.count { RouterLinkFilter.ALL.matches(it) })
        assertEquals(listOf("l", "d"), all.filter { RouterLinkFilter.LOCAL.matches(it) }.map { it.id })
        assertEquals(listOf("c", "d"), all.filter { RouterLinkFilter.CLOUD.matches(it) }.map { it.id })
    }

    @Test
    fun `repository deduplicates on save and restoreEncryptedBackup`() = runTest {
        val local = RouterConnectionProfile(
            id = "loc-1",
            name = "10.0.0.1",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            apiPort = 8728,
            username = "admin",
            password = "my-secret"
        )
        val cloudUpgrade = RouterConnectionProfile(
            id = "new-cloud-id",
            name = "Talqa-Net",
            connectionType = RouterConnectionType.CLOUD,
            host = "10.0.0.1",
            apiPort = 8728,
            username = "admin",
            cloudRouterId = "eeeeeeee-1111-2222-3333-444444444444",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )

        repository.saveAndMergeProfile(local)
        val merged = repository.saveAndMergeProfile(cloudUpgrade)
        assertEquals(1, repository.profiles.value.size)
        assertEquals("loc-1", merged.id)
        assertEquals("Talqa-Net", merged.name)
        assertEquals("my-secret", merged.password)
        assertEquals(RouterLinkMode.DUAL, merged.linkMode)

        val backupJson = repository.exportEncryptedBackup()
        repository.resetForNewTenant()
        assertTrue(repository.restoreEncryptedBackup(backupJson))
        assertEquals(1, repository.profiles.value.size)
        assertEquals(RouterLinkMode.DUAL, repository.profiles.value.single().linkMode)
    }

    @Test
    fun `SmartAutoRouteResolver respects AUTO_PREFER_LAN, LOCAL_ONLY, and CLOUD_ONLY on DUAL profile`() {
        val dual = RouterConnectionProfile(
            id = "dual-1",
            name = "Talqa-Net",
            connectionType = RouterConnectionType.CLOUD,
            host = "10.0.0.1",
            apiPort = 8728,
            cloudRouterId = "ffffffff-1111-2222-3333-444444444444",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )

        val probes = AtomicInteger(0)
        var lanOnline = true
        var transport = NetworkTransportKind.WIFI_OR_LAN
        val resolver = SmartAutoRouteResolver(
            transportDetector = { transport to transport.name },
            lanProber = { _, _, _ ->
                probes.incrementAndGet()
                lanOnline
            }
        )

        // Default AUTO keeps explicit CLOUD shortcut
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, resolver.resolveForRouter(dual, connectMode = RouterConnectMode.AUTO).kind)
        assertEquals(0, probes.get())

        // Quick-connect AUTO_PREFER_LAN probes LAN first and picks DIRECT_LAN when reachable
        assertEquals(ResolvedRouteKind.DIRECT_LAN, resolver.resolveForRouter(dual, connectMode = RouterConnectMode.AUTO_PREFER_LAN).kind)
        assertEquals(1, probes.get())

        // AUTO_PREFER_LAN falls back to CLOUD_RELAY when LAN is unreachable
        resolver.clearCache()
        lanOnline = false
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, resolver.resolveForRouter(dual, connectMode = RouterConnectMode.AUTO_PREFER_LAN).kind)

        // Manual CLOUD_ONLY forces CLOUD_RELAY even when LAN is reachable
        resolver.clearCache()
        lanOnline = true
        val beforeCloud = probes.get()
        assertEquals(ResolvedRouteKind.CLOUD_RELAY, resolver.resolveForRouter(dual, connectMode = RouterConnectMode.CLOUD_ONLY).kind)
        assertEquals(beforeCloud, probes.get())

        // Manual LOCAL_ONLY forces DIRECT_LAN even on cellular-only
        transport = NetworkTransportKind.CELLULAR_ONLY
        val forcedLan = resolver.resolveForRouter(dual, connectMode = RouterConnectMode.LOCAL_ONLY)
        assertEquals(ResolvedRouteKind.DIRECT_LAN, forcedLan.kind)
        assertEquals("10.0.0.1", forcedLan.host)
    }

    @Test
    fun `does not merge distinct tower routers sharing LAN IP when routerMac differs`() {
        val towerA = RouterConnectionProfile(
            id = "tower-a",
            name = "10.0.0.1",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            routerMac = "AA:AA:AA:AA:AA:01",
            apiPort = 8728,
            username = "admin",
            password = "same-password"
        )
        val towerB = RouterConnectionProfile(
            id = "tower-b",
            name = "10.0.0.1",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            routerMac = "BB:BB:BB:BB:BB:02",
            apiPort = 8728,
            username = "admin",
            password = "same-password"
        )
        assertFalse(RouterProfileDeduplicator.areSameRouter(towerA, towerB))
        assertEquals(2, RouterProfileDeduplicator.deduplicateProfiles(listOf(towerA, towerB)).size)
    }

    @Test
    fun `does not auto-merge single-sided cloudRouterId with different custom names or passwords`() {
        val localTower = RouterConnectionProfile(
            id = "loc-north",
            name = "برج الشمال",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            apiPort = 8728,
            username = "admin",
            password = "pw1"
        )
        val cloudSouth = RouterConnectionProfile(
            id = "cloud-south",
            name = "برج الجنوب",
            connectionType = RouterConnectionType.CLOUD,
            host = "10.0.0.1",
            apiPort = 8728,
            username = "admin",
            password = "pw1",
            cloudRouterId = "12345678-aaaa-bbbb-cccc-123456789012",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        assertFalse(RouterProfileDeduplicator.areSameRouter(localTower, cloudSouth))

        val cloudDifferentPw = cloudSouth.copy(name = "برج الشمال", password = "pw2")
        assertFalse(RouterProfileDeduplicator.areSameRouter(localTower, cloudDifferentPw))

        val cloudMatchingNameAndPw = cloudSouth.copy(name = "برج الشمال", password = "pw1")
        assertTrue(RouterProfileDeduplicator.areSameRouter(localTower, cloudMatchingNameAndPw))
    }

    @Test
    fun `explicit isRememberPassword false clears stored password and DOMAIN+CLOUD preserves DOMAIN`() {
        val existingDomain = RouterConnectionProfile(
            id = "dom-1",
            name = "Main Domain",
            connectionType = RouterConnectionType.DOMAIN,
            host = "router.example.net",
            apiPort = 8728,
            username = "admin",
            password = "saved-secret",
            isRememberPassword = true
        )
        val incomingCloudForget = existingDomain.copy(
            connectionType = RouterConnectionType.CLOUD,
            password = "",
            isRememberPassword = false,
            cloudRouterId = "99999999-1111-2222-3333-444444444444",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        val merged = RouterProfileDeduplicator.mergeProfiles(
            existing = existingDomain,
            incoming = incomingCloudForget,
            preferIncomingFields = true
        )
        assertEquals("", merged.password)
        assertFalse(merged.isRememberPassword)
        assertEquals(RouterConnectionType.DOMAIN, merged.connectionType)
        assertEquals(RouterLinkMode.DUAL, merged.linkMode)
        assertEquals("router.example.net", merged.effectiveLanHost)
    }
}

