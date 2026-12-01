package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeDesktopStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileFirefoxEchStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileFirefoxStable
import com.poyka.ripdpi.data.strategy.normalizeTlsFingerprintProfile
import com.poyka.ripdpi.data.strategy.tlsFingerprintProfileSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class DetectionResistanceSettingsTest {
    @Test
    fun `native default fingerprint migrates to chrome stable`() {
        assertEquals(TlsFingerprintProfileChromeStable, normalizeTlsFingerprintProfile("native_default"))
    }

    @Test
    fun `unknown fingerprint falls back to chrome stable`() {
        assertEquals(TlsFingerprintProfileChromeStable, normalizeTlsFingerprintProfile("mystery_profile"))
    }

    @Test
    fun `firefox fingerprint remains explicit`() {
        assertEquals(
            TlsFingerprintProfileFirefoxStable,
            normalizeTlsFingerprintProfile(TlsFingerprintProfileFirefoxStable),
        )
        assertEquals(
            TlsFingerprintProfileFirefoxEchStable,
            normalizeTlsFingerprintProfile(TlsFingerprintProfileFirefoxEchStable),
        )
    }

    @Test
    fun `fingerprint summary reports normalized label`() {
        assertEquals("Chrome stable", tlsFingerprintProfileSummary("native_default"))
        assertEquals("Firefox stable", tlsFingerprintProfileSummary(TlsFingerprintProfileFirefoxStable))
        assertEquals("Chrome desktop stable", tlsFingerprintProfileSummary(TlsFingerprintProfileChromeDesktopStable))
        assertEquals("Firefox stable (ECH)", tlsFingerprintProfileSummary(TlsFingerprintProfileFirefoxEchStable))
    }
}
