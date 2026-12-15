package com.poyka.ripdpi.data.subscription.format

import com.poyka.ripdpi.data.ProxyProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [ClashSubscriptionParser]: maps the `proxies:` array of a
 * Clash / Clash.Meta YAML subscription into [ProxyProfile] records.
 */
class ClashSubscriptionParserTest {
    private val groupId = "sub-clash"

    @Test
    fun `Mihomo Vision permits UDP 443 only when UDP is enabled`() {
        fun flow(option: String) = (clashVless(option).profiles.single() as ProxyProfile.VlessReality).flow
        assertEquals("xtls-rprx-vision-udp443", flow("udp: true"))
        assertEquals("xtls-rprx-vision", flow("udp: false"))
    }

    private fun clashVless(option: String): ClashSubscriptionResult =
        ClashSubscriptionParser.parse(
            """
            proxies:
              - type: vless
                server: relay.example
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                flow: xtls-rprx-vision
                reality-opts:
                  public-key: AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=
                $option
            """.trimIndent(),
            groupId,
        )

    @Test
    fun `VLESS rejects unsupported framing without including option values`() {
        for (option in listOf(
            "smux: {enabled: true}",
            "smux: true",
            "encryption: private-key",
            "packet-encoding: packetaddr",
            "packet-addr: true",
        )) {
            val result = clashVless(option)
            assertTrue(option, result.profiles.isEmpty())
            assertEquals("node 0 vless uses unsupported framing", result.errors.single().reason)
        }
        for (option in listOf("smux: {enabled: false}", "encryption: none", "packet-encoding: xudp")) {
            assertTrue(option, clashVless(option).errors.isEmpty())
        }
    }

    @Test
    fun `VLESS cannot drop an intermediate proxy`() {
        val result = clashVless("dialer-proxy: private-hop")
        assertTrue(result.profiles.isEmpty())
        assertEquals("node 0 vless uses unsupported dialer-proxy", result.errors.single().reason)
    }

    @Test
    fun `omitted REALITY flow stays empty instead of enabling Vision`() {
        val payload =
            """
            proxies:
              - name: omitted-flow
                type: vless
                server: relay.example
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                reality-opts:
                  public-key: AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=
            """.trimIndent()
        val result = ClashSubscriptionParser.parse(payload, groupId)
        assertTrue(result.errors.isEmpty())
        assertEquals("", (result.profiles.single() as ProxyProfile.VlessReality).flow)
    }

    @Test
    fun `explicit empty REALITY flow is preserved instead of enabling Vision`() {
        val payload =
            """
            proxies:
              - name: no-flow
                type: vless
                server: relay.example
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                flow: ""
                reality-opts:
                  public-key: AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=
            """.trimIndent()
        val result = ClashSubscriptionParser.parse(payload, groupId)
        assertTrue(result.errors.isEmpty())
        assertEquals("", (result.profiles.single() as ProxyProfile.VlessReality).flow)
    }

    @Test
    fun `detects clash yaml by the proxies top level key`() {
        assertTrue(ClashSubscriptionParser.looksLikeClash("proxies:\n  - {}"))
        assertFalse(ClashSubscriptionParser.looksLikeClash("{\"outbounds\":[]}"))
        assertFalse(ClashSubscriptionParser.looksLikeClash("vless://uuid@host:443"))
    }

