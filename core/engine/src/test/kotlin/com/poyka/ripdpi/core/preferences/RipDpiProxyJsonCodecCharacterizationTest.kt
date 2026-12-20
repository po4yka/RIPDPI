package com.poyka.ripdpi.core.preferences

import com.poyka.ripdpi.core.NativeConfigContractSnapshotTest
import com.poyka.ripdpi.core.RipDpiChainConfig
import com.poyka.ripdpi.core.RipDpiFakePacketConfig
import com.poyka.ripdpi.core.RipDpiListenConfig
import com.poyka.ripdpi.core.RipDpiProtocolConfig
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyJsonPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiTcpRotationCandidateConfig
import com.poyka.ripdpi.core.RipDpiTcpRotationConfig
import com.poyka.ripdpi.core.RipDpiWarpAmneziaConfig
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.core.RipDpiWarpManualEndpointConfig
import com.poyka.ripdpi.core.RipDpiWsTunnelConfig
import com.poyka.ripdpi.core.codec.LocalProxySessionOverrides
import com.poyka.ripdpi.core.codec.RipDpiDirectPathCapability
import com.poyka.ripdpi.core.codec.RipDpiEncryptedDnsContext
import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.core.codec.RipDpiMorphPolicy
import com.poyka.ripdpi.core.codec.RipDpiRuntimeContext
import com.poyka.ripdpi.core.codec.normalizeRuntimeContext
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.core.preferences.normalization.normalizeRelayConfig
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.core.stripRipDpiRuntimeContext
import com.poyka.ripdpi.core.withRelayRuntimeSelection
import com.poyka.ripdpi.data.SecretString
import com.poyka.ripdpi.data.network.DirectDnsClassification
import com.poyka.ripdpi.data.network.DirectModeOutcome
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.data.network.DnsMode
import com.poyka.ripdpi.data.network.EnvironmentKind
import com.poyka.ripdpi.data.network.PreferredStack
import com.poyka.ripdpi.data.network.QuicMode
import com.poyka.ripdpi.data.network.TcpFamily
import com.poyka.ripdpi.data.relay.MieruHandshakeDefault
import com.poyka.ripdpi.data.relay.MieruHandshakeNoWait
import com.poyka.ripdpi.data.relay.MieruHandshakeStandard
import com.poyka.ripdpi.data.relay.MieruTcpFragment
import com.poyka.ripdpi.data.relay.MieruTrafficPattern
import com.poyka.ripdpi.data.strategy.ActivationFilterModel
import com.poyka.ripdpi.data.strategy.NumericRangeModel
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.UdpChainStepKind
import com.poyka.ripdpi.data.strategy.UdpChainStepModel
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Characterization tests that lock the *current* JSON-mapping behavior of
 * [RipDpiProxyJsonCodec] before an upcoming refactor.
 *
 * These complement:
 *  - [NativeConfigContractSnapshotTest] — whole-payload snapshot pinning.
 *  - `ConfigContractRoundTripTest` — encode/decode structural round trips in the extended variant.
 *  - [RipDpiProxyJsonCodecTest] — session-override / geo-path / chain round trips.
 *
 * Focus here is the gaps those leave open:
 *  - encrypted DNS / runtime-context sections (area 5 + 7).
 *  - section-level structure of an *enabled* relay / WARP payload emitted
 *    directly through [RipDpiProxyJsonCodec.encodeUiPreferences] (area 4).
 *
 * Assertions inspect parsed JSON sections, never whole-string formatting, so
 * they survive whitespace / key-order changes but lock which keys, enum
 * strings, `kind` discriminator and nested sections the codec emits today.
 */
class RipDpiProxyJsonCodecCharacterizationTest {
    private fun encode(
        preferences: RipDpiProxyUIPreferences,
        environmentKind: EnvironmentKind = EnvironmentKind.Unknown,
    ): JsonObject =
        Json
            .parseToJsonElement(
                RipDpiProxyJsonCodec.encodeUiPreferences(
                    preferences = preferences,
                    environmentKind = environmentKind,
                ),
            ).jsonObject

    // ------------------------------------------------------------------
    // Area 1 + 7: baseline default config keeps the ui discriminator and
    // every grouped section; deterministic runtime/session slots stay null.
    // ------------------------------------------------------------------

    @Test
    fun `default ui preferences emit ui discriminator with every grouped section`() {
        val payload = encode(RipDpiProxyUIPreferences())

        assertEquals("ui", payload["kind"]?.jsonPrimitive?.content)
        // Every grouped section the codec advertises must be present as an object.
        for (
        section in
        listOf(
            "listen",
            "protocols",
            "chains",
            "fakePackets",
            "parserEvasions",
            "adaptiveFallback",
            "quic",
            "hosts",
            "upstreamRelay",
            "warp",
            "hostAutolearn",
            "wsTunnel",
        )
        ) {
            assertNotNull("section `$section` must be present", payload[section]?.jsonObject)
        }
        assertEquals("Unknown", payload["environmentKind"]?.jsonPrimitive?.content)
        // Deterministic runtime / session slots default to JSON null.
        assertNull(payload["runtimeContext"]?.jsonPrimitive?.contentOrNull)
        assertNull(payload["logContext"]?.jsonPrimitive?.contentOrNull)
        assertNull(payload["sessionOverrides"]?.jsonPrimitive?.contentOrNull)
        assertNull(payload["strategyPreset"]?.jsonPrimitive?.contentOrNull)
        // EncodeDefault.NEVER fields are absent (not null) when at default.
        assertFalse("geoipDbPath omitted at default", payload.containsKey("geoipDbPath"))
        assertFalse("geositeDbPath omitted at default", payload.containsKey("geositeDbPath"))
        assertFalse("nativeLogLevel omitted at default", payload.containsKey("nativeLogLevel"))
    }

    // ------------------------------------------------------------------
    // Area 2: custom listen / protocol values map into their sections.
    // ------------------------------------------------------------------

