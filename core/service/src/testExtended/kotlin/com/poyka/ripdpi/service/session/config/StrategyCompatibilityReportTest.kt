package com.poyka.ripdpi.service.session.config

import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StrategyCompatibilityReportTest {
    @Test
    fun commandReportsEligibilityAndRedactsArguments() =
        runTest {
            val text =
                "nfqws2 --filter-tcp=443 --lua-desync=custom:token=private " +
                    "--lua-init=/private/file --queue-num=42"
            val ordinary =
                requireNotNull(strategyCompatibilityReport(text, StrategyCompatibilityMode.Proxy, commandLine = true))
            val extended =
                requireNotNull(
                    strategyCompatibilityReport(text, StrategyCompatibilityMode.ProxyRoot, commandLine = true),
                )
            assertEquals(listOf("--filter-tcp", "custom", "--lua-init", "--queue-num"), ordinary.rows.map { it.name })
            assertEquals(listOf(1, 2, 3, 4), ordinary.rows.map { it.step })
            assertEquals(StrategyCompatibilityReason.NfqwsNeedsHelper, ordinary.rows[1].reason)
            assertEquals(StrategyCompatibilityReason.NfqwsConditional, extended.rows[1].reason)
            assertEquals(
                List(2) { StrategyCompatibilityReason.NfqwsRestricted },
                extended.rows.takeLast(2).map { it.reason },
            )
            assertFalse(extended.toString().contains("private"))
        }

    @Test
    fun importedCommandIdentifiesItsEditorAndConflictsAndInputLimits() =
        runTest {
            val mode = StrategyCompatibilityMode.VpnRoot
            val cmd = "nfqws2 --lua-desync=pass"
            assertEquals(StrategyCompatibilityIssue.CommandLineEditor, strategyCompatibilityReport(cmd, mode)?.issue)
            assertEquals(
                StrategyCompatibilityIssue.ConflictingProfiles,
                strategyCompatibilityReport(cmd, mode, true, true)?.issue,
            )
            assertEquals(
                StrategyCompatibilityIssue.TooLarge,
                strategyCompatibilityReport("nfqws2" + " --new".repeat(257), mode)?.issue,
            )
            assertEquals(StrategyCompatibilityIssue.Invalid, strategyCompatibilityReport("nfqws2", mode)?.issue)
            assertNull(strategyCompatibilityReport("ripdpi -H :example.test", mode, commandLine = true))
        }

    @Test
    fun importedArgumentsRespectTheShippedInitializersAndIpcFrame() =
        runTest {
            val mode = StrategyCompatibilityMode.VpnRoot
            val command = "nfqws2 --lua-init=@lua/zapret-lib.lua --lua-init=@lua/other.lua"
            val rows = requireNotNull(strategyCompatibilityReport(command, mode, true)).rows
            assertEquals(List(2) { StrategyCompatibilityReason.NfqwsRestricted }, rows.map { it.reason })
            for (args in listOf(
                " --new".repeat(251),
                " --comment=" + "a".repeat(7950),
                " --comment=" + "я".repeat(4096),
            )) {
                assertEquals(
                    StrategyCompatibilityIssue.TooLarge,
                    strategyCompatibilityReport("nfqws2$args", mode)?.issue,
                )
            }
            assertNull(strategyCompatibilityReport("ripdpi " + "a".repeat(300_000), mode, commandLine = true))
        }

    @Test
    fun packetAccessRequiresASelectedHelper() {
        val settings =
            AppSettings
                .newBuilder()
                .setRipdpiMode("proxy")
                .setEnableCmdSettings(true)
                .build()
        assertEquals(StrategyCompatibilityMode.Proxy, selectedStrategyCompatibilityMode(settings, true, false))
        assertEquals(StrategyCompatibilityMode.ProxyRoot, selectedStrategyCompatibilityMode(settings, true, true))
        assertEquals(StrategyCompatibilityMode.Proxy, selectedStrategyCompatibilityMode(settings, false, true))
    }
}
