package com.example.ui

import com.example.data.network.resolveMikrotikInterfaceId
import com.example.ui.components.safeLazyKey
import com.example.ui.screens.selectNextInvoicePackage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Targeted regression tests for Google Play Console v9.2 (21) confirmed crashes:
 * 1. ArithmeticException (divide/modulo by zero when packages list is empty in NewSalesInvoiceBottomSheet).
 * 2. IllegalArgumentException ("Key \"\" was already used") from empty/duplicate LazyColumn/LazyRow keys
 *    and blank MikroTik interface `.id` fields.
 */
class PlayConsoleCrashFixesTest {

    @Test
    fun selectNextInvoicePackage_emptyPackages_returnsFallbackWithoutArithmeticException() {
        val emptyList = emptyList<String>()

        assertNull(
            selectNextInvoicePackage(
                packages = emptyList,
                currentDraftCount = 0,
                fallback = null
            )
        )
        assertEquals(
            "fallback_pkg",
            selectNextInvoicePackage(
                packages = emptyList,
                currentDraftCount = 3,
                fallback = "fallback_pkg"
            )
        )
    }

    @Test
    fun selectNextInvoicePackage_nonEmptyPackages_cyclesSafelyAcrossIndices() {
        val pkgs = listOf("pkg_100", "pkg_200", "pkg_500")

        assertEquals("pkg_100", selectNextInvoicePackage(pkgs, currentDraftCount = 0, fallback = null))
        assertEquals("pkg_200", selectNextInvoicePackage(pkgs, currentDraftCount = 1, fallback = null))
        assertEquals("pkg_500", selectNextInvoicePackage(pkgs, currentDraftCount = 2, fallback = null))
        assertEquals("pkg_100", selectNextInvoicePackage(pkgs, currentDraftCount = 3, fallback = null))
        assertEquals("pkg_200", selectNextInvoicePackage(pkgs, currentDraftCount = 4, fallback = null))
        assertEquals("pkg_100", selectNextInvoicePackage(pkgs, currentDraftCount = -2, fallback = null))
    }

    @Test
    fun resolveMikrotikInterfaceId_handlesMissingIdAndNameGracefully() {
        assertEquals("*1", resolveMikrotikInterfaceId(rawId = "*1", ifaceName = "ether1", index = 0))
        assertEquals("*2", resolveMikrotikInterfaceId(rawId = "  *2  ", ifaceName = "ether2", index = 1))
        assertEquals("ether1-wan", resolveMikrotikInterfaceId(rawId = "", ifaceName = "ether1-wan", index = 2))
        assertEquals("wlan1", resolveMikrotikInterfaceId(rawId = "   ", ifaceName = " wlan1 ", index = 3))
        assertEquals("iface_4", resolveMikrotikInterfaceId(rawId = "", ifaceName = "", index = 4))
        assertEquals("iface_5", resolveMikrotikInterfaceId(rawId = null, ifaceName = "   ", index = 5))
    }

    @Test
    fun safeLazyKey_producesUniqueNonBlankKeysForEmptyNullAndDuplicateValues() {
        val rawIds = listOf<String?>(
            "",
            "",
            "   ",
            null,
            "dup_id",
            "dup_id",
            "  dup_id  ",
            "*1",
            ""
        )

        val keys = rawIds.mapIndexed { index, raw -> safeLazyKey(raw, index) }

        assertEquals(rawIds.size, keys.toSet().size)
        assertTrue(keys.all { it.isNotBlank() })
        assertEquals("empty_0", keys[0])
        assertEquals("empty_1", keys[1])
        assertEquals("empty_2", keys[2])
        assertEquals("empty_3", keys[3])
        assertEquals("dup_id_4", keys[4])
        assertEquals("dup_id_5", keys[5])
        assertEquals("dup_id_6", keys[6])
        assertEquals("*1_7", keys[7])
        assertEquals("empty_8", keys[8])
    }
}
