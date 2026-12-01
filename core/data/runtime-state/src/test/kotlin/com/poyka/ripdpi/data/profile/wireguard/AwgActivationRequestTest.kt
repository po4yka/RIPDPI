package com.poyka.ripdpi.data.profile.wireguard

import com.poyka.ripdpi.serialization.RipDpiContractJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Tests for [AwgProfileForm.toActivationRequest]: the pure projection of the
 * editor form (plus the editor-only transport fields) into the self-contained
 * [AwgActivationRequest] the service layer hands to the AmneziaWG runtime.
 */
class AwgActivationRequestTest {
    @Test
    fun `runtime readiness accepts supported WSS endpoints`() {
        listOf(
            "wss://vpn.example.com",
            "wss://vpn.example.com:8443/wg?profile=a",
            "wss://[2001:db8::1]:8443/wg",
        ).forEach {
            runtimeRequest().copy(carrier = AwgActivationRequest.CARRIER_WS, carrierWsUrl = it).requireRuntimeReady()
        }
    }

    @Test
    fun `runtime readiness rejects invalid WSS endpoints before native startup`() {
        listOf(
            "",
            "ws://vpn.example.com/wg",
            "https://vpn.example.com",
            "wss://",
            "wss://user:secret@vpn.example.com/wg",
            "wss://vpn.example.com/wg#secret",
            "wss://vpn.example.com:99999/wg",
        ).forEach { url ->
            val error =
                assertThrows(IllegalArgumentException::class.java) {
                    runtimeRequest()
                        .copy(
                            carrier = AwgActivationRequest.CARRIER_WS,
                            carrierWsUrl = url,
                        ).requireRuntimeReady()
                }
            assertEquals("AmneziaWG WS carrier requires a valid WSS URL without userinfo or a fragment", error.message)
        }
    }

    @Test
    fun `runtime validates endpoints locally without disclosing the host`() {
        for (host in listOf("vpn.example.com", "192.0.2.1", "2001:db8::1", "localhost")) {
            runtimeRequest().copy(endpointHost = host).requireRuntimeReady()
        }
        for (host in listOf("vpn.example.com/path", "192.0.2.256", "vpn.example.com:51820", "2001:db8:::1")) {
            val error =
                assertThrows(AwgActivationInputException::class.java) {
                    runtimeRequest().copy(endpointHost = host).requireRuntimeReady()
                }
            assertEquals(AwgActivationField.EndpointHost, error.field)
            assertTrue(host !in error.message.orEmpty())
        }
    }

    @Test
    fun `runtime readiness accepts numeric dual stack policy without resolving an endpoint`() {
        runtimeRequest()
            .copy(
                interfaceAddressV6 = "FD00:0000:0000:0000:0000:0000:0000:0002/128",
                dnsServers = listOf("10.8.0.1", "FD00:0:0:0:0:0:0:1"),
                allowedIps = listOf("10.8.0.0/24", "FD00::/64"),
            ).requireRuntimeReady()
    }

    @Test
    fun `runtime readiness retains both default routes with only an IPv4 interface`() {
        val request = runtimeRequest().copy(allowedIps = listOf("0.0.0.0/0", "::/0"))
        request.requireRuntimeReady()
        assertEquals(listOf("0.0.0.0/0", "::/0"), request.allowedIps)
    }

    @Test
    fun `runtime readiness rejects malformed or mismatched interface policy`() {
        val request = runtimeRequest()
        val invalidRequests =
            listOf(
                request.copy(interfaceAddressV6 = "fd00:::2/128"),
                request.copy(interfaceAddressV6 = "fd00::gg/128"),
                request.copy(interfaceAddressV6 = "1:2:3:4:5:6:7/128"),
                request.copy(interfaceAddressV6 = "[fd00::2]/128"),
                request.copy(interfaceAddressV6 = "fe80::2%wlan0/64"),
                request.copy(interfaceAddressV6 = "::ffff:192.0.2.1/128"),
                request.copy(interfaceAddressV6 = "fd00::2/129"),
                request.copy(interfaceAddressV6 = "fd00::2/+64"),
                request.copy(interfaceAddressV6 = "fd00::2/064"),
                request.copy(interfaceAddressV4 = "10.8.0.2/033"),
                request.copy(dnsServers = listOf("dns.example.com")),
                request.copy(dnsServers = listOf("1.1.1.1/32")),
                request.copy(dnsServers = listOf("1.1.1.999")),
                request.copy(dnsServers = listOf("01.1.1.1")),
                request.copy(dnsServers = listOf("")),
                request.copy(dnsServers = listOf("fd00::1")),
                request.copy(allowedIps = emptyList()),
                request.copy(allowedIps = listOf("example.com/24")),
                request.copy(allowedIps = listOf("10.0.0.0/33")),
                request.copy(allowedIps = listOf("0.0.0.0/+0")),
                request.copy(allowedIps = listOf("::/0")),
                request.copy(allowedIps = listOf("0.0.0.0/0", "fd00:::0/64")),
                request.copy(interfaceAddressV6 = "fd00::2/128", allowedIps = listOf("fd00:::0/64")),
                request.copy(interfaceAddressV6 = "fd00::2/128", allowedIps = listOf("::/129")),
            )

        invalidRequests.forEachIndexed { index, invalid ->
            assertThrows("invalid interface policy case $index", IllegalArgumentException::class.java) {
                invalid.requireRuntimeReady()
            }
        }
    }

