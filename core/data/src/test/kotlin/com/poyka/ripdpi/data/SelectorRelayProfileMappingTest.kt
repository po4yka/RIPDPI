package com.poyka.ripdpi.data

import com.poyka.ripdpi.data.relay.Hysteria2PortHopping
import com.poyka.ripdpi.data.relay.MieruHandshakeDefault
import com.poyka.ripdpi.data.relay.MieruNoncePattern
import com.poyka.ripdpi.data.relay.MieruTcpFragment
import com.poyka.ripdpi.data.relay.MieruTrafficPattern
import com.poyka.ripdpi.data.relay.RelayVlessFlowVision
import com.poyka.ripdpi.data.relay.RelayVlessFlowVisionUdp443
import com.poyka.ripdpi.data.relay.validateNativeRelayProfile
import com.poyka.ripdpi.data.subscription.SingBoxParseResult
import com.poyka.ripdpi.data.subscription.SingBoxSubscriptionParser
import com.poyka.ripdpi.data.subscription.format.ClashSubscriptionParser
import com.poyka.ripdpi.data.subscription.uri.ProxyUriCodec
import com.poyka.ripdpi.serialization.RipDpiEncodeDefaultsJson
import com.poyka.ripdpi.serialization.RipDpiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectorRelayProfileMappingTest {
    @Test
    fun `TCP only VLESS survives storage without enabling UDP or unsafe sharing`() {
        val key = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        val clash =
            """
            proxies:
              - type: vless
                server: relay.example
                port: 443
                uuid: example
                flow: xtls-rprx-vision
                reality-opts: {public-key: "$key"}
                udp: false
            """.trimIndent()
        val member = ClashSubscriptionParser.parse(clash, "group").profiles.single()
        val singBox = """{"type":"vless","server":"relay.example","server_port":443,"uuid":"example",
            "network":"tcp","flow":"xtls-rprx-vision","tls":{"enabled":true,"reality":{"public_key":"$key"}}}"""
        val plain = """{"type":"vless","server":"relay.example","server_port":443,"uuid":"example",
            "network":"tcp","transport":{"type":"xhttp"},"tls":{"enabled":true}}"""
        for (profile in listOf(member, tcpOnlyVless(singBox), tcpOnlyVless(plain))) {
            val stored = storedProfile(profile)
            assertFalse(checkNotNull(mapRelayProfile(stored)).profile.udpEnabled)
            assertNull(ProxyUriCodec.encodeOrNull(stored))
        }
        val omitted = ClashSubscriptionParser.parse(clash.replace("udp: false", ""), "group").profiles.single()
        assertFalse(checkNotNull(mapRelayProfile(omitted)).profile.udpEnabled)
        val tcp = (member as ProxyProfile.VlessReality).copy(flow = "")
        assertTrue(ProxyUriCodec.encodeOrNull(tcp) != null)
        val enabled = ClashSubscriptionParser.parse(clash.replace("udp: false", "udp: true"), "group")
        assertTrue(checkNotNull(mapRelayProfile(enabled.profiles.single())).profile.udpEnabled)
    }

    private fun tcpOnlyVless(input: String): ProxyProfile =
        (SingBoxSubscriptionParser.parse(input, "group") as SingBoxParseResult.Success).profiles.single()

    @Test
    fun `typed TUIC survives profile storage and maps all native options`() {
        val imported =
            com.poyka.ripdpi.data.subscription.uri.ProxyUriCodec.parse(
                "tuic://11111111-2222-3333-4444-555555555555:fixture@203.0.113.7:8443/" +
                    "?sni=tls.example&alpn=tuic%2Ch3&congestion_control=cubic#Node",
            ) as ProxyProfile.Tuic
        val mapped = checkNotNull(mapRelayProfile(storedProfile(imported)))

        assertEquals(RelayKindTuicV5, mapped.profile.kind)
        assertEquals("203.0.113.7", mapped.profile.server)
        assertEquals(8443, mapped.profile.serverPort)
        assertEquals("tls.example", mapped.profile.serverName)
        assertEquals("cubic", mapped.profile.tuicCongestionControl)
        assertEquals("tuic,h3", mapped.profile.tuicAlpn)
        assertTrue(mapped.profile.udpEnabled)
        assertFalse(mapped.profile.tuicZeroRtt)
        assertEquals(imported.uuid, mapped.credentials.tuicUuid)
        assertEquals("fixture", mapped.credentials.tuicPassword)
    }

    @Test
    fun `imported bounded XHTTP survives profile and relay storage`() {
        val payload = """{"outbounds":[{"type":"vless","tag":"p1","server":"relay.example",
            "server_port":443,"uuid":"55555555-5555-5555-5555-555555555555",
            "tls":{"enabled":true,"server_name":"relay.example"},
            "transport":{"type":"xhttp","path":"/stream","mode":"stream-up",
            "xmux":{"maxConnections":2,"hMaxRequestTimes":0,"hMaxReusableSecs":0,"cMaxReuseTimes":0}}}]}"""
        val parsed = SingBoxSubscriptionParser.parse(payload, "group") as SingBoxParseResult.Success
        val imported = parsed.profiles.single() as ProxyProfile.Vless
        val stored = storedProfile(imported)
        val relay = checkNotNull(mapRelayProfile(stored)).profile
        val restored = RipDpiJson.decodeFromString<RelayProfileRecord>(RipDpiEncodeDefaultsJson.encodeToString(relay))

        assertEquals(2, imported.xhttpMaxConnections)
        assertEquals(imported, stored)
        assertEquals(2, restored.xhttpMaxConnections)
    }

    @Test
    fun `Shadowsocks imports enable UDP only for SS2022 and preserve TCP credentials`() {
        listOf(
            "aes-128-gcm" to "legacy-test-key",
            "aes-256-gcm" to "legacy-test-key",
            "chacha20-ietf-poly1305" to "legacy-test-key",
            "2022-blake3-aes-128-gcm" to "AAECAwQFBgcICQoLDA0ODw==",
            "2022-blake3-aes-256-gcm" to "Zml4dHVyZS1wc2stYWVzMjU2Z2NtLTMyYnl0ZWtleSE=",
            "2022-blake3-chacha20-poly1305" to "Zml4dHVyZS1wc2stY2hhY2hhMjBwb2x5MTMwNS1rZXk=",
        ).forEach { (method, password) ->
            val imported = ProxyProfile.Shadowsocks("ss", "ss", "group", "ss.example", 8388, method, password)
            val mapped = checkNotNull(mapRelayProfile(imported))
            assertEquals(method, method.startsWith("2022-"), mapped.profile.udpEnabled)
            assertEquals(method, mapped.credentials.shadowsocksMethod)
            assertEquals(password, mapped.credentials.shadowsocksPassword)
        }
    }

    @Test
    fun `canonical selector mapping has stable timestamp and complete credential bytes`() {
        val member = member("original")
        val first = checkNotNull(mapRelayProfile(member))
        val second = checkNotNull(mapRelayProfile(member))

        assertEquals(0L, first.credentials.updatedAtEpochMillis)
        assertEquals(first, second)
        assertEquals(encoded(first.credentials), encoded(second.credentials))
        assertEquals(member.password, first.credentials.trojanPassword)
        assertEquals(member.server, first.profile.server)
        assertEquals(member.serverName, first.profile.serverName)
    }

    @Test
    fun `changing selector secret remains significant in canonical credential material`() {
        val original = checkNotNull(mapRelayProfile(member("original")))
        val changed = checkNotNull(mapRelayProfile(member("changed")))

        assertEquals(original.profile, changed.profile)
        assertNotEquals(encoded(original.credentials), encoded(changed.credentials))
        assertEquals(0L, changed.credentials.updatedAtEpochMillis)
    }

    @Test
    fun `hysteria2 certificate pin reaches the relay credentials with insecure (REL-3)`() {
        val pin = "ab".repeat(32)
        val profile =
            ProxyProfile.Hysteria2(
                id = "hy2",
                displayName = "hy2",
                groupId = "group-a",
                server = "hy2.example",
                serverPort = 443,
                password = "hy2-fixture-pw",
                insecure = true,
                pinSha256 = pin,
            )

        val credentials = checkNotNull(mapRelayProfile(profile)).credentials

        assertEquals(true, credentials.hysteriaInsecure)
        assertEquals(pin, credentials.hysteriaPinSha256)
    }

    @Test
    fun `anytls certificate pin reaches the relay credentials`() {
        val pin = "ab".repeat(32)
        val profile =
            ProxyProfile.AnyTls(
                id = "at",
                displayName = "at",
                groupId = "group-a",
                server = "at.example",
                serverPort = 443,
                serverName = "at.example",
                password = "at-fixture-pw",
                pinSha256 = pin,
            )

        assertEquals(pin, checkNotNull(mapRelayProfile(profile)).credentials.anyTlsPinSha256)
    }

    @Test
    fun `stored imported Reality Vision profiles preserve UDP capability`() {
        listOf(RelayVlessFlowVision, RelayVlessFlowVisionUdp443).forEach { flow ->
            val imported = importedReality(flow)
            val stored = storedProfile(imported)
            val mapped = checkNotNull(mapRelayProfile(stored))

            assertEquals(imported, stored)
            assertEquals(RelayKindVlessReality, mapped.profile.kind)
            assertEquals(RelayVlessTransportRealityTcp, mapped.profile.vlessTransport)
            assertEquals(flow, mapped.profile.vlessFlow)
            assertTrue(flow, mapped.profile.udpEnabled)
            assertEquals(imported.uuid, mapped.credentials.vlessUuid)
        }
    }

    @Test
    fun `flowless Reality TCP stays TCP only while flowless xHTTP maps XUDP after storage`() {
        val reality = importedReality(RelayVlessFlowVision)
        val unsupported = listOf(reality.copy(flow = ""), reality.copy(flow = " "))
        val xhttp =
            listOf(
                reality.copy(xhttpPath = "/stream", flow = ""),
                reality.copy(xhttpHost = "front.example", flow = ""),
                reality.copy(xhttpPath = "", flow = ""),
            )
        listOf(reality.copy(flow = "unsupported-flow"), reality.copy(xhttpPath = "/stream")).forEach { profile ->
            assertTrue(runCatching { mapRelayProfile(storedProfile(profile)) }.isFailure)
        }
        unsupported.forEach { profile ->
            assertFalse(checkNotNull(mapRelayProfile(storedProfile(profile))).profile.udpEnabled)
        }
        xhttp.forEach { profile ->
            assertTrue(checkNotNull(mapRelayProfile(storedProfile(profile))).profile.udpEnabled)
        }
    }

    @Test
    fun `TLS VLESS xHTTP maps XUDP`() {
        val tls =
            ProxyProfile.Vless(
                id = "tls",
                displayName = "TLS",
                groupId = "group-a",
                server = "relay.example",
                serverPort = 443,
                uuid = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                serverName = "relay.example",
                xhttpPath = "/stream",
                flow = "",
                xhttpMode = "stream-one",
            )
        assertTrue(checkNotNull(mapRelayProfile(storedProfile(tls))).profile.udpEnabled)
    }

    @Test
    fun `SSH and Mieru mappings remain TCP only`() {
        val profiles =
            listOf(
                ProxyProfile.Ssh(
                    id = "ssh",
                    displayName = "SSH",
                    groupId = "group-a",
                    server = "relay.example",
                    serverPort = 22,
                    username = "fixture",
                    password = "fixture",
                    hostKeyFingerprint = "SHA256:n4bQgYhMfWWaL+qgxVrQFaO/TxsrC4Is0V1sFbDwCgg",
                ),
                ProxyProfile.Mieru(
                    id = "mieru",
                    displayName = "Mieru",
                    groupId = "group-a",
                    server = "relay.example",
                    serverPort = 443,
                    username = "fixture",
                    password = "fixture",
                ),
            )
        profiles.forEach { profile ->
            assertFalse(checkNotNull(mapRelayProfile(storedProfile(profile))).profile.udpEnabled)
        }
    }

    @Test
    fun `naive profile activates as naiveproxy with its credentials and empty password`() {
        val naive =
            ProxyProfile.Naive(
                id = "naive",
                displayName = "Naive",
                groupId = "group-a",
                server = "relay.example",
                serverPort = 8443,
                username = "alice",
                password = "",
                extraHeaders = "X-Token: s3cret",
            )

        val mapped = checkNotNull(mapRelayProfile(naive))

        assertEquals(RelayKindNaiveProxy, mapped.profile.kind)
        assertEquals("relay.example", mapped.profile.serverName)
        assertEquals(8443, mapped.profile.serverPort)
        assertEquals("alice", mapped.credentials.naiveUsername)
        assertEquals("", mapped.credentials.naivePassword)
        assertEquals("X-Token: s3cret", mapped.credentials.naiveExtraHeaders)
        assertFalse(mapped.profile.udpEnabled)
    }

    @Test
    fun `hysteria hopping is public profile configuration and affects selector identity`() {
        val hopping = Hysteria2PortHopping("5000-5002", 5000, 15000)
        val scalar = ProxyProfile.Hysteria2("hy", "hy", "group", "peer.example", 443, "fixture-password")
        val configured = scalar.copy(portHopping = hopping)
        val mapped = checkNotNull(mapRelayProfile(configured))
        assertEquals(hopping, mapped.profile.hysteriaPortHopping)
        assertEquals(checkNotNull(mapRelayProfile(scalar)).credentials, mapped.credentials)
        assertNotEquals(checkNotNull(mapRelayProfile(scalar)).profile, mapped.profile)
        val restored =
            RipDpiEncodeDefaultsJson.decodeFromString(
                RelayProfileRecord.serializer(),
                RipDpiEncodeDefaultsJson.encodeToString(RelayProfileRecord.serializer(), mapped.profile),
            )
        assertEquals(mapped.profile, restored)
    }

    private fun importedReality(flow: String): ProxyProfile.VlessReality {
        val source =
            """
            {"outbounds":[{
              "type":"vless","tag":"reality","server":"relay.example","server_port":443,
              "uuid":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","flow":"$flow",
              "tls":{"enabled":true,"server_name":"relay.example",
                "reality":{"enabled":true,"public_key":"${"A".repeat(43)}","short_id":"abcd"}}
            }]}
            """.trimIndent()
        val imported = SingBoxSubscriptionParser.parse(source, "group-a") as SingBoxParseResult.Success
        return imported.profiles.single() as ProxyProfile.VlessReality
    }

    private fun storedProfile(profile: ProxyProfile): ProxyProfile =
        RipDpiJson.decodeFromString(
            ProxyProfile.serializer(),
            RipDpiJson.encodeToString(ProxyProfile.serializer(), profile),
        )

    private fun member(label: String) =
        ProxyProfile.Trojan(
            id = "shared-member",
            displayName = "Member",
            groupId = "group-a",
            server = "relay.example",
            serverPort = 443,
            serverName = "relay.example",
            password = "fixture-" + label,
        )

    private fun encoded(credentials: RelayCredentialRecord) =
        RipDpiEncodeDefaultsJson.encodeToString(RelayCredentialRecord.serializer(), credentials)
}

