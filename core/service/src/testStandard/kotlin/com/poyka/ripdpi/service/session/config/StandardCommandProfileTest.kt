package com.poyka.ripdpi.service.session.config

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StandardCommandProfileTest {
    @Test
    fun extendedCommandHasNoDetailedReport() =
        runTest {
            val command = "nfqws2 --new"
            assertFalse(isExtendedCommandProfile(command))
            assertEquals(
                StrategyCompatibilityReport(issue = StrategyCompatibilityIssue.Invalid),
                strategyCompatibilityReport(command, StrategyCompatibilityMode.Vpn, commandLine = true),
            )
            assertNull(profileReachabilityWarning(command))
            assertNull(strategyCompatibilityReport("ripdpi -H :example.test", StrategyCompatibilityMode.Vpn, true))
        }
}