    private fun runtimeRequest(): AwgActivationRequest =
        AwgActivationRequest(
            profileId = "awg-runtime-ready",
            privateKey = Base64.getEncoder().encodeToString(ByteArray(32) { 1 }),
            peerPublicKey = Base64.getEncoder().encodeToString(ByteArray(32) { 2 }),
            endpointHost = "vpn.example.com",
            endpointPort = 51820,
            interfaceAddressV4 = "10.8.0.2/32",
        )

    private fun form() =
        AwgProfileForm(
            server = "vpn.example.com",
            serverPort = 51820,
            interfacePrivateKey = "privkey==",
            peerPublicKey = "peerpub==",
            presharedKey = "psk==",
            jc = 4,
            jmin = 40,
            jmax = 70,
            s1 = 50,
            s2 = 100,
            s3 = 7,
            s4 = 9,
            h1 = "1000000001",
            h2 = "1000000002",
            h3 = "1000000003",
            h4 = "1000000004",
            i1 = "<b 0xdeadbeef>",
            i5 = "<b 0xcafe>",
            cohortId = "rtk_south",
        )

    @Test
    fun `identity, PSK and transport fields project verbatim`() {
        val request =
            form().toActivationRequest(
                profileId = "awg-1",
                interfaceAddressV4 = "10.8.0.2/32",
                mtu = 1280,
                persistentKeepalive = 25,
            )

        assertEquals("awg-1", request.profileId)
        assertEquals("vpn.example.com", request.endpointHost)
        assertEquals(51820, request.endpointPort)
        assertEquals("privkey==", request.privateKey)
        assertEquals("peerpub==", request.peerPublicKey)
        assertEquals("psk==", request.presharedKey)
        assertEquals("10.8.0.2/32", request.interfaceAddressV4)
        assertEquals(1280, request.mtu)
        assertEquals(25, request.persistentKeepalive)
    }

    @Test
    fun `the full obfuscation group including special junk projects`() {
        val obf =
            form().toActivationRequest(profileId = "awg-1", interfaceAddressV4 = "10.8.0.2/32").obfuscation

        assertEquals(4, obf.jc)
        assertEquals(40, obf.jmin)
        assertEquals(70, obf.jmax)
        assertEquals(50, obf.s1)
        assertEquals(100, obf.s2)
        assertEquals(7, obf.s3)
        assertEquals(9, obf.s4)
        assertEquals("1000000001", obf.h1)
        assertEquals("1000000004", obf.h4)
        assertEquals("<b 0xdeadbeef>", obf.i1)
        assertEquals("<b 0xcafe>", obf.i5)
    }

    @Test
    fun `form mapper preserves explicitly empty routes instead of selecting defaults`() {
        val request =
            form().toActivationRequest(
                profileId = "awg-1",
                interfaceAddressV4 = "10.8.0.2/32",
                allowedIps = emptyList(),
            )

        assertEquals(emptyList<String>(), request.allowedIps)
    }

    @Test
    fun `mtu and keepalive fall back to defaults when omitted`() {
        val request = form().toActivationRequest(profileId = "awg-1", interfaceAddressV4 = "10.8.0.2/32")

        assertEquals(AwgActivationRequest.DEFAULT_MTU, request.mtu)
        assertEquals(0, request.persistentKeepalive)
    }

    @Test
    fun `carrier defaults to UDP with a blank URL`() {
        val request = form().toActivationRequest(profileId = "awg-1", interfaceAddressV4 = "10.8.0.2/32")

        assertEquals(AwgActivationRequest.CARRIER_UDP, request.carrier)
        assertEquals("", request.carrierWsUrl)
    }

