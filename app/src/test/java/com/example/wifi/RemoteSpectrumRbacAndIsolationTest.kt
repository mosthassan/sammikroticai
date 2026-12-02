package com.example.wifi

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.data.auth.TenantIsolationManager
import com.example.data.local.AppDatabase
import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import com.example.data.wifi.WifiBand
import com.example.data.wifi.remote.RemoteNoiseFloorSnapshot
import com.example.data.wifi.remote.RemoteScanTarget
import com.example.data.wifi.remote.RemoteScanTransportPath
import com.example.data.wifi.remote.RemoteSpectrumProvider
import com.example.data.wifi.remote.RemoteSpectrumResult
import com.example.data.wifi.remote.RemoteSpectrumSessionCache
import com.example.util.DataJsonHelper
import com.example.util.RouterCredentialsCryptoHelper
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemoteSpectrumRbacAndIsolationTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    AppDatabase.installTriggers(db)
                    AppDatabase.seedDefaultData(db)
                }
            })
            .build()
        RemoteSpectrumSessionCache.clearAll()
    }

    @After
    fun tearDown() {
        RemoteSpectrumSessionCache.clearAll()
        db.close()
    }

    @Test
    fun `RBAC restricts remote spectrum exclusively to NETWORK_OWNER`() = runTest {
        assertTrue(RoleAccessPolicy.canAccessRemoteSpectrum(AppUserRole.NETWORK_OWNER))
        assertFalse(RoleAccessPolicy.canAccessRemoteSpectrum(AppUserRole.DISTRIBUTOR_AGENT))
        assertFalse(RoleAccessPolicy.canAccessRemoteSpectrum(AppUserRole.POS_MERCHANT))

        val target = RemoteScanTarget(
            id = "dev_test",
            displayName = "Sector 1",
            ipAddress = "192.168.88.10",
            vendor = DeviceVendorProtocol.MIKROTIK_ROUTEROS,
            deviceType = DeviceType.ACCESS_POINT,
            managementPort = 8728,
            webManagementPort = 80,
            preferredInterface = "wlan1",
            username = "admin",
            hasStoredPassword = true
        )

        val agentResult = RemoteSpectrumProvider.scanRemoteDevice(
            target = target,
            band = WifiBand.BAND_2_4_GHZ,
            activeRole = AppUserRole.DISTRIBUTOR_AGENT
        )
        assertTrue(agentResult.isFailure)
        assertTrue(agentResult.exceptionOrNull() is SecurityException)

        val posResult = RemoteSpectrumProvider.scanRemoteDevice(
            target = target,
            band = WifiBand.BAND_5_GHZ,
            activeRole = AppUserRole.POS_MERCHANT
        )
        assertTrue(posResult.isFailure)
        assertTrue(posResult.exceptionOrNull() is SecurityException)
    }

    @Test
    fun `device password is encrypted locally via RouterCredentialsCryptoHelper and NEVER stored or exported as plaintext`() = runTest {
        val repo = NetworkRepository(context)
        val secretPwd = "TopSecretApPassword#98765"
        val device = NetworkDevice(
            name = "Kasda KT-5G",
            ipAddress = "192.168.15.20",
            deviceType = DeviceType.ACCESS_POINT,
            vendor = DeviceVendorProtocol.OPENWRT_KASDA,
            credentials = "root",
            password = secretPwd,
            webManagementPort = 8080
        )

        repo.addOrUpdateDevice(device)

        val devicesFile = File(context.filesDir, "network_devices.json")
        assertTrue("network_devices.json should exist", devicesFile.exists())
        val rawOnDisk = devicesFile.readText()
        assertFalse("Plaintext password must NEVER exist in network_devices.json", rawOnDisk.contains(secretPwd))
        assertTrue("Password must be AES-GCM encrypted", rawOnDisk.contains("ENC:v1:"))

        val backupJson = DataJsonHelper.exportDevicesToJson(repo.devices.value, "TestNet")
        assertFalse("Plaintext password must NEVER exist in JSON backup", backupJson.contains(secretPwd))

        // Verify decryption round-trip succeeds locally
        val reloaded = NetworkRepository(context).devices.value.firstOrNull { it.ipAddress == "192.168.15.20" }
        assertEquals(secretPwd, reloaded?.password)
        assertEquals(8080, reloaded?.webManagementPort)
        assertTrue(RouterCredentialsCryptoHelper.isEncrypted(RouterCredentialsCryptoHelper.encrypt(secretPwd)))
    }

    @Test
    fun `TenantIsolationManager wipes RemoteSpectrumSessionCache on sign out or tenant switch`() = runBlocking {
        val sample = RemoteSpectrumResult(
            targetId = "dev_tenant_a",
            band = WifiBand.BAND_5_GHZ,
            accessPoints = emptyList(),
            noiseFloor = RemoteNoiseFloorSnapshot(
                deviceName = "Tenant A Sector",
                vendor = DeviceVendorProtocol.UBIQUITI_AIROS,
                interfaceName = "ath0",
                band = WifiBand.BAND_5_GHZ,
                noiseFloorDbm = -92,
                transportPath = RemoteScanTransportPath.DIRECT_LAN_HTTP
            )
        )
        RemoteSpectrumSessionCache.put(sample)
        assertEquals(1, RemoteSpectrumSessionCache.size())

        val repo = NetworkRepository(context)
        TenantIsolationManager.wipeLocalTenantWorkspace(
            context = context,
            db = db,
            networkRepository = repo,
            clearActiveBinding = true
        )

        assertEquals(0, RemoteSpectrumSessionCache.size())
        assertNull(RemoteSpectrumSessionCache.get("dev_tenant_a", WifiBand.BAND_5_GHZ))
    }
}