    @Test
    fun `parses ss vless trojan hysteria2 nodes and round-trips removed vmess as raw`() {
        val yaml =
            """
            proxies:
              - name: ss-node
                type: ss
                server: ss.example.com
                port: 8388
                cipher: aes-256-gcm
                password: ss-secret
              - name: vmess-node
                type: vmess
                server: vmess.example.com
                port: 443
                uuid: 11111111-1111-1111-1111-111111111111
              - name: vless-node
                type: vless
                server: vless.example.com
                port: 443
                uuid: 22222222-2222-2222-2222-222222222222
                reality-opts:
                  public-key: pk
                  short-id: sid
              - name: trojan-node
                type: trojan
                server: trojan.example.com
                port: 443
                password: trojan-secret
              - name: hy2-node
                type: hysteria2
                server: hy2.example.com
                port: 8443
                password: hy2-secret
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertTrue(result.errors.isEmpty())
        assertEquals(5, result.profiles.size)

        val ss = result.profiles[0]
        assertTrue(ss is ProxyProfile.Shadowsocks)
        ss as ProxyProfile.Shadowsocks
        assertEquals("ss.example.com", ss.server)
        assertEquals(8388, ss.serverPort)
        assertEquals("aes-256-gcm", ss.method)
        assertEquals("ss-secret", ss.password)

        // vmess was removed: the node has no first-class subtype and round-trips as raw config.
        val vmess = result.profiles[1]
        assertTrue(vmess is ProxyProfile.RawConfig)

        // reality-opts on the node routes it to the REALITY variant.
        val vless = result.profiles[2]
        assertTrue(vless is ProxyProfile.VlessReality)
        assertEquals("22222222-2222-2222-2222-222222222222", (vless as ProxyProfile.VlessReality).uuid)

        val trojan = result.profiles[3]
        assertTrue(trojan is ProxyProfile.Trojan)
        assertEquals("trojan-secret", (trojan as ProxyProfile.Trojan).password)

        val hy2 = result.profiles[4]
        assertTrue(hy2 is ProxyProfile.Hysteria2)
        assertEquals("hy2-secret", (hy2 as ProxyProfile.Hysteria2).password)
    }

    @Test
    fun `ignores unknown fields on a node`() {
        val yaml =
            """
            proxies:
              - name: extra-fields
                type: trojan
                server: trojan.example.com
                port: 443
                password: test-value
                udp: true
                sni: trojan.example.com
                skip-cert-verify: false
                some-future-key: whatever
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertTrue(result.errors.isEmpty())
        assertEquals(1, result.profiles.size)
        assertTrue(result.profiles.single() is ProxyProfile.Trojan)
    }

    @Test
    fun `hysteria identity and salamander fields are preserved`() {
        val yaml =
            """
            proxies:
              - name: hy2
                type: hysteria2
                server: 203.0.113.9
                port: 443
                password: test-value
                sni: hy.example
                skip-cert-verify: true
                obfs: salamander
                obfs-password: obfs-test-value
            """.trimIndent()

        val profile = ClashSubscriptionParser.parse(yaml, groupId).profiles.single() as ProxyProfile.Hysteria2

        assertEquals("hy.example", profile.serverName)
        assertEquals(true, profile.insecure)
        assertEquals("obfs-test-value", profile.obfsPassword)
    }

    @Test
    fun `hysteria2 fingerprint is kept as the certificate pin (REL-3)`() {
        val pin = (0 until 32).joinToString("") { "%02x".format(it * 5 + 1) }
        val yaml =
            """
            proxies:
              - name: hy2
                type: hysteria2
                server: 203.0.113.9
                port: 443
                password: test-value
                skip-cert-verify: true
                fingerprint: "${pin.uppercase().chunked(2).joinToString(":")}"
            """.trimIndent()

        val profile = ClashSubscriptionParser.parse(yaml, groupId).profiles.single() as ProxyProfile.Hysteria2

        assertEquals(true, profile.insecure)
        assertEquals(pin, profile.pinSha256)
    }

    @Test
    fun `hysteria2 fingerprint without skip-cert-verify pins instead of CA validation like mihomo`() {
        val pin = (0 until 32).joinToString("") { "%02x".format(it * 3 + 2) }
        val yaml =
            """
            proxies:
              - name: hy2
                type: hysteria2
                server: 203.0.113.9
                port: 443
                password: test-value
                fingerprint: $pin
            """.trimIndent()

        val profile = ClashSubscriptionParser.parse(yaml, groupId).profiles.single() as ProxyProfile.Hysteria2

        assertEquals(true, profile.insecure)
        assertEquals(pin, profile.pinSha256)
    }

