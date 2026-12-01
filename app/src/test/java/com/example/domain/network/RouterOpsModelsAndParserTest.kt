package com.example.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class RouterOpsModelsAndParserTest {

    @Test
    fun parseBackupFiles_classifiesSystemRscAndUserManagerAndIgnoresDirectories() {
        val rows = listOf(
            mapOf(".id" to "*1", "name" to "sata1", "type" to "disk", "size" to "0"),
            mapOf(".id" to "*2", "name" to "hotspot", "type" to "directory", "size" to "0"),
            mapOf(
                ".id" to "*3",
                "name" to "sata1/CoreRouter-2026-11-30.backup",
                "type" to "backup",
                "size" to "2726297",
                "creation-time" to "2026-11-30 04:00:01"
            ),
            mapOf(
                ".id" to "*4",
                "name" to "flash/export_v7.rsc",
                "type" to "script",
                "size" to "45200",
                "creation-time" to "2026-11-30 05:10:00"
            ),
            mapOf(
                ".id" to "*5",
                "name" to "usb1/um_db_backup.umb",
                "type" to "file",
                "size" to "1048576",
                "creation-time" to "2026-11-29 22:00:00"
            ),
            mapOf(
                ".id" to "*6",
                "name" to "readme.txt",
                "type" to ".txt file",
                "size" to "128",
                "creation-time" to "2026-11-29 21:00:00"
            )
        )

        val parsed = RouterBackupParser.parseBackupFiles(rows)
        assertEquals(3, parsed.size)

        // Sorted descending by creation-time
        val rsc = parsed[0]
        assertEquals(RouterBackupCategory.RSC_SCRIPT, rsc.category)
        assertEquals(RouterBackupTab.SYSTEM, rsc.tab)
        assertEquals("flash", rsc.storageRoot)
        assertEquals("export_v7.rsc", rsc.displayName)

        val sys = parsed[1]
        assertEquals(RouterBackupCategory.SYSTEM_BACKUP, sys.category)
        assertEquals(RouterBackupTab.SYSTEM, sys.tab)
        assertEquals("sata1", sys.storageRoot)
        assertEquals("CoreRouter-2026-11-30.backup", sys.displayName)

        val um = parsed[2]
        assertEquals(RouterBackupCategory.USER_MANAGER, um.category)
        assertEquals(RouterBackupTab.USER_MANAGER, um.tab)
        assertEquals("usb1", um.storageRoot)
    }

    @Test
    fun parseStorageLocations_computesFreeSpaceAndLowSpaceAlerts() {
        val resourceRow = mapOf(
            "free-hdd-space" to (3L * 1024L * 1024L).toString(), // 3 MB -> low space (< 5 MB)
            "total-hdd-space" to (16L * 1024L * 1024L).toString()
        )
        val diskRows = listOf(
            mapOf(
                "slot" to "sata1",
                "mounted" to "true",
                "free" to (400L * 1024L * 1024L).toString(),
                "size" to (1000L * 1024L * 1024L).toString()
            ),
            mapOf(
                "slot" to "usb1",
                "mounted" to "true",
                "free" to (80L * 1024L * 1024L).toString(), // 8% -> low space (< 10%)
                "size" to (1000L * 1024L * 1024L).toString()
            ),
            mapOf(
                "slot" to "usb2",
                "mounted" to "false", // unmounted -> skipped
                "free" to "1000000",
                "size" to "1000000"
            )
        )
        val fileRows = listOf(
            mapOf("name" to "flash/test.backup", "type" to "backup")
        )

        val locations = RouterBackupParser.parseStorageLocations(resourceRow, diskRows, fileRows)
        val byId = locations.associateBy { it.id }

        assertTrue(byId.containsKey("internal"))
        assertTrue(byId.getValue("internal").isLowSpace)

        assertTrue(byId.containsKey("sata1"))
        assertFalse(byId.getValue("sata1").isLowSpace)
        assertEquals(40, byId.getValue("sata1").freePercent)

        assertTrue(byId.containsKey("usb1"))
        assertTrue(byId.getValue("usb1").isLowSpace)
        assertEquals(8, byId.getValue("usb1").freePercent)

        assertFalse(byId.containsKey("usb2"))
        assertTrue(byId.containsKey("flash"))
    }

    @Test
    fun backupNameSanitizationAndRestoreConfirmationGate() {
        assertEquals("My_Backup_2026", RouterBackupParser.sanitizeBackupName("../../sata1/My Backup 2026.backup"))
        assertEquals("RouterBackup", RouterBackupParser.sanitizeBackupName("///...***"))
        assertEquals("sata1/Core_Backup", RouterBackupParser.buildFullTargetPath("sata1/", "Core_Backup"))
        assertEquals("Core_Backup", RouterBackupParser.buildFullTargetPath("", "Core_Backup"))

        assertTrue(RouterBackupParser.isRestoreConfirmationValid("أوافق"))
        assertTrue(RouterBackupParser.isRestoreConfirmationValid("  أوافق  "))
        assertFalse(RouterBackupParser.isRestoreConfirmationValid("موافق"))
        assertFalse(RouterBackupParser.isRestoreConfirmationValid(""))

        assertEquals("2.6 MB", RouterBackupParser.formatFileSize(2726297L))
        assertEquals("512 B", RouterBackupParser.formatFileSize(512L))
    }

    @Test
    fun parseTopics_stripsMalformedPrefixesAndTrailingArtifacts() {
        assertEquals(listOf("hotspot", "info", "debug"), RouterLogsParser.parseTopics(">hotspot,info,debug"))
        assertEquals(listOf("system", "info", "account"), RouterLogsParser.parseTopics("system,info,account5"))
        assertEquals(listOf("dhcp", "info"), RouterLogsParser.parseTopics("dhcp,infoE"))
        assertEquals(listOf("dhcp", "info"), RouterLogsParser.parseTopics("dhcp,infoG"))
    }

    @Test
    fun classifySeverityAndDomain_handlesCriticalErrorWarningAndDomains() {
        assertEquals(
            RouterLogSeverity.CRITICAL,
            RouterLogsParser.classifySeverity(listOf("system", "critical"), "router was rebooted without proper shutdown")
        )
        assertEquals(
            RouterLogSeverity.ERROR,
            RouterLogsParser.classifySeverity(listOf("system", "error"), "login failure for user admin via api")
        )
        assertEquals(
            RouterLogSeverity.WARNING,
            RouterLogsParser.classifySeverity(listOf("hotspot", "info"), "logged out: keepalive timeout")
        )
        assertEquals(
            RouterLogSeverity.INFO,
            RouterLogsParser.classifySeverity(listOf("dhcp", "info"), "dhcp-74 assigned 10.74.0.34")
        )

        assertEquals(RouterLogDomain.HOTSPOT, RouterLogsParser.classifyDomain(listOf("hotspot", "debug"), "logged out"))
        assertEquals(RouterLogDomain.DHCP, RouterLogsParser.classifyDomain(listOf("dhcp", "info"), "deassigned"))
        assertEquals(RouterLogDomain.FIREWALL, RouterLogsParser.classifyDomain(listOf("firewall", "info"), "drop input"))
        assertEquals(RouterLogDomain.WIRELESS, RouterLogsParser.classifyDomain(listOf("wireless", "info"), "disconnected"))
        assertEquals(RouterLogDomain.ACCOUNT, RouterLogsParser.classifyDomain(listOf("system", "info", "account"), "user admin logged in"))
        assertEquals(RouterLogDomain.SYSTEM, RouterLogsParser.classifyDomain(listOf("system", "info"), "clock changed"))
    }

    @Test
    fun parseLogRows_enforcesDefault250CapNewestFirstAndHasMoreFlag() {
        val rows = (1..320).map { idx ->
            mapOf(
                ".id" to "*$idx",
                "time" to "12:00:00",
                "topics" to if (idx % 2 == 0) "dhcp,info" else "hotspot,info,debug",
                "message" to "event #$idx"
            )
        }

        val (entries, hasMore) = RouterLogsParser.parseLogRows(rows, maxEntries = RouterLogsParser.DEFAULT_LIVE_LOG_LIMIT)
        assertEquals(250, entries.size)
        assertTrue(hasMore)
        // Newest-first order
        assertEquals("event #320", entries.first().message)
        assertEquals("event #71", entries.last().message)

        val (allEntries, hasMoreExtended) = RouterLogsParser.parseLogRows(rows, maxEntries = RouterLogsParser.EXTENDED_LOG_LIMIT)
        assertEquals(320, allEntries.size)
        assertFalse(hasMoreExtended)
    }

    @Test
    fun filterLogsAndRelativeTimeAndSanitizedSamAiPrompt() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 14)
            set(Calendar.MINUTE, 30)
            set(Calendar.SECOND, 20)
        }
        assertEquals("منذ لحظات", RouterLogsParser.formatRelativeTime("14:30:18", cal.timeInMillis))
        assertEquals("منذ 15 ثانية", RouterLogsParser.formatRelativeTime("14:30:05", cal.timeInMillis))
        assertEquals("منذ 5 دقيقة", RouterLogsParser.formatRelativeTime("14:25:20", cal.timeInMillis))

        val entries = listOf(
            RouterLogEntry(
                id = "*1",
                rawTime = "14:30:10",
                relativeTimeAr = "منذ 10 ثانية",
                cleanTopics = listOf("system", "error"),
                severity = RouterLogSeverity.ERROR,
                domain = RouterLogDomain.SYSTEM,
                message = "login failure for user admin from 10.50.3.43 phone 771234567"
            ),
            RouterLogEntry(
                id = "*2",
                rawTime = "14:30:05",
                relativeTimeAr = "منذ 15 ثانية",
                cleanTopics = listOf("dhcp", "info"),
                severity = RouterLogSeverity.INFO,
                domain = RouterLogDomain.DHCP,
                message = "dhcp-74 deassigned 10.74.0.34"
            )
        )

        val filtered = RouterLogsParser.filterLogs(
            entries = entries,
            query = "login failure",
            severityFilter = RouterLogSeverity.ERROR,
            domainFilter = RouterLogDomain.SYSTEM
        )
        assertEquals(1, filtered.size)
        assertEquals("*1", filtered.first().id)

        val prompt = RouterLogsParser.buildSanitizedSamAiPrompt(entries.first(), "CoreRouter 10.50.3.1")
        assertTrue(prompt.contains("حلّل سجل MikroTik"))
        // Ensure sensitive phone number is sanitized before handing off to cloud AI
        assertFalse(prompt.contains("771234567"))
    }
}
