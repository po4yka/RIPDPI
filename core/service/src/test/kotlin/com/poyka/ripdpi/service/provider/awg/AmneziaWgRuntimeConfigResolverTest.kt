package com.poyka.ripdpi.service.provider.awg

import com.poyka.ripdpi.core.RipDpiAmneziaWgCarrierKind
import com.poyka.ripdpi.data.profile.wireguard.AwgActivationObfuscation
import com.poyka.ripdpi.data.profile.wireguard.AwgActivationRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Tests for [DefaultAmneziaWgRuntimeConfigResolver]: the pure structural copy of the
 * app-reachable [AwgActivationRequest] into the engine-api `ResolvedRipDpiAmneziaWgConfig`.
 */
class AmneziaWgRuntimeConfigResolverTest {
    private val resolver = DefaultAmneziaWgRuntimeConfigResolver()

    @Test
    fun `DNS outside AllowedIPs is rejected before native startup`() {
        assertThrows(com.poyka.ripdpi.data.status.ServiceStartupRejectedException::class.java) {
            resolver.resolve(request().copy(allowedIps = listOf("10.77.0.0/24"), dnsServers = listOf("192.0.2.53")))
        }
    }

    @Test
    fun `native peer policy retains every supplied subnet`() {
        val allowed = listOf("10.77.0.129/25", "2001:db8:1234::/48")
        assertEquals(allowed, resolver.resolve(request().copy(allowedIps = allowed)).allowedIps)
    }

    @Test
    fun `out of range MTU is rejected before native startup`() {
        listOf(0, 576, 1279, 1421, 1500, Int.MAX_VALUE).forEach { mtu ->
            assertThrows(IllegalArgumentException::class.java) { resolver.resolve(request().copy(mtu = mtu)) }
        }
    }

    private fun request() =
        AwgActivationRequest(
            profileId = "awg-uuid-1",
            privateKey = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBA=",
            peerPublicKey = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCA=",
            presharedKey = "DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDA=",
            endpointHost = "vpn.example.org",
            endpointPort = 51820,
            interfaceAddressV4 = "10.8.0.2/32",
            interfaceAddressV6 = "fd00::2/128",
            mtu = 1280,
            persistentKeepalive = 25,
            obfuscation =
                AwgActivationObfuscation(
                    jc = 4,
                    jmin = 40,
                    jmax = 70,
                    s1 = 50,
                    s2 = 100,
                    s3 = 0,
                    s4 = 0,
                    h1 = "1000000001",
                    h4 = "1000000004",
                    i1 = "<b 0xdeadbeef>",
                    i5 = "<b 0xcafe>",
                ),
        )

    @Test
    fun `identity, PSK and transport fields copy verbatim`() {
        val config = resolver.resolve(request())

        assertEquals(true, config.enabled)
        assertEquals("awg-uuid-1", config.profileId)
        assertEquals("BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBA=", config.privateKey)
        assertEquals("CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCA=", config.peerPublicKey)
        assertEquals("DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDA=", config.presharedKey)
        assertEquals("vpn.example.org", config.endpointHost)
        assertEquals(51820, config.endpointPort)
        assertEquals("10.8.0.2/32", config.interfaceAddressV4)
        assertEquals("fd00::2/128", config.interfaceAddressV6)
        assertEquals(1280, config.mtu)
        assertEquals(25, config.persistentKeepalive)
    }

    @Test
    fun `the safe obfuscation group including zero S3-S4 and I1-I5 copies through`() {
        val amnezia = resolver.resolve(request()).amnezia

        assertEquals(4, amnezia.jc)
        assertEquals(40, amnezia.jmin)
        assertEquals(70, amnezia.jmax)
        assertEquals(50, amnezia.s1)
        assertEquals(100, amnezia.s2)
        assertEquals(0, amnezia.s3)
        assertEquals(0, amnezia.s4)
        assertEquals("1000000001", amnezia.h1)
        assertEquals("1000000004", amnezia.h4)
        assertEquals("<b 0xdeadbeef>", amnezia.i1)
        assertEquals("<b 0xcafe>", amnezia.i5)
    }

