package com.poyka.ripdpi.integration

import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.runtime.probe.ProfileAddressNativeBindings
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
}