    @Test
    fun `custom listen and protocol values land in their json sections`() {
        val preferences =
            RipDpiProxyUIPreferences(
                listen =
                    RipDpiListenConfig(
                        ip = "0.0.0.0",
                        port = 3128,
                        maxConnections = 256,
                        bufferSize = 8192,
                        tcpFastOpen = true,
                        defaultTtl = 48,
                        customTtl = true,
                    ),
                protocols =
                    RipDpiProtocolConfig(
                        resolveDomains = false,
                        desyncHttp = false,
                        desyncHttps = true,
                        desyncUdp = true,
                    ),
            )

        val listen = encode(preferences)["listen"]!!.jsonObject
        assertEquals("0.0.0.0", listen["ip"]?.jsonPrimitive?.content)
        assertEquals(3128, listen["port"]?.jsonPrimitive?.int)
        assertEquals(256, listen["maxConnections"]?.jsonPrimitive?.int)
        assertEquals(8192, listen["bufferSize"]?.jsonPrimitive?.int)
        assertEquals(true, listen["tcpFastOpen"]?.jsonPrimitive?.boolean)
        assertEquals(48, listen["defaultTtl"]?.jsonPrimitive?.int)
        assertEquals(true, listen["customTtl"]?.jsonPrimitive?.boolean)

        val protocols = encode(preferences)["protocols"]!!.jsonObject
        assertEquals(false, protocols["resolveDomains"]?.jsonPrimitive?.boolean)
        assertEquals(false, protocols["desyncHttp"]?.jsonPrimitive?.boolean)
        assertEquals(true, protocols["desyncHttps"]?.jsonPrimitive?.boolean)
        assertEquals(true, protocols["desyncUdp"]?.jsonPrimitive?.boolean)
    }

    // ------------------------------------------------------------------
    // Area 3: a non-trivial TCP + UDP strategy chain serializes step kinds
    // as wire strings, preserving order across both lists.
    // ------------------------------------------------------------------

