package com.example

import com.example.data.card.CardBatch
import com.example.data.card.CardInjectionTarget
import com.example.data.card.CardTemplate
import com.example.data.card.GeneratedCard
import com.example.data.card.PasswordPattern
import com.example.data.network.RouterBackupScriptBuilder
import com.example.data.network.UserManagerRouterOsProtocol
import com.example.data.network.UserManagerUserStatus
import com.example.data.network.UserManagerVersion
import com.example.domain.ai.LiveRouterContextSnapshot
import com.example.util.MikroTikCardProvisioner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserManagerArchitectureUnitTest {

    @Test
    fun detectVersionDistinguishesRouterOs6From7() {
        assertEquals(UserManagerVersion.V6, UserManagerRouterOsProtocol.detectVersion("6.49.15 (long-term)"))
        assertEquals(UserManagerVersion.V6, UserManagerRouterOsProtocol.detectVersion("6.48"))
        assertEquals(UserManagerVersion.V7, UserManagerRouterOsProtocol.detectVersion("7.16.1 (stable)"))
        assertEquals(UserManagerVersion.V7, UserManagerRouterOsProtocol.detectVersion("7.1"))
        assertEquals(UserManagerVersion.V7, UserManagerRouterOsProtocol.detectVersion(""))
        assertEquals(UserManagerVersion.V7, UserManagerRouterOsProtocol.detectVersion(null))
    }

    @Test
    fun resolveV6CustomerNamePrefersActiveMatchAndFallsBackSafely() {
        val customers = listOf(
            mapOf("login" to "disabledCust", "disabled" to "true"),
            mapOf("login" to "isp_owner", "disabled" to "false"),
            mapOf("login" to "admin", "disabled" to "false")
        )
        assertEquals("admin", UserManagerRouterOsProtocol.resolveV6CustomerName(customers, "admin"))
        assertEquals("isp_owner", UserManagerRouterOsProtocol.resolveV6CustomerName(customers, "isp_owner"))
        assertEquals("isp_owner", UserManagerRouterOsProtocol.resolveV6CustomerName(customers, "missing_cust"))
        assertEquals("custom_cust", UserManagerRouterOsProtocol.resolveV6CustomerName(emptyList(), "custom_cust"))
    }

    @Test
    fun buildsExactV7AndV6ApiWordsAndChecksBinding() {
        val v7User = UserManagerRouterOsProtocol.buildV7UserAddWords(
            username = "88442211",
            password = "secret",
            comment = "SamBatch_1",
            groupName = "cards"
        )
        assertEquals("/user-manager/user/add", v7User.first())
        assertTrue(v7User.contains("=name=88442211"))
        assertTrue(v7User.contains("=password=secret"))
        assertTrue(v7User.contains("=group=cards"))
        assertTrue(v7User.contains("=comment=SamBatch_1"))

        val v7Binding = UserManagerRouterOsProtocol.buildV7UserProfileAddWords("88442211", "1GB_Day")
        assertEquals(
            listOf("/user-manager/user-profile/add", "=user=88442211", "=profile=1GB_Day"),
            v7Binding
        )

        val bindings = listOf(
            mapOf("user" to "88442211", "profile" to "1GB_Day", "state" to "waiting")
        )
        assertTrue(UserManagerRouterOsProtocol.hasV7ProfileBinding(bindings, "88442211", "1gb_day"))
        assertFalse(UserManagerRouterOsProtocol.hasV7ProfileBinding(bindings, "88442211", "2GB_Week"))

        val v6User = UserManagerRouterOsProtocol.buildV6UserAddWords("88442211", "secret", "isp_admin", "SamBatch_1")
        assertEquals(
            listOf(
                "/tool/user-manager/user/add",
                "=username=88442211",
                "=password=secret",
                "=customer=isp_admin",
                "=comment=SamBatch_1"
            ),
            v6User
        )

        val v6Activate = UserManagerRouterOsProtocol.buildV6ActivateProfileWords("*1A", "isp_admin", "1GB_Day")
        assertEquals(
            listOf(
                "/tool/user-manager/user/create-and-activate-profile",
                "=numbers=*1A",
                "=customer=isp_admin",
                "=profile=1GB_Day"
            ),
            v6Activate
        )
    }

    @Test
    fun parseV7UsersComputesStatusesProfilesUsageAndOverflowSafely() {
        val userRows = listOf(
            mapOf(".id" to "*1", "name" to "u_online", "group" to "default", "disabled" to "false"),
            mapOf(".id" to "*2", "name" to "u_fresh", "disabled" to "false"),
            mapOf(".id" to "*3", "name" to "u_used", "disabled" to "false"),
            mapOf(".id" to "*4", "name" to "u_disabled", "disabled" to "true")
        )
        val userProfiles = listOf(
            mapOf("user" to "u_online", "profile" to "P500", "state" to "running-active"),
            mapOf("user" to "u_fresh", "profile" to "P500", "state" to "waiting"),
            mapOf("user" to "u_used", "profile" to "P500", "state" to "used")
        )
        val sessions = listOf(
            mapOf(
                "user" to "u_online",
                "active" to "true",
                "upload" to "1000",
                "download" to "${Long.MAX_VALUE}",
                "uptime" to "1h5m10s"
            ),
            mapOf(
                "user" to "u_used",
                "active" to "false",
                "upload" to "512",
                "download" to "1024",
                "uptime" to "2m"
            )
        )

        val parsed = UserManagerRouterOsProtocol.parseV7Users(
            userRows = userRows,
            userProfileRows = userProfiles,
            sessionRows = sessions,
            hotspotActiveUsernames = setOf("u_online")
        )

        assertEquals(4, parsed.size)

        val online = parsed[0]
        assertTrue(online.isOnline)
        assertEquals(UserManagerUserStatus.ACTIVE, online.status)
        assertEquals("P500", online.profile)
        assertEquals("running-active", online.profileState)
        assertEquals(3910L, online.uptimeSeconds)
        assertEquals(Long.MAX_VALUE, online.totalBytesUsed)

        val fresh = parsed[1]
        assertEquals(UserManagerUserStatus.UNUSED, fresh.status)
        assertEquals("waiting", fresh.profileState)

        val used = parsed[2]
        assertEquals(UserManagerUserStatus.EXPIRED, used.status)
        assertEquals(1536L, used.totalBytesUsed)

        val disabled = parsed[3]
        assertEquals(UserManagerUserStatus.EXPIRED, disabled.status)
        assertTrue(disabled.disabled)
        assertEquals("بدون باقة", disabled.profile)
    }

    @Test
    fun parseV6UsersParsesCustomerProfileAndUsage() {
        val v6Rows = listOf(
            mapOf(
                ".id" to "*10",
                "username" to "card_v6_active",
                "customer" to "owner1",
                "actual-profile" to "Silver1G",
                "download-used" to "2048",
                "upload-used" to "1024",
                "uptime-used" to "10m",
                "disabled" to "false"
            ),
            mapOf(
                ".id" to "*11",
                "username" to "card_v6_fresh",
                "customer" to "owner1",
                "actual-profile" to "Silver1G",
                "disabled" to "false"
            ),
            mapOf(
                ".id" to "*12",
                "username" to "card_v6_done",
                "customer" to "owner1",
                "actual-profile" to "",
                "download-used" to "5000",
                "uptime-used" to "5m",
                "disabled" to "false"
            )
        )

        val parsed = UserManagerRouterOsProtocol.parseV6Users(
            userRows = v6Rows,
            sessionRows = emptyList(),
            hotspotActiveUsernames = emptySet()
        )

        assertEquals(3, parsed.size)
        assertEquals(UserManagerVersion.V6, parsed[0].version)
        assertEquals(UserManagerUserStatus.ACTIVE, parsed[0].status)
        assertEquals("owner1", parsed[0].customer)
        assertEquals(3072L, parsed[0].totalBytesUsed)

        assertEquals(UserManagerUserStatus.UNUSED, parsed[1].status)
        assertEquals("waiting", parsed[1].profileState)

        assertEquals(UserManagerUserStatus.EXPIRED, parsed[2].status)
        assertEquals("used", parsed[2].profileState)
    }

    @Test
    fun provisionerDispatchesV7AndV6UserManagerScriptsAndRemovalScripts() {
        val batch = sampleUserManagerBatch()

        val v7Script = MikroTikCardProvisioner.generateRouterOsScript(
            batch = batch,
            userManagerMajorVersion = 7,
            customerName = "admin"
        )
        assertTrue(v7Script.contains("/user-manager user"))
        assertTrue(v7Script.contains("add name=\"UM1001\" password=\"PASS1\""))
        assertTrue(v7Script.contains("/user-manager user-profile"))
        assertTrue(v7Script.contains("add user=\"UM1001\" profile=\"Gold2G\""))

        val v6Script = MikroTikCardProvisioner.generateRouterOsScript(
            batch = batch,
            userManagerMajorVersion = 6,
            customerName = "net_admin"
        )
        assertTrue(v6Script.contains("/tool user-manager user"))
        assertTrue(v6Script.contains("add username=\"UM1001\" password=\"PASS1\" customer=net_admin"))
        assertTrue(v6Script.contains("create-and-activate-profile"))
        assertTrue(v6Script.contains("profile=\"Gold2G\""))

        val v7Removal = MikroTikCardProvisioner.generateRemovalScript(batch, userManagerMajorVersion = 7)
        assertTrue(v7Removal.contains("/user-manager user remove [find comment=\"${batch.technicalMikrotikComment}\"]"))

        val v6Removal = MikroTikCardProvisioner.generateRemovalScript(batch, userManagerMajorVersion = 6)
        assertTrue(v6Removal.contains("/tool user-manager user remove [find comment=\"${batch.technicalMikrotikComment}\"]"))
    }

    @Test
    fun backupScriptBuilderIncludesUserManagerV7AndV6Sections() {
        val v7Rsc = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "MainGW",
            boardName = "RB5009",
            routerOsVersion = "7.16",
            host = "192.168.88.1",
            timestampEpochMs = 1_700_000_000_000L,
            userManagerVersion = UserManagerVersion.V7,
            userManagerProfiles = listOf(mapOf("name" to "Day500M", "validity" to "1d")),
            userManagerUsers = listOf(mapOf("name" to "77889900", "password" to "77889900")),
            userManagerUserProfiles = listOf(mapOf("user" to "77889900", "profile" to "Day500M"))
        )
        assertTrue(v7Rsc.contains("/user-manager profile"))
        assertTrue(v7Rsc.contains("/user-manager user"))
        assertTrue(v7Rsc.contains("/user-manager user-profile"))
        assertTrue(v7Rsc.contains("user=\"77889900\""))

        val v6Rsc = RouterBackupScriptBuilder.buildRscBackupScript(
            identity = "LegacyGW",
            boardName = "CCR1009",
            routerOsVersion = "6.49.10",
            host = "192.168.88.1",
            timestampEpochMs = 1_700_000_000_000L,
            userManagerVersion = UserManagerVersion.V6,
            userManagerProfiles = listOf(mapOf("name" to "Day500M", "validity" to "1d")),
            userManagerUsers = listOf(mapOf("username" to "77889900", "customer" to "admin", "actual-profile" to "Day500M"))
        )
        assertTrue(v6Rsc.contains("/tool user-manager profile"))
        assertTrue(v6Rsc.contains("/tool user-manager user"))
    }

    @Test
    fun liveRouterContextSnapshotIncludesUserManagerCountWhenPresent() {
        val snapshotWithUm = LiveRouterContextSnapshot(
            profileId = "r1",
            routerLabel = "Core",
            boardName = "RB5009",
            routerOsVersion = "7.16",
            cpuLoadPercent = 18,
            ramUsedPercent = 40,
            uptime = "3d",
            activeHotspotUsers = 25,
            totalHotspotUsers = 100,
            blockedMacCount = 0,
            walledGardenCount = 2,
            capturedAtEpochMs = 1_700_000_000_000L,
            totalUserManagerUsers = 420
        )
        val summaryWithUm = snapshotWithUm.toSanitizedPromptSummary()
        assertTrue(summaryWithUm.contains("420"))

        val legacySnapshot = LiveRouterContextSnapshot(
            profileId = "r1",
            routerLabel = "Core",
            boardName = "RB5009",
            routerOsVersion = "7.16",
            cpuLoadPercent = 18,
            ramUsedPercent = 40,
            uptime = "3d",
            activeHotspotUsers = 25,
            totalHotspotUsers = 100,
            blockedMacCount = 0,
            walledGardenCount = 2,
            capturedAtEpochMs = 1_700_000_000_000L
        )
        assertEquals(0, legacySnapshot.totalUserManagerUsers)
        assertFalse(legacySnapshot.toSanitizedPromptSummary().contains("اليوزرمانجر"))
    }

    private fun sampleUserManagerBatch(): CardBatch {
        val template = CardTemplate()
        val card = GeneratedCard(
            serialNumber = "000001",
            username = "UM1001",
            password = "PASS1",
            priceText = "500",
            quotaText = "2GB",
            validityText = "2Days",
            networkName = "SamNet",
            supportPhone = "",
            loginUrlWithCredentials = "http://login?username=UM1001&password=PASS1",
            batchId = "batch_um_1"
        )
        return CardBatch(
            id = "batch_um_1",
            batchNumber = 12,
            batchTitle = "UM Gold Batch",
            templateId = template.id,
            templateSnapshot = template,
            profileName = "Gold2G",
            cardCount = 1,
            prefix = "UM",
            usernameLength = 6,
            passwordPattern = PasswordPattern.NUMBERS_ONLY,
            injectionTarget = CardInjectionTarget.USER_MANAGER,
            cards = listOf(card)
        )
    }
}
