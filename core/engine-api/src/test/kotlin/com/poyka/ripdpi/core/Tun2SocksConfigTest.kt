package com.poyka.ripdpi.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Tun2SocksConfigTest {
    private val tunnelJson =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    @Test
    fun `tunnel payload requires current schema version`() {
        assertThrows(SerializationException::class.java) {
            tunnelJson.decodeFromString(Tun2SocksConfig.serializer(), """{"socks5Port":1080}""")
        }
        val current =
            tunnelJson.decodeFromString(Tun2SocksConfig.serializer(), """{"socks5Port":1080,"schemaVersion":4}""")

        assertEquals(4, Tun2SocksConfigSchemaVersion)
        assertEquals(Tun2SocksConfigSchemaVersion, current.schemaVersion)
    }

    @Test
    fun `tunnel payload emits schemaVersion on the wire`() {
        val encoded = tunnelJson.encodeToString(Tun2SocksConfig.serializer(), Tun2SocksConfig(socks5Port = 1080))

        assertTrue("tunnel payload must carry schemaVersion", encoded.contains("\"schemaVersion\":4"))
        assertTrue(
            "tunnel payload must default ICMP UID policy to false",
            encoded.contains("\"uidPolicyAllowIcmp\":false"),
        )
    }
}