    @Test
    fun `a stored request without a carrier retains the UDP default`() {
        val fields = RipDpiContractJson.encodeToJsonElement(runtimeRequest()).jsonObject
        val request = RipDpiContractJson.decodeFromJsonElement<AwgActivationRequest>(JsonObject(fields - "carrier"))

        request.requireRuntimeReady()

        assertEquals(AwgActivationRequest.CARRIER_UDP, request.carrier)
    }

    @Test
    fun `runtime readiness rejects unsupported carrier tokens`() {
        for (carrier in listOf("", "future-carrier", "UDP", "ws ")) {
            assertThrows(carrier, IllegalArgumentException::class.java) {
                runtimeRequest().copy(carrier = carrier).requireRuntimeReady()
            }
        }
    }

    @Test
    fun `a WS carrier selection and its URL project verbatim`() {
        val wsForm =
            form().copy(
                carrier = AwgActivationRequest.CARRIER_WS,
                carrierWsUrl = "wss://vpn.example.com:443/path",
            )

        val request = wsForm.toActivationRequest(profileId = "awg-1", interfaceAddressV4 = "10.8.0.2/32")

        assertEquals(AwgActivationRequest.CARRIER_WS, request.carrier)
        assertEquals("wss://vpn.example.com:443/path", request.carrierWsUrl)
    }

    @Test
    fun `WS validates the WSS URL independently of the UDP host syntax`() {
        val request = runtimeRequest().copy(endpointHost = "Endpoint hint")
        assertThrows(AwgActivationInputException::class.java) { request.requireRuntimeReady() }

        request
            .copy(
                carrier = AwgActivationRequest.CARRIER_WS,
                carrierWsUrl = "wss://peer.example.com/path",
            ).requireRuntimeReady()
    }

    @Test
    fun `s3 and s4 accept padding sizes up to one packet`() {
        AwgActivationObfuscation(s3 = 0, s4 = 0).requireSupportedProfile()
        AwgActivationObfuscation(s1 = 12, s2 = 12, s3 = 12, s4 = 12).requireSupportedProfile()
        listOf(AwgActivationObfuscation(s3 = 1281), AwgActivationObfuscation(s4 = -1)).forEach {
            assertThrows(IllegalArgumentException::class.java) { it.requireSupportedProfile() }
        }
    }

    @Test
    fun `persistent keepalive ranges must start at one and must not be inverted`() {
        runtimeRequest().copy(persistentKeepalive = 25, persistentKeepaliveMax = 35).requireRuntimeReady()
        runtimeRequest().copy(persistentKeepalive = 0, persistentKeepaliveMax = 0).requireRuntimeReady()
        listOf(0 to 35, 36 to 35, 25 to 70_000).forEach { (low, high) ->
            assertThrows("$low-$high", IllegalArgumentException::class.java) {
                runtimeRequest().copy(persistentKeepalive = low, persistentKeepaliveMax = high).requireRuntimeReady()
            }
        }
    }

    @Test
    fun `awg secrets never print key material`() {
        val secrets = AwgSecrets(privateKey = "cHJpdmF0ZQ==", presharedKey = "", headerProtectionKey = "aHBr")
        val text = secrets.toString()
        assertTrue(text.contains("privateKey=<redacted>"))
        assertTrue(text.contains("presharedKey=\"\""))
        listOf("cHJpdmF0ZQ==", "aHBr").forEach { assertTrue(it, it !in text) }
    }

    @Test
    fun `activation request never prints keys, endpoint, tunnel address or carrier URL`() {
        val request =
            runtimeRequest().copy(
                presharedKey = "cHNrLXNlY3JldA==",
                carrier = AwgActivationRequest.CARRIER_WS,
                carrierWsUrl = "wss://carrier.example.net/path",
            )
        val text = request.toString()

        assertTrue(text.contains("privateKey=<redacted>"))
        assertTrue(text.contains("presharedKey=<redacted>"))
        assertTrue(text.contains("endpointPort=51820"))
        listOf(request.privateKey, "cHNrLXNlY3JldA==", "vpn.example.com", "10.8.0.2", "carrier.example.net").forEach {
            assertTrue(it, it !in text)
        }
    }

    @Test
    fun `profile form never prints keys, server or carrier URL`() {
        val form =
            form().copy(
                presharedKey = "cHNrLWZvcm0tc2VjcmV0",
                carrierWsUrl = "wss://carrier.example.net/form",
            )
        val text = form.toString()

        assertTrue(text.contains("interfacePrivateKey=<redacted>"))
        assertTrue(text.contains("presharedKey=<redacted>"))
        assertTrue(text.contains("serverPort=${form.serverPort}"))
        listOf(form.interfacePrivateKey, "cHNrLWZvcm0tc2VjcmV0", form.server, "carrier.example.net").forEach {
            assertTrue(it, it !in text)
        }
    }
}