    @Test
    fun `tcp and udp strategy chain emit ordered wire kind strings`() {
        val preferences =
            RipDpiProxyUIPreferences(
                protocols = RipDpiProtocolConfig(desyncUdp = true),
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(kind = TcpChainStepKind.TlsRec, marker = "extlen"),
                                TcpChainStepModel(kind = TcpChainStepKind.Fake, marker = "host+1"),
                                TcpChainStepModel(kind = TcpChainStepKind.Split, marker = "host+2"),
                            ),
                        udpSteps =
                            listOf(
                                UdpChainStepModel(kind = UdpChainStepKind.DummyPrepend, count = 1),
                                UdpChainStepModel(kind = UdpChainStepKind.FakeBurst, count = 3),
                            ),
                    ),
            )

        val chains = encode(preferences)["chains"]!!.jsonObject
        val tcpSteps = chains["tcpSteps"]!!.jsonArray
        val udpSteps = chains["udpSteps"]!!.jsonArray

        assertEquals(
            listOf("tlsrec", "fake", "split"),
            tcpSteps.map { it.jsonObject["kind"]?.jsonPrimitive?.content },
        )
        assertEquals(
            listOf("extlen", "host+1", "host+2"),
            tcpSteps.map { it.jsonObject["marker"]?.jsonPrimitive?.content },
        )
        assertEquals(
            listOf("dummy_prepend", "fake_burst"),
            udpSteps.map { it.jsonObject["kind"]?.jsonPrimitive?.content },
        )
        assertEquals(
            listOf(1, 3),
            udpSteps.map { it.jsonObject["count"]?.jsonPrimitive?.int },
        )
    }

    // ------------------------------------------------------------------
    // Area 4: an enabled relay + WARP payload keeps both sections and their
    // nested objects under the stable wire keys.
    // ------------------------------------------------------------------

    @Test
    fun `enabled relay and warp sections keep nested objects and wire keys`() {
        val preferences =
            RipDpiProxyUIPreferences(
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = com.poyka.ripdpi.data.RelayKindMasque,
                        profileId = "relay-primary",
                        masqueUrl = "https://example.cloudflare.com/.well-known/masque/udp/203.0.113.5/443/",
                        masqueUseHttp2Fallback = true,
                        masqueCloudflareGeohashEnabled = true,
                        localSocksHost = "127.0.0.5",
                        localSocksPort = 11985,
                    ),
                warp =
                    RipDpiWarpConfig(
                        enabled = true,
                        routeMode = "rules",
                        routeHosts = "blocked.example",
                        endpointSelectionMode = "manual",
                        manualEndpoint =
                            RipDpiWarpManualEndpointConfig(
                                host = "engage.cloudflareclient.com",
                                ipv4 = "162.159.193.10",
                                port = 2409,
                            ),
                        amneziaPreset = "custom",
                        amnezia = RipDpiWarpAmneziaConfig(enabled = true, jc = 4, jmin = 1, jmax = 8),
                    ),
            )
        val payload = encode(preferences)

        val relay = payload["upstreamRelay"]!!.jsonObject
        assertEquals(true, relay["enabled"]?.jsonPrimitive?.boolean)
        assertEquals(com.poyka.ripdpi.data.RelayKindMasque, relay["kind"]?.jsonPrimitive?.content)
        assertEquals("relay-primary", relay["profileId"]?.jsonPrimitive?.content)
        assertEquals(
            "https://example.cloudflare.com/.well-known/masque/udp/203.0.113.5/443/",
            relay["masqueUrl"]?.jsonPrimitive?.content,
        )
        assertEquals(true, relay["masqueUseHttp2Fallback"]?.jsonPrimitive?.boolean)
        assertEquals(true, relay["masqueCloudflareGeohashEnabled"]?.jsonPrimitive?.boolean)
        assertEquals("127.0.0.5", relay["localSocksHost"]?.jsonPrimitive?.content)
        assertEquals(11985, relay["localSocksPort"]?.jsonPrimitive?.int)
        // The relay section always carries the nested finalmask object.
        assertNotNull("relay carries finalmask object", relay["finalmask"]?.jsonObject)

        val warp = payload["warp"]!!.jsonObject
        assertEquals(true, warp["enabled"]?.jsonPrimitive?.boolean)
        assertEquals("rules", warp["routeMode"]?.jsonPrimitive?.content)
        assertEquals("blocked.example", warp["routeHosts"]?.jsonPrimitive?.content)
        assertEquals("manual", warp["endpointSelectionMode"]?.jsonPrimitive?.content)

        val manualEndpoint = warp["manualEndpoint"]!!.jsonObject
        assertEquals("engage.cloudflareclient.com", manualEndpoint["host"]?.jsonPrimitive?.content)
        assertEquals("162.159.193.10", manualEndpoint["ipv4"]?.jsonPrimitive?.content)
        assertEquals(2409, manualEndpoint["port"]?.jsonPrimitive?.int)

        val amnezia = warp["amnezia"]!!.jsonObject
        assertEquals(true, amnezia["enabled"]?.jsonPrimitive?.boolean)
        assertEquals(4, amnezia["jc"]?.jsonPrimitive?.int)
        assertEquals(8, amnezia["jmax"]?.jsonPrimitive?.int)
        assertEquals("custom", warp["amneziaPreset"]?.jsonPrimitive?.content)
    }

    // ------------------------------------------------------------------
    // Area 5: encrypted DNS, carried through runtimeContext, serializes as a
    // nested encryptedDns object with the protocol lower-cased and bootstrap
    // IPs preserved as a JSON array.
    // ------------------------------------------------------------------

    @Test
    fun `encrypted dns context serializes as nested runtime context object`() {
        val preferences =
            RipDpiProxyUIPreferences(
                runtimeContext =
                    RipDpiRuntimeContext(
                        encryptedDns =
                            RipDpiEncryptedDnsContext(
                                resolverId = "cloudflare",
                                protocol = "DoH",
                                host = "cloudflare-dns.com",
                                port = 443,
                                tlsServerName = "cloudflare-dns.com",
                                bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                                dohUrl = "https://cloudflare-dns.com/dns-query",
                            ),
                    ),
            )

        val runtimeContext = encode(preferences)["runtimeContext"]
        assertNotNull("runtimeContext object must be present", runtimeContext?.jsonObject)

        val encryptedDns = runtimeContext!!.jsonObject["encryptedDns"]!!.jsonObject
        assertEquals("cloudflare", encryptedDns["resolverId"]?.jsonPrimitive?.content)
        // Protocol is normalized to lower-case on the wire.
        assertEquals("doh", encryptedDns["protocol"]?.jsonPrimitive?.content)
        assertEquals("cloudflare-dns.com", encryptedDns["host"]?.jsonPrimitive?.content)
        assertEquals(443, encryptedDns["port"]?.jsonPrimitive?.int)
        assertEquals("cloudflare-dns.com", encryptedDns["tlsServerName"]?.jsonPrimitive?.content)
        assertEquals(
            "https://cloudflare-dns.com/dns-query",
            encryptedDns["dohUrl"]?.jsonPrimitive?.content,
        )
        assertEquals(
            listOf("1.1.1.1", "1.0.0.1"),
            (encryptedDns["bootstrapIps"] as JsonArray).map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun `encrypted dns context survives encode and decode round trip`() {
        val preferences =
            RipDpiProxyUIPreferences(
                runtimeContext =
                    RipDpiRuntimeContext(
                        encryptedDns =
                            RipDpiEncryptedDnsContext(
                                protocol = "dnscrypt",
                                host = "dnscrypt.example",
                                port = 8443,
                                dnscryptProviderName = "2.dnscrypt-cert.example",
                                dnscryptPublicKey = "ABCD1234",
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())
        val dns = decoded?.runtimeContext?.encryptedDns

        assertNotNull("decoded encrypted DNS must be present", dns)
        assertEquals("dnscrypt", dns?.protocol)
        assertEquals("dnscrypt.example", dns?.host)
        assertEquals(8443, dns?.port)
        assertEquals("2.dnscrypt-cert.example", dns?.dnscryptProviderName)
        assertEquals("ABCD1234", dns?.dnscryptPublicKey)
    }

    // ------------------------------------------------------------------
    // Area 7: protectPath inside runtimeContext is the deterministic part of
    // the runtime context and survives encoding.
    // ------------------------------------------------------------------

    @Test
    fun `runtime context protect path serializes under runtime context section`() {
        val preferences =
            RipDpiProxyUIPreferences(
                runtimeContext = RipDpiRuntimeContext(protectPath = "/data/local/tmp/ripdpi-protect.sock"),
            )

        val runtimeContext = encode(preferences)["runtimeContext"]!!.jsonObject
        assertEquals(
            "/data/local/tmp/ripdpi-protect.sock",
            runtimeContext["protectPath"]?.jsonPrimitive?.content,
        )
    }

    // ------------------------------------------------------------------
    // Area 7: session overrides — shape/presence only, never exact token.
    // The auth token and ephemeral listen-port override are non-deterministic
    // inputs; assert the section shape, not the volatile values.
    // ------------------------------------------------------------------

    @Test
    fun `session overrides section appears with both keys when supplied`() {
        val payload =
            Json
                .parseToJsonElement(
                    RipDpiProxyJsonCodec.encodeUiPreferences(
                        preferences = RipDpiProxyUIPreferences(),
                        localProxyOverrides =
                            LocalProxySessionOverrides(listenPortOverride = 0, authToken = "fixture-placeholder-value"),
                    ),
                ).jsonObject

        val sessionOverrides = payload["sessionOverrides"]
        assertNotNull("sessionOverrides section must be present", sessionOverrides?.jsonObject)
        // Shape-only: both keys exist; value identity is non-deterministic.
        assertTrue(sessionOverrides!!.jsonObject.containsKey("listenPortOverride"))
        assertTrue(sessionOverrides.jsonObject.containsKey("authToken"))
    }

    @Test
    fun `session overrides carry a unix listen path only when one is set`() {
        fun overrides(
            port: Int?,
            unixPath: String?,
        ) = Json
            .parseToJsonElement(
                RipDpiProxyJsonCodec.encodeUiPreferences(
                    preferences = RipDpiProxyUIPreferences(),
                    localProxyOverrides =
                        LocalProxySessionOverrides(port, unixPath, "fixture-placeholder-value"),
                ),
            ).jsonObject
            .getValue("sessionOverrides")
            .jsonObject

        val unix = overrides(port = null, unixPath = "/data/px-0123")
        val tcp = overrides(port = 0, unixPath = null)

        assertEquals("/data/px-0123", unix["listenUnixPath"]?.jsonPrimitive?.content)
        assertNull(unix["listenPortOverride"]?.jsonPrimitive?.contentOrNull)
        assertEquals(setOf("listenPortOverride", "authToken"), tcp.keys)
    }

    @Test
    fun `session overrides section stays null when no overrides supplied`() {
        val payload = encode(RipDpiProxyUIPreferences())
        assertNull(
            "sessionOverrides must be JSON null when no override supplied",
            payload["sessionOverrides"]?.jsonPrimitive?.contentOrNull,
        )
    }

    // ------------------------------------------------------------------
    // stripRuntimeContext drops the runtime + log context but keeps the rest
    // of the payload intact — locks the strip behavior before refactor.
    // ------------------------------------------------------------------

    @Test
    fun `strip runtime context clears runtime and log context but keeps sections`() {
        val preferences =
            RipDpiProxyUIPreferences(
                listen = RipDpiListenConfig(port = 4040),
                runtimeContext = RipDpiRuntimeContext(protectPath = "/tmp/protect.sock"),
                logContext = RipDpiLogContext(runtimeId = "runtime-7", mode = "VPN"),
            )
        val encoded = preferences.toNativeConfigJson()

        val stripped = Json.parseToJsonElement(RipDpiProxyJsonCodec.stripRuntimeContext(encoded)).jsonObject

        assertNull(stripped["runtimeContext"]?.jsonPrimitive?.contentOrNull)
        assertNull(stripped["logContext"]?.jsonPrimitive?.contentOrNull)
        // The rest of the payload is untouched.
        assertEquals("ui", stripped["kind"]?.jsonPrimitive?.content)
        assertEquals(
            4040,
            stripped["listen"]
                ?.jsonObject
                ?.get("port")
                ?.jsonPrimitive
                ?.int,
        )
    }

    @Test
    fun `remembered config rewrite preserves additive fields and refreshes context`() {
        val encoded = encode(RipDpiProxyUIPreferences())
        val chains =
            JsonObject(
                encoded.getValue("chains").jsonObject +
                    ("futureChainField" to JsonObject(mapOf("mode" to JsonPrimitive("future")))),
            )
        val config =
            JsonObject(
                encoded +
                    mapOf(
                        "chains" to chains,
                        "futureTopLevel" to JsonPrimitive(17),
                    ),
            ).toString()

        val rewritten =
            Json
                .parseToJsonElement(
                    RipDpiProxyJsonCodec.rewriteJson(
                        configJson = config,
                        hostAutolearnStorePath = "/new/store.json",
                        networkScopeKey = "network:new",
                        runtimeContext = RipDpiRuntimeContext(protectPath = "/new/protect.sock"),
                        logContext = RipDpiLogContext(runtimeId = "runtime-new", mode = "VPN"),
                    ),
                ).jsonObject

        assertEquals(17, rewritten.getValue("futureTopLevel").jsonPrimitive.int)
        assertEquals(
            "future",
            rewritten
                .getValue("chains")
                .jsonObject
                .getValue("futureChainField")
                .jsonObject
                .getValue("mode")
                .jsonPrimitive.content,
        )
        assertEquals(
            "/new/store.json",
            rewritten
                .getValue("hostAutolearn")
                .jsonObject
                .getValue("storePath")
                .jsonPrimitive.content,
        )
    }

    @Test
    fun `persisted config strip removes ephemeral context without dropping additive fields`() {
        val encoded = encode(RipDpiProxyUIPreferences())
        val config = JsonObject(encoded + ("futureTopLevel" to JsonPrimitive(true))).toString()
        val stripped = Json.parseToJsonElement(RipDpiProxyJsonCodec.stripRuntimeContext(config)).jsonObject

        assertTrue(stripped.getValue("futureTopLevel").jsonPrimitive.boolean)
        assertNull(stripped["runtimeContext"]?.jsonPrimitive?.contentOrNull)
        assertNull(stripped["logContext"]?.jsonPrimitive?.contentOrNull)
        assertNull(stripped["sessionOverrides"]?.jsonPrimitive?.contentOrNull)
        assertNull(
            stripped
                .getValue("hostAutolearn")
                .jsonObject["storePath"]
                ?.jsonPrimitive
                ?.contentOrNull,
        )
        assertNull(
            stripped
                .getValue("hostAutolearn")
                .jsonObject["networkScopeKey"]
                ?.jsonPrimitive
                ?.contentOrNull,
        )
    }

    @Test
    fun `unknown chain step kinds fail closed`() {
        val encoded = encode(RipDpiProxyUIPreferences())
        val chains = encoded.getValue("chains").jsonObject
        val tcpStep =
            chains
                .getValue("tcpSteps")
                .jsonArray
                .first()
                .jsonObject
        val invalidStep = JsonObject(tcpStep + ("kind" to JsonPrimitive("future_unreviewed_step")))
        val invalidChains = JsonObject(chains + ("tcpSteps" to JsonArray(listOf(invalidStep))))
        val config = JsonObject(encoded + ("chains" to invalidChains)).toString()

        assertNull(RipDpiProxyJsonCodec.decodeUiPreferences(config))
    }
}

private const val TestLocalProxyAuth = "alpha-123"

class RipDpiProxyJsonCodecTest {
    @Test
    fun `TUIC native JSON retains both NewReno spellings`() {
        for (congestion in listOf("new_reno", "newreno")) {
            val config =
                RipDpiRelayConfig(
                    enabled = true,
                    kind = "tuic_v5",
                    server = "h.example",
                    serverName = "h.example",
                    tuicCongestionControl = congestion,
                )
            val payload = RipDpiProxyJsonCodec.encodeUiPreferences(RipDpiProxyUIPreferences(relay = config))
            val relay =
                Json
                    .parseToJsonElement(payload)
                    .jsonObject
                    .getValue("upstreamRelay")
                    .jsonObject
            val restored = requireNotNull(RipDpiProxyJsonCodec.decodeUiPreferences(payload))

            assertEquals(congestion, relay.getValue("tuicCongestionControl").jsonPrimitive.content)
            assertEquals(congestion, restored.relay.tuicCongestionControl)
            assertEquals(congestion, normalizeRelayConfig(config).tuicCongestionControl)
        }
    }

    @Test
    fun `native OOB encoding preserves byte values`() {
        for (code in listOf(0, 127, 128, 255)) {
            val preferences = RipDpiProxyUIPreferences(fakePackets = RipDpiFakePacketConfig(oobChar = code.toChar()))
            val json = preferences.toNativeConfigJson()
            val fakePackets =
                Json
                    .parseToJsonElement(json)
                    .jsonObject
                    .getValue("fakePackets")
                    .jsonObject

            assertEquals(code, fakePackets.getValue("oobChar").jsonPrimitive.int)
            assertEquals(code.toChar(), decodeRipDpiProxyUiPreferences(json)?.fakePackets?.oobChar)
        }
    }

    @Test
    fun `native OOB integer is validated before converting it to a Char`() {
        val valid = Json.parseToJsonElement(RipDpiProxyUIPreferences().toNativeConfigJson()).jsonObject
        val fakePackets = valid.getValue("fakePackets").jsonObject
        for (code in listOf(-1, 256, 1046, 65536)) {
            val invalid =
                JsonObject(valid + ("fakePackets" to JsonObject(fakePackets + ("oobChar" to JsonPrimitive(code)))))

            assertNull(decodeRipDpiProxyUiPreferences(invalid.toString()))
        }
    }

    @Test
    fun `native OOB encoding rejects a model Char outside the byte range`() {
        val preferences = RipDpiProxyUIPreferences(fakePackets = RipDpiFakePacketConfig(oobChar = 'Ж'))

        assertThrows(IllegalArgumentException::class.java) {
            preferences.toNativeConfigJson()
        }
    }

    @Test
    fun `Lua-only runtime context survives UI and command line encoding`() {
        val yaml = "version: 1\nstrategies:\n  - id: lua\n"
        val context = RipDpiRuntimeContext(strategyChainYaml = yaml, luaScriptBaseDir = "/data/app/files/lua")
        val preferences =
            listOf(
                RipDpiProxyUIPreferences(runtimeContext = context),
                RipDpiProxyCmdPreferences("--port 1081", hostAutolearnStorePath = null, runtimeContext = context),
            )
        preferences.forEach { preference ->
            val json = preference.toNativeConfigJson()
            val runtime = Json.parseToJsonElement(json).jsonObject["runtimeContext"]!!.jsonObject
            assertEquals(yaml, runtime["strategyChainYaml"]!!.jsonPrimitive.content)
            assertEquals("/data/app/files/lua", runtime["luaScriptBaseDir"]!!.jsonPrimitive.content)
            val stored = Json.parseToJsonElement(stripRipDpiRuntimeContext(json)).jsonObject
            assertNull(stored["runtimeContext"]?.jsonPrimitive?.contentOrNull)
        }
        val decoded = decodeRipDpiProxyUiPreferences(preferences.first().toNativeConfigJson())
        assertEquals(context, decoded?.runtimeContext)
        assertNull(normalizeRuntimeContext(RipDpiRuntimeContext(strategyChainYaml = " \n", luaScriptBaseDir = " ")))
    }

    @Test
    fun `LAN token reaches native config but not remembered policy`() {
        val settings =
            AppSettings
                .newBuilder()
                .setProxyAllowLan(true)
                .setProxyLanAuthToken("lan-secret")
                .build()
        val current = RipDpiProxyUIPreferences.fromSettings(settings)
        val runtimeJson = current.toNativeConfigJson()
        val runtimeListen = Json.parseToJsonElement(runtimeJson).jsonObject["listen"]!!.jsonObject
        assertEquals("0.0.0.0", runtimeListen["ip"]?.jsonPrimitive?.content)
        assertEquals("lan-secret", runtimeListen["authToken"]?.jsonPrimitive?.content)

        val storedJson = stripRipDpiRuntimeContext(runtimeJson)
        assertFalse(storedJson.contains("lan-secret"))
        val remembered = decodeRipDpiProxyUiPreferences(storedJson)!!
        val replay = remembered.withSessionOverrides(listen = current.listen).toNativeConfigJson()
        val replayListen = Json.parseToJsonElement(replay).jsonObject["listen"]!!.jsonObject
        assertEquals("lan-secret", replayListen["authToken"]?.jsonPrimitive?.content)

        val disabledListen = RipDpiProxyUIPreferences.fromSettings(AppSettings.getDefaultInstance()).listen
        val disabledReplay = remembered.withSessionOverrides(listen = disabledListen).toNativeConfigJson()
        val disabled = Json.parseToJsonElement(disabledReplay).jsonObject["listen"]!!.jsonObject
        assertEquals("127.0.0.1", disabled["ip"]?.jsonPrimitive?.content)
        assertNull(disabled["authToken"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `worker transport is session only and stripped before policy persistence`() {
        val bearer = "worker-secret"
        val preferences =
            RipDpiProxyUIPreferences(
                wsTunnel =
                    RipDpiWsTunnelConfig(
                        cloudflareWorkerUrl = "https://edge.example.workers.dev/relay",
                        cloudflareWorkerCredentialRef = "worker-main",
                        cloudflareWorkerBearer = SecretString(bearer),
                    ),
            )

        val runtimeJson = preferences.toNativeConfigJson()
        val wsTunnel =
            kotlinx.serialization.json.Json
                .parseToJsonElement(runtimeJson)
                .jsonObject["wsTunnel"]
                ?.jsonObject

        assertEquals(
            "https://edge.example.workers.dev/relay",
            wsTunnel?.get("cloudflareWorkerUrl")?.jsonPrimitive?.content,
        )
        assertEquals("worker-main", wsTunnel?.get("cloudflareWorkerCredentialRef")?.jsonPrimitive?.content)
        assertEquals(bearer, wsTunnel?.get("cloudflareWorkerBearer")?.jsonPrimitive?.content)

        val persistedJson = stripRipDpiRuntimeContext(runtimeJson)
        assertNull(
            kotlinx.serialization.json.Json
                .parseToJsonElement(persistedJson)
                .jsonObject["wsTunnel"]
                ?.jsonObject
                ?.get("cloudflareWorkerBearer")
                ?.jsonPrimitive
                ?.contentOrNull,
        )
        val persistedWsTunnel =
            kotlinx.serialization.json.Json
                .parseToJsonElement(persistedJson)
                .jsonObject["wsTunnel"]
                ?.jsonObject
        assertEquals(
            "https://edge.example.workers.dev/relay",
            persistedWsTunnel?.get("cloudflareWorkerUrl")?.jsonPrimitive?.content,
        )
        assertEquals("worker-main", persistedWsTunnel?.get("cloudflareWorkerCredentialRef")?.jsonPrimitive?.content)
        assertFalse(persistedJson.contains(bearer))
    }

    @Test
    fun `ui preferences encode session local proxy overrides without mutating persisted listen config`() {
        val preferences =
            RipDpiProxyUIPreferences(
                listen = RipDpiListenConfig(port = 1080),
            )

        val payload =
            RipDpiProxyJsonCodec.encodeUiPreferences(
                preferences = preferences,
                localProxyOverrides =
                    LocalProxySessionOverrides(listenPortOverride = 0, authToken = TestLocalProxyAuth),
            )

        val objectValue =
            kotlinx.serialization.json.Json
                .parseToJsonElement(payload)
                .jsonObject
        val sessionOverrides = objectValue["sessionOverrides"]?.jsonObject
        val listen = objectValue["listen"]?.jsonObject

        assertNotNull(sessionOverrides)
        assertEquals(
            0,
            sessionOverrides
                ?.get("listenPortOverride")
                ?.jsonPrimitive
                ?.content
                ?.toInt(),
        )
        assertEquals(TestLocalProxyAuth, sessionOverrides?.get("authToken")?.jsonPrimitive?.content)
        assertEquals(
            1080,
            listen
                ?.get("port")
                ?.jsonPrimitive
                ?.content
                ?.toInt(),
        )
        assertNull(listen?.get("authToken")?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `ui preferences encode and decode geo database paths`() {
        val preferences =
            RipDpiProxyUIPreferences(
                geoipDbPath = " /storage/emulated/0/Android/data/app/files/geo/geoip.db ",
                geositeDbPath = "/storage/emulated/0/Android/data/app/files/geo/geosite.db",
            )

        val payload = preferences.toNativeConfigJson()
        val objectValue =
            kotlinx.serialization.json.Json
                .parseToJsonElement(payload)
                .jsonObject
        val decoded = decodeRipDpiProxyUiPreferences(payload)

        assertEquals(
            "/storage/emulated/0/Android/data/app/files/geo/geoip.db",
            objectValue["geoipDbPath"]?.jsonPrimitive?.content,
        )
        assertEquals(
            "/storage/emulated/0/Android/data/app/files/geo/geosite.db",
            objectValue["geositeDbPath"]?.jsonPrimitive?.content,
        )
        assertEquals("/storage/emulated/0/Android/data/app/files/geo/geoip.db", decoded?.geoipDbPath)
        assertEquals("/storage/emulated/0/Android/data/app/files/geo/geosite.db", decoded?.geositeDbPath)
    }

    @Test
    fun `command line preferences encode session local proxy overrides`() {
        val payload =
            RipDpiProxyJsonCodec.encodeCommandLinePreferences(
                args = listOf("ripdpi", "--port", "1081"),
                hostAutolearnStorePath = null,
                runtimeContext = null,
                logContext = null,
                localProxyOverrides =
                    LocalProxySessionOverrides(listenPortOverride = 0, authToken = TestLocalProxyAuth),
            )

        val objectValue =
            kotlinx.serialization.json.Json
                .parseToJsonElement(payload)
                .jsonObject
        val sessionOverrides = objectValue["sessionOverrides"]?.jsonObject

        assertNotNull(sessionOverrides)
        assertEquals(
            0,
            sessionOverrides
                ?.get("listenPortOverride")
                ?.jsonPrimitive
                ?.content
                ?.toInt(),
        )
        assertEquals(TestLocalProxyAuth, sessionOverrides?.get("authToken")?.jsonPrimitive?.content)
    }

    @Test
    fun `ui preferences round trip tcp state activation filters`() {
        val preferences =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.Fake,
                                    marker = "host",
                                    activationFilter =
                                        ActivationFilterModel(
                                            round = NumericRangeModel(1, 2),
                                            tcpHasTimestamp = true,
                                            tcpHasEch = false,
                                            tcpWindowBelow = 4096,
                                            tcpMssBelow = 1400,
                                        ),
                                ),
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())

        assertEquals(
            preferences.chains.tcpSteps
                .first()
                .activationFilter,
            decoded
                ?.chains
                ?.tcpSteps
                ?.firstOrNull()
                ?.activationFilter,
        )
    }

    @Test
    fun `ui preferences round trip tcp rotation config`() {
        val preferences =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(kind = TcpChainStepKind.TlsRec, marker = "extlen"),
                                TcpChainStepModel(kind = TcpChainStepKind.Split, marker = "host+2"),
                            ),
                        tcpRotation =
                            RipDpiTcpRotationConfig(
                                candidates =
                                    listOf(
                                        RipDpiTcpRotationCandidateConfig(
                                            tcpSteps =
                                                listOf(
                                                    TcpChainStepModel(
                                                        kind = TcpChainStepKind.TlsRec,
                                                        marker = "extlen",
                                                    ),
                                                    TcpChainStepModel(kind = TcpChainStepKind.Split, marker = "midsld"),
                                                ),
                                        ),
                                    ),
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())
        val rotation = decoded?.chains?.tcpRotation

        assertNotNull(rotation)
        assertEquals(3, rotation?.fails)
        assertEquals(3, rotation?.retrans)
        assertEquals(65536, rotation?.seq)
        assertEquals(1, rotation?.rst)
        assertEquals(60L, rotation?.timeSecs)
        assertEquals(true, rotation?.cancelOnFailure)
        assertEquals(1, rotation?.candidates?.size)
        assertEquals(
            TcpChainStepKind.TlsRec,
            rotation
                ?.candidates
                ?.firstOrNull()
                ?.tcpSteps
                ?.get(0)
                ?.kind,
        )
        assertEquals(
            "midsld",
            rotation
                ?.candidates
                ?.firstOrNull()
                ?.tcpSteps
                ?.get(1)
                ?.marker,
        )
    }

    @Test
    fun `ui preferences round trip direct path capabilities through runtime context`() {
        val preferences =
            RipDpiProxyUIPreferences(
                runtimeContext =
                    RipDpiRuntimeContext(
                        directPathCapabilities =
                            listOf(
                                RipDpiDirectPathCapability(
                                    authority = "Example.org:443",
                                    quicUsable = false,
                                    udpUsable = true,
                                    fallbackRequired = true,
                                    repeatedHandshakeFailureClass = " tcp_reset ",
                                    transportPolicyVersion = 1,
                                    ipSetDigest = "deadbeef",
                                    dnsClassification = DirectDnsClassification.ECH_CAPABLE,
                                    quicMode = QuicMode.SOFT_DISABLE,
                                    preferredStack = PreferredStack.H2,
                                    dnsMode = DnsMode.DOH_PRIMARY,
                                    tcpFamily = TcpFamily.REC_PRE_SNI,
                                    outcome = DirectModeOutcome.NO_DIRECT_SOLUTION,
                                    transportClass = DirectTransportClass.IP_BLOCK_SUSPECT,
                                    reasonCode = DirectModeReasonCode.IP_BLOCKED,
                                    cooldownUntil = 999L,
                                    updatedAt = 321L,
                                ),
                                RipDpiDirectPathCapability(
                                    authority = "Example.org:443",
                                    ipSetDigest = "feedface",
                                    quicMode = QuicMode.ALLOW,
                                    preferredStack = PreferredStack.H3,
                                    dnsMode = DnsMode.SYSTEM,
                                    tcpFamily = TcpFamily.NONE,
                                    outcome = DirectModeOutcome.TRANSPARENT_OK,
                                    updatedAt = 322L,
                                ),
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())
        val capabilities = decoded?.runtimeContext?.directPathCapabilities.orEmpty()
        val blocked = capabilities.firstOrNull { it.ipSetDigest == "deadbeef" }
        val transparent = capabilities.firstOrNull { it.ipSetDigest == "feedface" }

        assertEquals(2, capabilities.size)
        assertNotNull(blocked)
        assertEquals("example.org:443", blocked?.authority)
        assertEquals(false, blocked?.quicUsable)
        assertEquals(true, blocked?.udpUsable)
        assertEquals(true, blocked?.fallbackRequired)
        assertEquals("tcp_reset", blocked?.repeatedHandshakeFailureClass)
        assertEquals(1, blocked?.transportPolicyVersion)
        assertEquals("deadbeef", blocked?.ipSetDigest)
        assertEquals(DirectDnsClassification.ECH_CAPABLE, blocked?.dnsClassification)
        assertEquals(QuicMode.SOFT_DISABLE, blocked?.quicMode)
        assertEquals(PreferredStack.H2, blocked?.preferredStack)
        assertEquals(DnsMode.DOH_PRIMARY, blocked?.dnsMode)
        assertEquals(TcpFamily.REC_PRE_SNI, blocked?.tcpFamily)
        assertEquals(DirectModeOutcome.NO_DIRECT_SOLUTION, blocked?.outcome)
        assertEquals(DirectTransportClass.IP_BLOCK_SUSPECT, blocked?.transportClass)
        assertEquals(DirectModeReasonCode.IP_BLOCKED, blocked?.reasonCode)
        assertEquals(999L, blocked?.cooldownUntil)
        assertEquals(321L, blocked?.updatedAt)

        assertNotNull(transparent)
        assertEquals("example.org:443", transparent?.authority)
        assertEquals(QuicMode.ALLOW, transparent?.quicMode)
        assertEquals(322L, transparent?.updatedAt)
    }

    @Test
    fun `ui preferences round trip tcp flag masks`() {
        val preferences =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.Fake,
                                    marker = "host+1",
                                    tcpFlagsSet = "syn|fin",
                                    tcpFlagsUnset = "ack",
                                    tcpFlagsOrigSet = "psh|urg",
                                    tcpFlagsOrigUnset = "ece",
                                ),
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())
        val step = decoded?.chains?.tcpSteps?.singleOrNull()

        assertNotNull(step)
        assertEquals("fin|syn", step?.tcpFlagsSet)
        assertEquals("ack", step?.tcpFlagsUnset)
        assertEquals("psh|urg", step?.tcpFlagsOrigSet)
        assertEquals("ece", step?.tcpFlagsOrigUnset)
    }

    @Test
    fun `ui preferences round trip fake ordering fields`() {
        val preferences =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(kind = TcpChainStepKind.TlsRec, marker = "extlen"),
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.FakeSplit,
                                    marker = "host+1",
                                    fakeOrder = "2",
                                    fakeSeqMode = "sequential",
                                ),
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())
        val step = decoded?.chains?.tcpSteps?.lastOrNull()

        assertNotNull(step)
        assertEquals("2", step?.fakeOrder)
        assertEquals("sequential", step?.fakeSeqMode)
    }

    @Test
    fun `ui preferences round trip fake packet ip id mode`() {
        val preferences =
            RipDpiProxyUIPreferences(
                fakePackets =
                    RipDpiFakePacketConfig(
                        ipIdMode = "SeqGroup",
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())

        assertEquals("seqgroup", decoded?.fakePackets?.ipIdMode)
    }

    @Test
    fun `ui preferences round trip morph policy through runtime context`() {
        val preferences =
            RipDpiProxyUIPreferences(
                runtimeContext =
                    RipDpiRuntimeContext(
                        morphPolicy =
                            RipDpiMorphPolicy(
                                id = " balanced ",
                                firstFlightSizeMin = 320,
                                firstFlightSizeMax = 768,
                                paddingEnvelopeMin = 16,
                                paddingEnvelopeMax = 96,
                                entropyTargetPermil = 3400,
                                tcpBurstCadenceMs = listOf(0, 12, 24),
                                tlsBurstCadenceMs = listOf(0, 8),
                                quicBurstProfile = " Compat_Burst ",
                                fakePacketShapeProfile = " Compat_Default ",
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())
        val morphPolicy = decoded?.runtimeContext?.morphPolicy

        assertNotNull(morphPolicy)
        assertEquals("balanced", morphPolicy?.id)
        assertEquals(320, morphPolicy?.firstFlightSizeMin)
        assertEquals(768, morphPolicy?.firstFlightSizeMax)
        assertEquals(16, morphPolicy?.paddingEnvelopeMin)
        assertEquals(96, morphPolicy?.paddingEnvelopeMax)
        assertEquals(3400, morphPolicy?.entropyTargetPermil)
        assertEquals(listOf(0, 12, 24), morphPolicy?.tcpBurstCadenceMs)
        assertEquals(listOf(0, 8), morphPolicy?.tlsBurstCadenceMs)
        assertEquals("compat_burst", morphPolicy?.quicBurstProfile)
        assertEquals("compat_default", morphPolicy?.fakePacketShapeProfile)
    }

    @Test
    fun `ui preferences round trip warp ws tunnel and log context sections`() {
        val preferences = warpWsTunnelAndLogContextPreferences()
        val decoded = decodeRipDpiProxyUiPreferences(preferences.toNativeConfigJson())
        assertWarpWsTunnelAndLogContextRoundTrip(decoded)
    }

    private fun warpWsTunnelAndLogContextPreferences() =
        RipDpiProxyUIPreferences(
            warp =
                RipDpiWarpConfig(
                    enabled = true,
                    routeMode = "rules",
                    routeHosts = "example.org\nexample.net",
                    builtInRulesEnabled = false,
                    endpointSelectionMode = "manual",
                    manualEndpoint =
                        RipDpiWarpManualEndpointConfig(
                            host = "engage.cloudflareclient.com",
                            ipv4 = "162.159.193.10",
                            ipv6 = "2606:4700:d0::a29f:c10a",
                            port = 2409,
                        ),
                    scannerEnabled = false,
                    scannerParallelism = 4,
                    scannerMaxRttMs = 900,
                    amneziaPreset = "custom",
                    amnezia =
                        RipDpiWarpAmneziaConfig(
                            enabled = true,
                            jc = 5,
                            jmin = 2,
                            jmax = 7,
                            h1 = "11",
                            h2 = "12",
                            h3 = "13",
                            h4 = "14",
                            s1 = 21,
                            s2 = 22,
                            s3 = 0,
                            s4 = 0,
                        ),
                    localSocksHost = "127.0.0.9",
                    localSocksPort = 12090,
                ),
            wsTunnel = RipDpiWsTunnelConfig(enabled = true, mode = "telegram"),
            logContext =
                RipDpiLogContext(
                    runtimeId = " runtime-1 ",
                    mode = " Audit ",
                    policySignature = " policy-v1 ",
                    fingerprintHash = " fp-123 ",
                    diagnosticsSessionId = " diag-321 ",
                ),
        )

    private fun assertWarpWsTunnelAndLogContextRoundTrip(decoded: RipDpiProxyUIPreferences?) {
        val warp = decoded?.warp
        val wsTunnel = decoded?.wsTunnel
        val logContext = decoded?.logContext

        assertNotNull(warp)
        assertEquals(true, warp?.enabled)
        assertEquals("rules", warp?.routeMode)
        assertEquals("example.org\nexample.net", warp?.routeHosts)
        assertEquals(false, warp?.builtInRulesEnabled)
        assertEquals("manual", warp?.endpointSelectionMode)
        assertEquals("engage.cloudflareclient.com", warp?.manualEndpoint?.host)
        assertEquals("162.159.193.10", warp?.manualEndpoint?.ipv4)
        assertEquals("2606:4700:d0::a29f:c10a", warp?.manualEndpoint?.ipv6)
        assertEquals(2409, warp?.manualEndpoint?.port)
        assertEquals(false, warp?.scannerEnabled)
        assertEquals(4, warp?.scannerParallelism)
        assertEquals(900, warp?.scannerMaxRttMs)
        assertEquals("custom", warp?.amneziaPreset)
        assertEquals(true, warp?.amnezia?.enabled)
        assertEquals(5, warp?.amnezia?.jc)
        assertEquals(0, warp?.amnezia?.s4)
        assertEquals("127.0.0.9", warp?.localSocksHost)
        assertEquals(12090, warp?.localSocksPort)
        assertEquals(true, wsTunnel?.enabled)
        assertEquals("telegram", wsTunnel?.mode)
        assertEquals("runtime-1", logContext?.runtimeId)
        assertEquals("audit", logContext?.mode)
        assertEquals("policy-v1", logContext?.policySignature)
        assertEquals("fp-123", logContext?.fingerprintHash)
        assertEquals("diag-321", logContext?.diagnosticsSessionId)
    }
}

class RipDpiProxyJsonMieruSelectionTest {
    @Test
    fun `runtime relay selection replaces prior Mieru options including absence`() {
        val previous =
            RipDpiProxyUIPreferences(
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = "mieru",
                        profileId = "previous",
                        mieruHandshakeMode = MieruHandshakeNoWait,
                        mieruTrafficPattern = MieruTrafficPattern(seed = 42),
                    ),
            )
        val original = Json.parseToJsonElement(previous.toNativeConfigJson()).jsonObject
        val originalRelay = original.getValue("upstreamRelay").jsonObject
        val futureOption = JsonPrimitive("retain-me")
        val source =
            JsonObject(
                original +
                    ("futureTopLevel" to futureOption) +
                    ("upstreamRelay" to JsonObject(originalRelay + ("futureRelayOption" to futureOption))),
            )
        val patterns =
            listOf(null, MieruTrafficPattern(), MieruTrafficPattern(tcpFragment = MieruTcpFragment(false, 0)))
        for (mode in listOf(null, MieruHandshakeDefault, MieruHandshakeStandard, MieruHandshakeNoWait)) {
            for (pattern in patterns) {
                val selected =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = "mieru",
                        profileId = "selected",
                        mieruHandshakeMode = mode,
                        mieruTrafficPattern = pattern,
                    )
                val runtime =
                    RipDpiProxyJsonPreferences(
                        source.toString(),
                    ).withRelayRuntimeSelection(selected, "127.0.0.1", 12980)
                val rendered = Json.parseToJsonElement(runtime.toNativeConfigJson()).jsonObject
                val relay = runtime.relayConfigOrNull()

                assertEquals(mode to pattern, relay?.mieruHandshakeMode to relay?.mieruTrafficPattern)
                assertEquals("selected", relay?.profileId)
                assertEquals(12980, relay?.localSocksPort)
                assertEquals(futureOption, rendered["futureTopLevel"])
                assertEquals(futureOption, rendered.getValue("upstreamRelay").jsonObject["futureRelayOption"])
            }
        }
    }
}
