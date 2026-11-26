package com.example.domain.network

import com.example.data.auth.AppUserRole
import com.example.data.auth.RoleAccessPolicy
import com.example.domain.ai.RouterOsTerminalCommandHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouterOsTerminalEngineTest {

    @Test
    fun parsesHotspotPrintWithWhereClause() {
        val parsed = RouterOsTerminalEngine.parseCliToApi(
            "/ip hotspot user print where profile=2500"
        ).getOrThrow()

        assertEquals("/ip/hotspot/user/print", parsed.apiPath)
        assertEquals("print", parsed.actionVerb)
        assertEquals(listOf("/ip/hotspot/user/print", "?profile=2500"), parsed.apiWords)
        assertFalse(parsed.requiresIdResolution)
        assertFalse(parsed.isContinuousCommand)
    }

    @Test
    fun parsesImportAndSystemResourceCommands() {
        val importCmd = RouterOsTerminalEngine.parseCliToApi("/import file-name=cards.rsc").getOrThrow()
        assertEquals("/import", importCmd.apiPath)
        assertEquals(listOf("/import", "=file-name=cards.rsc"), importCmd.apiWords)

        val importPositional = RouterOsTerminalEngine.parseCliToApi("/import cards.rsc").getOrThrow()
        assertEquals(listOf("/import", "=file-name=cards.rsc"), importPositional.apiWords)

        val resourceCmd = RouterOsTerminalEngine.parseCliToApi("/system resource print").getOrThrow()
        assertEquals("/system/resource/print", resourceCmd.apiPath)
        assertEquals(listOf("/system/resource/print"), resourceCmd.apiWords)
    }

    @Test
    fun parsesPingPositionalAndDetectsContinuousStreaming() {
        val finitePing = RouterOsTerminalEngine.parseCliToApi("/ping 8.8.8.8 count=4").getOrThrow()
        assertEquals("/ping", finitePing.apiPath)
        assertEquals(listOf("/ping", "=address=8.8.8.8", "=count=4"), finitePing.apiWords)
        assertFalse(finitePing.isContinuousCommand)

        val continuousPing = RouterOsTerminalEngine.parseCliToApi("/ping 1.1.1.1").getOrThrow()
        assertEquals(listOf("/ping", "=address=1.1.1.1"), continuousPing.apiWords)
        assertTrue(continuousPing.isContinuousCommand)
    }

    @Test
    fun parsesComplexWhereOperatorsAndIdResolutionForMutations() {
        val parsed = RouterOsTerminalEngine.parseCliToApi(
            "/ip hotspot user print where profile=2500 and disabled!=yes"
        ).getOrThrow()

        assertEquals("/ip/hotspot/user/print", parsed.apiPath)
        assertEquals(listOf("?profile=2500", "?disabled=yes", "?#!", "?#&"), parsed.queryWords)

        val removeWhere = RouterOsTerminalEngine.parseCliToApi(
            "/ip hotspot active remove where user=123456"
        ).getOrThrow()
        assertEquals("/ip/hotspot/active/remove", removeWhere.apiPath)
        assertEquals("/ip/hotspot/active", removeWhere.resourcePath)
        assertEquals(listOf("?user=123456"), removeWhere.queryWords)
        assertTrue(removeWhere.requiresIdResolution)

        val findBracket = RouterOsTerminalEngine.parseCliToApi(
            "/ip hotspot active remove [find user=998877]"
        ).getOrThrow()
        assertEquals(listOf("?user=998877"), findBracket.queryWords)
        assertTrue(findBracket.requiresIdResolution)
    }

    @Test
    fun stripsWinboxPromptPrefixAndSupportsNativeApiPassthrough() {
        val withPrompt = RouterOsTerminalEngine.parseCliToApi(
            "[admin@SamCore] > /system resource print"
        ).getOrThrow()
        assertEquals("/system/resource/print", withPrompt.apiPath)

        val nativeApi = RouterOsTerminalEngine.parseCliToApi(
            "/ip/hotspot/user/print ?profile=5000 =.proplist=name,profile"
        ).getOrThrow()
        assertEquals("/ip/hotspot/user/print", nativeApi.apiPath)
        assertEquals(listOf("=.proplist=name,profile"), nativeApi.paramWords)
        assertEquals(listOf("?profile=5000"), nativeApi.queryWords)
    }

    @Test
    fun flagsDestructiveCommandsAndAllowsConditionedSafeRemove() {
        val destructiveCommands = listOf(
            "/system reset-configuration",
            "/system reset-configuration no-defaults=yes",
            "/system shutdown",
            "/system reboot",
            "/file remove cards.rsc",
            "/file remove where name=cards.rsc",
            "/ip hotspot user remove",
            "/ip hotspot user remove numbers=*",
            "/user remove where name=admin",
            "/ip service disable api"
        )

        for (cmd in destructiveCommands) {
            val risk = RouterOsTerminalEngine.assessCommandRisk(cmd)
            assertTrue(
                "Expected DESTRUCTIVE for '$cmd' but got ${risk.level}",
                risk.requiresExplicitConfirmation
            )
            assertEquals(RouterOsTerminalEngine.CommandRiskLevel.DESTRUCTIVE, risk.level)
        }

        val safeConditionedRemove = RouterOsTerminalEngine.assessCommandRisk(
            "/ip hotspot active remove where user=123456"
        )
        assertFalse(safeConditionedRemove.requiresExplicitConfirmation)
        assertEquals(RouterOsTerminalEngine.CommandRiskLevel.CAUTION, safeConditionedRemove.level)

        val safePrint = RouterOsTerminalEngine.assessCommandRisk("/system resource print")
        assertFalse(safePrint.requiresExplicitConfirmation)
        assertEquals(RouterOsTerminalEngine.CommandRiskLevel.SAFE, safePrint.level)
    }

    @Test
    fun sanitizesPasswordsVpnSecretsAndTokensForHistory() {
        val rawHotspot = "/ip hotspot user add name=778899 password=SuperSecret123 profile=2500"
        val cleanHotspot = RouterOsTerminalEngine.sanitizeCommandForHistory(rawHotspot)
        assertFalse(cleanHotspot.contains("SuperSecret123"))
        assertTrue(cleanHotspot.contains("password=<SECRET>"))
        assertTrue(cleanHotspot.contains("profile=2500"))

        val rawVpn = "/ppp secret add name=branch1 secret=\"My Vpn Secret!\" service=l2tp"
        val cleanVpn = RouterOsTerminalEngine.sanitizeCommandForHistory(rawVpn)
        assertFalse(cleanVpn.contains("My Vpn Secret!"))
        assertTrue(cleanVpn.contains("secret=<SECRET>"))

        val rawIpsec = "/ip ipsec identity set peer=hq preshared-key=TopSecretPsk99"
        val cleanIpsec = RouterOsTerminalEngine.sanitizeCommandForHistory(rawIpsec)
        assertFalse(cleanIpsec.contains("TopSecretPsk99"))
        assertTrue(cleanIpsec.contains("preshared-key=<SECRET>"))

        // Harmless ping IP remains intact in local terminal history for ↑/↓ recall
        val rawPing = "/ping address=8.8.8.8 count=4"
        assertEquals(rawPing, RouterOsTerminalEngine.sanitizeCommandForHistory(rawPing))
    }

    @Test
    fun sanitizedSamAiErrorPromptRedactsSecretsAndPii() {
        val prompt = RouterOsTerminalEngine.buildSanitizedErrorAnalysisPrompt(
            rawCommand = "/ppp secret add name=771234567 password=MyPassword99 remote-address=10.10.20.5",
            routerError = "failure: user 771234567 already exists at 10.10.20.5"
        )
        assertFalse(prompt.contains("MyPassword99"))
        assertFalse(prompt.contains("10.10.20.5"))
        assertFalse(prompt.contains("771234567"))
        assertTrue(prompt.contains("<SECRET>"))
        assertTrue(prompt.contains("<IP>"))
    }

    @Test
    fun formatsSingleRowKeyValueAndMultiRowMonospaceTable() {
        val single = RouterOsTerminalEngine.formatMonospaceOutput(
            listOf(mapOf("board-name" to "CCR2004", "cpu-load" to "14", "version" to "7.15"))
        )
        assertTrue(single.isKeyValue)
        assertEquals(1, single.rowCount)
        assertTrue(single.text.contains("board-name"))
        assertTrue(single.text.contains("CCR2004"))

        val multi = RouterOsTerminalEngine.formatMonospaceOutput(
            listOf(
                mapOf("name" to "1001", "profile" to "2500", "uptime" to "1h20m"),
                mapOf("name" to "1002", "profile" to "5000", "uptime" to "45m")
            )
        )
        assertFalse(multi.isKeyValue)
        assertEquals(2, multi.rowCount)
        assertTrue(multi.text.contains("name"))
        assertTrue(multi.text.contains("1001"))
        assertTrue(multi.text.contains("2500"))
        assertTrue(multi.text.contains("-+-"))
    }

    @Test
    fun offlineArabicCommandAssistantGeneratesAccurateCommandsWithoutAutoExecuting() {
        val profileSuggestion = RouterOsTerminalCommandHelper.suggestCommandLocally(
            "اعرض الكروت الفعالة في بروفايل 2500"
        )
        assertEquals(
            "/ip hotspot user print where profile=2500 and disabled=no",
            profileSuggestion.command
        )
        assertFalse(profileSuggestion.fromCloud)

        val importSuggestion = RouterOsTerminalCommandHelper.suggestCommandLocally(
            "استورد ملف cards.rsc"
        )
        assertEquals("/import file-name=cards.rsc", importSuggestion.command)

        val pingSuggestion = RouterOsTerminalCommandHelper.suggestCommandLocally(
            "اعمل بنق على 8.8.8.8 عدد 5 مرات"
        )
        assertEquals("/ping address=8.8.8.8 count=5", pingSuggestion.command)

        // Cloud JSON parser validates ASCII & strips chained commands
        val parsedCloud = RouterOsTerminalCommandHelper.parseCloudJson(
            """{"command": "/ip hotspot active print; /system reboot", "explanation_ar": "عرض المتصلين"}""",
            "gemini-3.8-flash"
        )
        assertNotNull(parsedCloud)
        assertEquals("/ip hotspot active print", parsedCloud!!.command)

        val rejectedNonAscii = RouterOsTerminalCommandHelper.parseCloudJson(
            """{"command": "/ip hotspot أمر", "explanation_ar": "غير صالح"}""",
            "gemini-3.8-flash"
        )
        assertNull(rejectedNonAscii)
    }

    @Test
    fun rbacRestrictsRouterOsTerminalStrictlyToNetworkOwner() {
        assertTrue(RoleAccessPolicy.canAccessRouterOsTerminal(AppUserRole.NETWORK_OWNER))
        assertFalse(RoleAccessPolicy.canAccessRouterOsTerminal(AppUserRole.DISTRIBUTOR_AGENT))
        assertFalse(RoleAccessPolicy.canAccessRouterOsTerminal(AppUserRole.POS_MERCHANT))
    }
}