    @Test
    fun `hysteria2 node with a malformed fingerprint is rejected`() {
        val yaml =
            """
            proxies:
              - name: hy2
                type: hysteria2
                server: 203.0.113.9
                port: 443
                password: test-value
                skip-cert-verify: true
                fingerprint: not-a-sha256
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertTrue(result.profiles.isEmpty())
        assertEquals(0, result.errors.single().nodeIndex)
    }

    @Test
    fun `maps unmappable proxy types to raw config`() {
        val yaml =
            """
            proxies:
              - name: socks-node
                type: socks5
                server: socks.example.com
                port: 1080
              - name: http-node
                type: http
                server: http.example.com
                port: 8080
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertTrue(result.errors.isEmpty())
        assertEquals(2, result.profiles.size)
        assertTrue(result.profiles.all { it is ProxyProfile.RawConfig })
        assertEquals("socks-node", result.profiles[0].displayName)
    }

    @Test
    fun `maps anytls nodes to anytls profiles`() {
        val yaml =
            """
            proxies:
              - name: anytls-node
                type: anytls
                server: anytls.example.com
                port: 443
                password: anytls-secret
                sni: front.example
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertTrue(result.errors.isEmpty())
        val profile = result.profiles.single()
        assertTrue(profile is ProxyProfile.AnyTls)
        profile as ProxyProfile.AnyTls
        assertEquals("anytls.example.com", profile.server)
        assertEquals(443, profile.serverPort)
        assertEquals("front.example", profile.serverName)
        assertEquals("anytls-secret", profile.password)
    }

    @Test
    fun `surfaces a typed error with the failing node index for a malformed node`() {
        val yaml =
            """
            proxies:
              - name: good-node
                type: trojan
                server: trojan.example.com
                port: 443
                password: secret
              - name: broken-node
                type: ss
                server: ss.example.com
                cipher: aes-256-gcm
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertEquals(1, result.profiles.size)
        assertEquals(1, result.errors.size)
        assertEquals(1, result.errors.single().nodeIndex)
    }

    @Test
    fun `non-clash payload yields an empty result without throwing`() {
        val result = ClashSubscriptionParser.parse("vless://uuid@host:443", groupId)

        assertTrue(result.profiles.isEmpty())
        assertEquals(1, result.errors.size)
    }

    @Test
    fun `completely malformed yaml surfaces a parse error rather than throwing`() {
        val result = ClashSubscriptionParser.parse("proxies:\n  - : : : not yaml : :", groupId)

        assertTrue(result.profiles.isEmpty())
        assertTrue(result.errors.isNotEmpty())
    }

    @Test
    fun `assigns the supplied group id to every parsed profile`() {
        val yaml =
            """
            proxies:
              - name: n
                type: trojan
                server: t.example.com
                port: 443
                password: p
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertTrue(result.profiles.all { it.groupId == groupId })
    }

    @Test
    fun `trojan node keeps its sni for an ip server`() {
        val yaml =
            """
            proxies:
              - name: trojan-sni
                type: trojan
                server: 203.0.113.5
                port: 443
                password: p
                sni: cdn.example.com
            """.trimIndent()

        val trojan = ClashSubscriptionParser.parse(yaml, groupId).profiles.single() as ProxyProfile.Trojan

        assertEquals("cdn.example.com", trojan.serverName)
    }

    @Test
    fun `nodes with a plugin or a non-tcp network are rejected`() {
        val yaml =
            """
            proxies:
              - name: ss-obfs
                type: ss
                server: ss.example.com
                port: 8388
                cipher: aes-256-gcm
                password: ss-secret
                plugin: obfs
                plugin-opts:
                  mode: tls
              - name: trojan-ws
                type: trojan
                server: t.example.com
                port: 443
                password: p
                network: ws
              - name: vless-grpc
                type: vless
                server: v.example.com
                port: 443
                uuid: 22222222-2222-2222-2222-222222222222
                network: grpc
            """.trimIndent()

        val result = ClashSubscriptionParser.parse(yaml, groupId)

        assertTrue(result.profiles.isEmpty())
        assertEquals(listOf(0, 1, 2), result.errors.map { it.nodeIndex })
    }
}