class MieruAdvancedProfileMappingTest {
    @Test
    fun `advanced imported profile retains original presence in both stored models`() {
        val uri =
            "mierus://alice:fixture@example.test?profile=p&port=443&protocol=TCP" +
                "&handshake-mode=HANDSHAKE_DEFAULT&traffic-pattern=CCoQABoA"
        val imported = ProxyUriCodec.parse(uri) as ProxyProfile.Mieru
        assertTrue(validateNativeRelayProfile(imported))
        val proxyWire = RipDpiEncodeDefaultsJson.encodeToString(ProxyProfile.serializer(), imported)
        val proxy = RipDpiJson.decodeFromString(ProxyProfile.serializer(), proxyWire) as ProxyProfile.Mieru
        val mapped = requireNotNull(mapRelayProfile(proxy))
        val relayWire = RipDpiEncodeDefaultsJson.encodeToString(RelayProfileRecord.serializer(), mapped.profile)
        val stored = RipDpiJson.decodeFromString(RelayProfileRecord.serializer(), relayWire)
        assertEquals(MieruHandshakeDefault, stored.mieruHandshakeMode)
        assertEquals(
            MieruTrafficPattern(seed = 42, unlockAll = false, tcpFragment = MieruTcpFragment()),
            stored.mieruTrafficPattern,
        )
        assertNull(stored.mieruTrafficPattern?.nonce)
        assertEquals("alice", mapped.credentials.mieruUsername)
        assertEquals("fixture", mapped.credentials.mieruPassword)
    }

    @Test
    fun `activation rejects invalid programmatic advanced settings`() {
        val valid = ProxyUriCodec.parse("mieru://alice:fixture@example.test:443") as ProxyProfile.Mieru
        for (invalid in listOf(
            valid.copy(handshakeMode = "unknown"),
            valid.copy(trafficPattern = MieruTrafficPattern(tcpFragment = MieruTcpFragment(maxSleepMs = 101))),
            valid.copy(
                trafficPattern = MieruTrafficPattern(nonce = MieruNoncePattern(customHexStrings = listOf("zz"))),
            ),
        )) {
            assertThrows(IllegalArgumentException::class.java) { validateNativeRelayProfile(invalid) }
            assertNull(ProxyUriCodec.encodeOrNull(invalid))
        }
    }
}
