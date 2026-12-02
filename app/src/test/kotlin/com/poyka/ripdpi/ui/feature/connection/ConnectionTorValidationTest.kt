package com.poyka.ripdpi.ui.feature.connection

import com.poyka.ripdpi.data.RelayKindTor
import com.poyka.ripdpi.ui.screens.connection.state.validateConfigDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionTorValidationTest {
    @Test
    fun `Tor validates bridge credentials before save`() {
        val cert = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMw"
        val draft = ConnectionDraft(relayEnabled = true, relayKind = RelayKindTor)
        assertEquals("required", validateConfigDraft(draft)[ConnectionFieldRelayCredentials])
        listOf(
            "Bridge 192.0.2.1:443",
            "snowflake - 0BAC39417268B96B9F514E7F63FA6FBA1A788955",
            "snowflake - 0BAC39417268B96B9F514E7F63FA6FBA1A788955 url=broker.example",
            "snowflake - 0BAC39417268B96B9F514E7F63FA6FBA1A788955 url=https://broker.example/ sqscreds=opaque",
            "obfs4 192.0.2.1:443 0BAC39417268B96B9F514E7F63FA6FBA1A788955 cert=invalid iat-mode=0",
            "obfs4 192.0.2.1:443 0BAC39417268B96B9F514E7F63FA6FBA1A788955 cert=$cert",
            "obfs4 192.0.2.1:443 0BAC39417268B96B9F514E7F63FA6FBA1A788955 cert=$cert iat-mode=3",
            "webtunnel 192.0.2.1:443 0BAC39417268B96B9F514E7F63FA6FBA1A788955 url=http://bridge.example/secret",
            "webtunnel 192.0.2.1:443 0BAC39417268B96B9F514E7F63FA6FBA1A788955 url=https://bridge.example/",
        ).forEach { line ->
            assertEquals(
                line,
                "invalid",
                validateConfigDraft(draft.copy(relayPtBridgeLine = line))[ConnectionFieldRelayCredentials],
            )
        }
        listOf(
            "obfs4 192.0.2.1:443 0BAC39417268B96B9F514E7F63FA6FBA1A788955 cert=$cert iat-mode=0",
            "Bridge snowflake 192.0.2.1:80 0BAC39417268B96B9F514E7F63FA6FBA1A788955 url=https://broker.example/",
            "webtunnel [2001:db8::1]:443 0BAC39417268B96B9F514E7F63FA6FBA1A788955 url=https://bridge.example/secret",
        ).forEach { line ->
            assertNull(line, validateConfigDraft(draft.copy(relayPtBridgeLine = line))[ConnectionFieldRelayCredentials])
        }
    }
}