    @Test
    fun `awg 3x keys, the keepalive range and S3-S4 with header protection copy through`() {
        val v3 =
            com.poyka.ripdpi.data.wireguard.AmneziaWgV3Parameters(
                contentPaddingAddition = "10-100",
                rekeyAfterTime = "100-120",
                randomTrailers = true,
                disableCookies = true,
            )
        val ranged = request().copy(persistentKeepaliveMax = 35, obfuscation = request().obfuscation.copy(v3 = v3))
        val config = resolver.resolve(ranged)
        assertEquals(25 to 35, config.persistentKeepalive to config.persistentKeepaliveMax)
        assertEquals(v3, config.amnezia.v3)

        val key =
            com.poyka.ripdpi.data.wireguard
                .AwgHeaderProtectionKey("AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM=")
        val protected =
            ranged.copy(
                obfuscation =
                    ranged.obfuscation.copy(
                        s1 = 12,
                        s2 = 24,
                        s3 = 12,
                        s4 = 12,
                        v3 = v3.copy(headerProtectionKey = key),
                    ),
            )
        for (size in listOf(0, 11)) {
            val obfuscation = protected.obfuscation
            listOf(
                obfuscation.copy(s1 = size),
                obfuscation.copy(s2 = size),
                obfuscation.copy(s3 = size),
                obfuscation.copy(s4 = size),
            ).forEach { invalid ->
                assertThrows(
                    IllegalArgumentException::class.java,
                ) { resolver.resolve(protected.copy(obfuscation = invalid)) }
            }
        }
        val resolved = resolver.resolve(protected)
        assertEquals(12 to 12, resolved.amnezia.s3 to resolved.amnezia.s4)
        assertEquals(key, resolved.amnezia.v3.headerProtectionKey)
        assertThrows(
            IllegalArgumentException::class.java,
        ) { resolver.resolve(ranged.copy(persistentKeepaliveMax = 10)) }
    }

    @Test
    fun `the local SOCKS inbound binds to loopback`() {
        val config = resolver.resolve(request())

        assertEquals("127.0.0.1", config.localSocksHost)
        assertEquals(10808, config.localSocksPort)
    }

    @Test
    fun `a blank private key is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(privateKey = ""))
        }
    }

    @Test
    fun `a URL-safe-only private key is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(privateKey = "_".repeat(42) + "8="))
        }
    }

    @Test
    fun `an unpadded private key is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(privateKey = request().privateKey.dropLast(1)))
        }
    }

    @Test
    fun `a noncanonical private key is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(privateKey = "B".repeat(43) + "="))
        }
    }

    @Test
    fun `a whitespace preshared key is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(presharedKey = "   "))
        }
    }

    @Test
    fun `a blank interface address is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(interfaceAddressV4 = ""))
        }
    }

    @Test
    fun `an invalid interface CIDR is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(interfaceAddressV4 = "not-a-cidr"))
        }
    }

    @Test
    fun `a non-positive endpoint port is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(endpointPort = 0))
        }
    }

    @Test
    fun `the carrier defaults to UDP`() {
        val config = resolver.resolve(request())

        assertEquals(RipDpiAmneziaWgCarrierKind.Udp, config.carrier)
        assertEquals("", config.carrierWsUrl)
    }

    @Test
    fun `a WS carrier with a URL maps to the WS kind`() {
        val config =
            resolver.resolve(
                request().copy(
                    carrier = AwgActivationRequest.CARRIER_WS,
                    carrierWsUrl = "wss://carrier.example.org:443/wg",
                ),
            )

        assertEquals(RipDpiAmneziaWgCarrierKind.Ws, config.carrier)
        assertEquals("wss://carrier.example.org:443/wg", config.carrierWsUrl)
    }

    @Test
    fun `a WS carrier without a URL is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            resolver.resolve(request().copy(carrier = AwgActivationRequest.CARRIER_WS, carrierWsUrl = ""))
        }
    }

    @Test
    fun `unsupported carriers fail before a native configuration is produced`() {
        for (carrier in listOf("", "future-carrier", "UDP", "ws ")) {
            assertThrows(carrier, IllegalArgumentException::class.java) {
                resolver.resolve(request().copy(carrier = carrier, carrierWsUrl = "wss://carrier.example.org/wg"))
            }
        }
    }

    @Test
    fun `non-zero S3 and S4 copy through to the runtime config`() {
        val s3Only = resolver.resolve(request().copy(obfuscation = request().obfuscation.copy(s3 = 1)))
        val s4Only = resolver.resolve(request().copy(obfuscation = request().obfuscation.copy(s4 = 1)))

        assertEquals(1 to 0, s3Only.amnezia.s3 to s3Only.amnezia.s4)
        assertEquals(0 to 1, s4Only.amnezia.s3 to s4Only.amnezia.s4)
    }
}
