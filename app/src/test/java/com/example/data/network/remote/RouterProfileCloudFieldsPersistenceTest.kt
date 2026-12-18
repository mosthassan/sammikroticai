package com.example.data.network.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.network.NetworkConfig
import com.example.data.network.RouterConnectionProfile
import com.example.data.network.RouterConnectionType
import com.example.data.network.RouterProfilesRepository
import com.example.util.NetworkSecurityHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouterProfileCloudFieldsPersistenceTest {

    @Test
    fun `persists reloads backs up and restores cloud relay fields alongside encrypted passwords`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository.getInstance(context)
        repo.resetForNewTenant()

        val profile = RouterConnectionProfile(
            id = "cloud-profile-1",
            name = "Starlink Main Router",
            connectionType = RouterConnectionType.IP,
            host = "10.0.0.1",
            apiPort = 8729,
            webPort = 443,
            username = "admin",
            password = "StrongRouterPassword#2026",
            isActive = true,
            isDefault = true,
            cloudRouterId = "sam-rtr-0091",
            cloudRelayEndpoint = "wss://eu1-relay.sammikrotik.com",
            cloudTunnelEnabled = true,
            cloudTunnelProtocol = "WIREGUARD",
            routerTlsCertSha256 = "AA:BB:CC:DD"
        )

        repo.saveProfile(profile)
        val reloaded = repo.reloadFromDisk()
        assertNotNull(reloaded)
        assertEquals("sam-rtr-0091", reloaded?.cloudRouterId)
        assertEquals("wss://eu1-relay.sammikrotik.com", reloaded?.cloudRelayEndpoint)
        assertTrue(reloaded?.cloudTunnelEnabled == true)
        assertEquals("WIREGUARD", reloaded?.cloudTunnelProtocol)
        assertEquals("AA:BB:CC:DD", reloaded?.routerTlsCertSha256)
        assertTrue(reloaded?.hasCloudRelayConfig == true)
        assertEquals("StrongRouterPassword#2026", reloaded?.password)

        val backupJson = repo.exportEncryptedBackup()
        assertFalse(backupJson.contains("StrongRouterPassword#2026"))

        repo.resetForNewTenant()
        assertTrue(repo.profiles.value.isEmpty())

        assertTrue(repo.restoreEncryptedBackup(backupJson))
        val restored = repo.profiles.value.firstOrNull()
        assertNotNull(restored)
        assertEquals("sam-rtr-0091", restored?.cloudRouterId)
        assertEquals("wss://eu1-relay.sammikrotik.com", restored?.cloudRelayEndpoint)
        assertTrue(restored?.cloudTunnelEnabled == true)
        assertEquals("WIREGUARD", restored?.cloudTunnelProtocol)
        assertEquals("AA:BB:CC:DD", restored?.routerTlsCertSha256)
        assertEquals("StrongRouterPassword#2026", restored?.password)
    }

    @Test
    fun `hardening script preserves api-ssl for management and tunnel subnets by default`() {
        val config = NetworkConfig(
            networkName = "TestNet",
            approvedSubnet = "10.10.0.0/16"
        )
        val defaultScript = NetworkSecurityHelper.generateRouterOsHardeningScript(
            config = config,
            options = NetworkSecurityHelper.SecurityOptions()
        )
        assertTrue(defaultScript.contains("/ip service set api-ssl disabled=no address=\"10.10.0.0/16,100.96.0.0/16\""))
        assertTrue(defaultScript.contains("/ip service set telnet disabled=yes"))

        val strictDisableScript = NetworkSecurityHelper.generateRouterOsHardeningScript(
            config = config,
            options = NetworkSecurityHelper.SecurityOptions(preserveCloudTunnelApi = false)
        )
        assertTrue(strictDisableScript.contains("/ip service set api-ssl disabled=yes"))
    }

    @Test
    fun `respects isRememberPassword when persisting router credentials across reloads`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = RouterProfilesRepository.getInstance(context)
        repo.resetForNewTenant()

        val remembered = RouterConnectionProfile(
            id = "p-remember",
            name = "Saved Cloud Router",
            connectionType = RouterConnectionType.CLOUD,
            host = "rtr-remember",
            username = "admin",
            password = "MyRememberedPass#1",
            isRememberPassword = true,
            isActive = true,
            cloudRouterId = "rtr-remember",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )
        val transient = RouterConnectionProfile(
            id = "p-forget",
            name = "Transient Router",
            connectionType = RouterConnectionType.CLOUD,
            host = "rtr-forget",
            username = "tech",
            password = "DoNotPersistPassword",
            isRememberPassword = false,
            isActive = false,
            cloudRouterId = "rtr-forget",
            cloudRelayEndpoint = "wss://relay.samtecai.com",
            cloudTunnelEnabled = true
        )

        repo.saveProfile(remembered)
        repo.saveProfile(transient)
        repo.reloadFromDisk()

        val loadedRemembered = repo.profiles.value.first { it.id == "p-remember" }
        val loadedTransient = repo.profiles.value.first { it.id == "p-forget" }

        assertEquals("MyRememberedPass#1", loadedRemembered.password)
        assertEquals("", loadedTransient.password)
        assertEquals("rtr-forget", loadedTransient.cloudRouterId)
        assertEquals("wss://relay.samtecai.com", loadedTransient.cloudRelayEndpoint)
    }
}
