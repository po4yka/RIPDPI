package com.poyka.ripdpi.integration.network

import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.runtime.probe.ProfileAddressNativeBindings
import com.poyka.ripdpi.service.session.config.ProfileReachabilityWarning
import com.poyka.ripdpi.service.session.config.profileReachabilityWarning
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileAddressLookupInstrumentedTest {
    @Test
    fun evaluatesAnEditedProfileWithoutStartingTheProxy() {
        val config = RipDpiProxyCmdPreferences("-H :^example.test").toNativeConfigJson()
        val result = ProfileAddressNativeBindings.evaluate(config, "example.test", null, 443, "tls")

        assertEquals(0, result.groupIndex)
        assertEquals("exactHost", result.reason)

        val invalid = ProfileAddressNativeBindings.evaluate(config, null, "example.test", 443, "tls")
        assertNull(invalid.groupIndex)
        assertEquals("invalidTarget", invalid.reason)
    }

    @Test
    fun explainsCommandLineReachabilityWithoutStartingEitherEngine() =
        runBlocking {
            val extendedWarning =
                ProfileReachabilityWarning(2, listOf(3), initialSelectionOnly = false)
                    .takeUnless { BuildConfig.DISTRIBUTION_CHANNEL == "play" }
            assertEquals(
                extendedWarning,
                profileReachabilityWarning("nfqws2 --filter-tcp=443 --new --new --filter-udp=53"),
            )
            assertEquals(
                ProfileReachabilityWarning(2, listOf(4), initialSelectionOnly = true),
                profileReachabilityWarning("-H :^example.test -A none -A r -A none -V 443"),
            )
            assertNull(profileReachabilityWarning("-H :^example.test -A none -V 443 -A none"))
        }
}
