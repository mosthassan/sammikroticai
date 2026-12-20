package com.example.wifi

import com.example.domain.wifi.WirelessInterfaceSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessInterfaceSanitizerTest {

    @Test
    fun `rejects comma-separated wired ports spaces bridges and blank values`() {
        assertNull(WirelessInterfaceSanitizer.pick("ether9,bridge-LAN"))
        assertNull(WirelessInterfaceSanitizer.pick("a b"))
        assertNull(WirelessInterfaceSanitizer.pick(""))
        assertNull(WirelessInterfaceSanitizer.pick("   "))
        assertNull(WirelessInterfaceSanitizer.pick(null))
        assertNull(WirelessInterfaceSanitizer.pick("bridge-LAN"))
        assertNull(WirelessInterfaceSanitizer.pick("ether9"))
        assertNull(WirelessInterfaceSanitizer.pick("vlan10"))
        assertNull(WirelessInterfaceSanitizer.pick("sfp-sfpplus1"))
        assertNull(WirelessInterfaceSanitizer.pick("wlan1;reboot"))

        assertFalse(WirelessInterfaceSanitizer.isValidWirelessInterfaceName("ether9,bridge-LAN"))
        assertFalse(WirelessInterfaceSanitizer.isValidWirelessInterfaceName("a b"))
        assertFalse(WirelessInterfaceSanitizer.isValidWirelessInterfaceName(""))
    }

    @Test
    fun `accepts valid wireless radio interface names across all vendors`() {
        assertEquals("ath0", WirelessInterfaceSanitizer.pick("ath0"))
        assertEquals("wlan1", WirelessInterfaceSanitizer.pick("wlan1"))
        assertEquals("wifi1", WirelessInterfaceSanitizer.pick("wifi1"))
        assertEquals("radio0", WirelessInterfaceSanitizer.pick("radio0"))
        assertEquals("phy0-ap0", WirelessInterfaceSanitizer.pick(" phy0-ap0 "))
        assertEquals("rai0", WirelessInterfaceSanitizer.pick("rai0"))

        assertTrue(WirelessInterfaceSanitizer.isValidWirelessInterfaceName("ath0"))
        assertTrue(WirelessInterfaceSanitizer.isValidWirelessInterfaceName("wlan1"))
        assertTrue(WirelessInterfaceSanitizer.isValidWirelessInterfaceName("radio0"))
    }

    @Test
    fun `extractDisplayUplinkPort splits first segment before comma and never injects bridge-LAN`() {
        assertEquals("ether9", WirelessInterfaceSanitizer.extractDisplayUplinkPort("ether9,bridge-LAN"))
        assertEquals("sfp1", WirelessInterfaceSanitizer.extractDisplayUplinkPort(" sfp1 , bridge1 "))
        assertEquals("", WirelessInterfaceSanitizer.extractDisplayUplinkPort(""))
        assertEquals("", WirelessInterfaceSanitizer.extractDisplayUplinkPort(null))
    }
}
