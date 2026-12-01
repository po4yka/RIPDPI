package com.poyka.ripdpi.service.relay.config

import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayFinalmaskConfig
import com.poyka.ripdpi.data.StrategyFeatureFinalmask
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FinalmaskValidationTest {
    @Test
    fun `unknown finalmask is rejected when its feature flag is enabled`() {
        val config = RipDpiRelayConfig(finalmask = RipDpiRelayFinalmaskConfig(type = "sudkou"))

        val error =
            assertThrows(ServiceStartupRejectedException::class.java) {
                validateFinalmaskFeature(config, mapOf(StrategyFeatureFinalmask to true))
            }

        assertTrue(error.reason is FailureReason.RelayConfigRejected)
    }

    @Test
    fun `blank and off finalmask need no feature flag`() {
        for (type in listOf("", " ", "off")) {
            validateFinalmaskFeature(RipDpiRelayConfig(finalmask = RipDpiRelayFinalmaskConfig(type = type)), emptyMap())
        }
    }
}
