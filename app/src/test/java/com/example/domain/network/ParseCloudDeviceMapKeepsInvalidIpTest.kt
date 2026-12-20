package com.example.domain.network

import com.example.data.network.DeviceType
import com.example.data.network.DeviceVendorProtocol
import com.example.data.network.NetworkDevice
import com.example.data.network.NetworkRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParseCloudDeviceMapKeepsInvalidIpTest {

    @Test
    fun `parseCloudDeviceMap preserves devices with blank or non-IPv4 addresses and only skips empty maps`() {
        val blankIpMap = mapOf<String, Any?>(
            "id" to "dev-blank-ip",
            "name" to "أكسس بدون آي بي",
            "ipAddress" to "",
            "macAddress" to "DC:9F:DB:AA:11:22",
            "vendor" to DeviceVendorProtocol.UBIQUITI_AIROS.name
        )
        val parsedBlank = NetworkRepository.parseCloudDeviceMap(blankIpMap, "uid_test")
        assertNotNull("Device with blank IP must NOT be dropped", parsedBlank)
        assertEquals("dev-blank-ip", parsedBlank?.id)
        assertEquals("أكسس بدون آي بي", parsedBlank?.name)
        assertEquals("", parsedBlank?.ipAddress)
        assertEquals("DC:9F:DB:AA:11:22", parsedBlank?.macAddress)

        val invalidIpMap = mapOf<String, Any?>(
            "id" to "dev-invalid-ip",
            "name" to "لاقط بعنوان غير قياسي",
            "ipAddress" to "999.999.1.1",
            "vendor" to DeviceVendorProtocol.MIKROTIK_ROUTEROS.name
        )
        val parsedInvalid = NetworkRepository.parseCloudDeviceMap(invalidIpMap, "uid_test")
        assertNotNull("Device with invalid IPv4 must NOT be dropped", parsedInvalid)
        assertEquals("dev-invalid-ip", parsedInvalid?.id)
        assertEquals("999.999.1.1", parsedInvalid?.ipAddress)

        val hostnameIpMap = mapOf<String, Any?>(
            "id" to "dev-host-ip",
            "name" to "برج الشرق",
            "ipAddress" to "ap-east.local"
        )
        val parsedHost = NetworkRepository.parseCloudDeviceMap(hostnameIpMap, "uid_test")
        assertNotNull("Device with hostname IP must NOT be dropped", parsedHost)
        assertEquals("ap-east.local", parsedHost?.ipAddress)

        val emptyMap = mapOf<String, Any?>("notes" to "orphan")
        assertNull("Completely unidentifiable map should return null", NetworkRepository.parseCloudDeviceMap(emptyMap, "uid_test"))
    }

    @Test
    fun `smartMerge keeps blank and invalid IP devices in both merge and replace modes`() {
        val existing = listOf(
            NetworkDevice(
                id = "dev-valid",
                name = "سكتور 1",
                ipAddress = "10.0.0.10",
                deviceType = DeviceType.ACCESS_POINT
            )
        )
        val incoming = listOf(
            NetworkDevice(
                id = "dev-blank-1",
                name = "جهاز بدون IP الأول",
                ipAddress = "",
                macAddress = "AA:BB:CC:00:00:01"
            ),
            NetworkDevice(
                id = "dev-blank-2",
                name = "جهاز بدون IP الثاني",
                ipAddress = "",
                macAddress = "AA:BB:CC:00:00:02"
            ),
            NetworkDevice(
                id = "dev-invalid-ip",
                name = "جهاز بآي بي غير صالح",
                ipAddress = "999.999.1.1"
            )
        )

        val mergeRes = DeviceBackupMerger.smartMerge(
            existing = existing,
            incoming = incoming,
            replaceExisting = false
        )
        assertEquals(4, mergeRes.mergedDevices.size)
        assertEquals(0, mergeRes.invalidCount)
        assertTrue(mergeRes.mergedDevices.any { it.id == "dev-blank-1" })
        assertTrue(mergeRes.mergedDevices.any { it.id == "dev-blank-2" })
        assertTrue(mergeRes.mergedDevices.any { it.id == "dev-invalid-ip" })

        val replaceRes = DeviceBackupMerger.smartMerge(
            existing = existing,
            incoming = incoming,
            replaceExisting = true
        )
        assertEquals(3, replaceRes.mergedDevices.size)
        assertEquals(0, replaceRes.invalidCount)
        assertTrue(replaceRes.mergedDevices.any { it.id == "dev-blank-1" })
        assertTrue(replaceRes.mergedDevices.any { it.id == "dev-blank-2" })
        assertTrue(replaceRes.mergedDevices.any { it.id == "dev-invalid-ip" })
    }
}
