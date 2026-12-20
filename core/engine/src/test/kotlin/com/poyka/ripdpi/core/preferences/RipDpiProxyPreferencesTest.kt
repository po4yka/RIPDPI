package com.poyka.ripdpi.core.preferences

import com.poyka.ripdpi.core.AmneziaWgAllTrafficRouteHosts
import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.OwnedRelayQuicMigrationConfig
import com.poyka.ripdpi.core.RipDpiAdaptiveFallbackConfig
import com.poyka.ripdpi.core.RipDpiChainConfig
import com.poyka.ripdpi.core.RipDpiFakePacketConfig
import com.poyka.ripdpi.core.RipDpiHostAutolearnConfig
import com.poyka.ripdpi.core.RipDpiHostsConfig
import com.poyka.ripdpi.core.RipDpiListenConfig
import com.poyka.ripdpi.core.RipDpiParserEvasionConfig
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyJsonPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiQuicConfig
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.awgConfigOrNull
import com.poyka.ripdpi.core.codec.LocalProxySessionOverrides
import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.core.ownedRelayQuicMigrationConfig
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.core.withAwgEgressPort
import com.poyka.ripdpi.core.withLocalProxySessionOverrides
import com.poyka.ripdpi.core.withProxyLogContext
import com.poyka.ripdpi.core.withRelayRuntimeSelection
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.relay.MieruHandshakeDefault
import com.poyka.ripdpi.data.relay.MieruHandshakeNoWait
import com.poyka.ripdpi.data.relay.MieruHandshakeStandard
import com.poyka.ripdpi.data.relay.MieruPaddingPattern
import com.poyka.ripdpi.data.relay.MieruTcpFragment
import com.poyka.ripdpi.data.relay.MieruTrafficPattern
import com.poyka.ripdpi.data.strategy.ActivationFilterModel
import com.poyka.ripdpi.data.strategy.AdaptiveMarkerMethod
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.EntropyModeCombined
import com.poyka.ripdpi.data.strategy.FakeTlsSniModeRandomized
import com.poyka.ripdpi.data.strategy.HttpFakeProfileCloudflareGet
import com.poyka.ripdpi.data.strategy.NumericRangeModel
import com.poyka.ripdpi.data.strategy.QuicFakeProfileRealisticInitial
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.TlsFakeProfileGoogleChrome
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.data.strategy.UdpFakeProfileDnsQuery
import com.poyka.ripdpi.data.warp.WarpRouteModeRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@Suppress("LargeClass")
class RipDpiProxyPreferencesTest {
    private companion object {
        const val LegacyCommandLineProgram = "cia" + "dpi"
        const val LegacyStrategyPreset = "bye" + "dpi_default"
        const val TestLocalProxyAuth = "alpha-123"
    }

    @Test
    fun commandLinePreferencesEncodeSingleJsonPayload() {
        val preferences = RipDpiProxyCmdPreferences("--port 1081 --no-domain")

        val payload = preferences.toNativeConfigJson().parseJsonObject()

        assertEquals("command_line", payload.string("kind"))
        val args = payload.array("args")
        assertEquals("ripdpi", args[0].jsonPrimitive.content)
        assertTrue("--port" in args.map { it.jsonPrimitive.content })
        assertTrue("--no-domain" in args.map { it.jsonPrimitive.content })
    }

    @Test
    fun commandLinePreferencesRewriteSessionLocalProxyOverrides() {
        val preferences =
            RipDpiProxyJsonPreferences(
                configJson = RipDpiProxyCmdPreferences("--port 1081 --no-domain").toNativeConfigJson(),
                localProxyOverrides =
                    LocalProxySessionOverrides(listenPortOverride = 0, authToken = TestLocalProxyAuth),
            )

        val payload = preferences.toNativeConfigJson().parseJsonObject()
        val overrides = payload.objectAt("sessionOverrides")

        assertEquals(0, overrides.int("listenPortOverride"))
        assertEquals(TestLocalProxyAuth, overrides.string("authToken"))
    }

    @Test
    fun commandLineJsonPreferencesIgnoreRelayRuntimeSelection() {
        val preferences =
            RipDpiProxyJsonPreferences(
                configJson = RipDpiProxyCmdPreferences("--port 1081 --no-domain").toNativeConfigJson(),
                localProxyOverrides =
                    LocalProxySessionOverrides(listenPortOverride = 0, authToken = TestLocalProxyAuth),
            )

        val routed =
            preferences.withRelayRuntimeSelection(
                selectedConfig =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindHysteria2,
                        profileId = "race-winner",
                    ),
                localSocksHost = "127.0.0.1",
                localSocksPort = 41_255,
            )
        val payload = routed.toNativeConfigJson().parseJsonObject()
        val overrides = payload.objectAt("sessionOverrides")

        assertEquals("command_line", payload.string("kind"))
        assertEquals(0, overrides.int("listenPortOverride"))
        assertEquals(TestLocalProxyAuth, overrides.string("authToken"))
    }

    @Test
    fun legacyCommandLinePayloadsAreRejectedOnRewrite() {
        val legacyJson =
            RipDpiProxyCmdPreferences("--port 1081")
                .toNativeConfigJson()
                .replace("\"ripdpi\"", "\"$LegacyCommandLineProgram\"")

        try {
            RipDpiProxyJsonPreferences(legacyJson).toNativeConfigJson()
            fail("Expected legacy command-line program alias to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun legacyUiPayloadsRejectStrategyPresetAliasOnRewrite() {
        val legacyJson =
            RipDpiProxyUIPreferences()
                .toNativeConfigJson()
                .withTopLevelString("strategyPreset", LegacyStrategyPreset)

        try {
            RipDpiProxyJsonPreferences(legacyJson).toNativeConfigJson()
            fail("Expected legacy strategy preset alias to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    @Suppress("LongMethod")
    fun uiPreferencesEncodeGroupedSections() {
        val preferences =
            RipDpiProxyUIPreferences(
                listen = RipDpiListenConfig(ip = "127.0.0.1", port = 1080, maxConnections = 1024),
                hosts = RipDpiHostsConfig(mode = RipDpiHostsConfig.Mode.Blacklist, entries = "example.com"),
                fakePackets =
                    RipDpiFakePacketConfig(
                        fakeSni = "www.example.com",
                        httpFakeProfile = HttpFakeProfileCloudflareGet,
                        fakeTlsUseOriginal = true,
                        fakeTlsRandomize = true,
                        fakeTlsDupSessionId = true,
                        fakeTlsPadEncap = true,
                        fakeTlsSize = 192,
                        fakeTlsSniMode = FakeTlsSniModeRandomized,
                        tlsFakeProfile = TlsFakeProfileGoogleChrome,
                        udpFakeProfile = UdpFakeProfileDnsQuery,
                        adaptiveFakeTtlEnabled = true,
                        adaptiveFakeTtlDelta = -1,
                        adaptiveFakeTtlMin = 3,
                        adaptiveFakeTtlMax = 12,
                        adaptiveFakeTtlFallback = 9,
                        quicBindLowPort = true,
                        quicMigrateAfterHandshake = true,
                        entropyMode = EntropyModeCombined,
                        entropyPaddingTargetPermil = 3600,
                        entropyPaddingMax = 384,
                        shannonEntropyTargetPermil = 7900,
                        tlsFingerprintProfile = TlsFingerprintProfileChromeStable,
                        ipIdMode = "seqgroup",
                    ),
                quic =
                    RipDpiQuicConfig(
                        fakeProfile = QuicFakeProfileRealisticInitial,
                        fakeHost = "video.example.test",
                    ),
                hostAutolearn =
                    RipDpiHostAutolearnConfig(
                        enabled = true,
                        penaltyTtlHours = 12,
                        maxHosts = 1024,
                        storePath = "/data/user/0/com.poyka.ripdpi/no_backup/ripdpi/host-autolearn-v2.json",
                    ),
            )

        val payload = preferences.toNativeConfigJson().parseJsonObject()
        val listen = payload.objectAt("listen")
        val protocols = payload.objectAt("protocols")
        val chains = payload.objectAt("chains")
        val fakePackets = payload.objectAt("fakePackets")
        val hosts = payload.objectAt("hosts")
        val quic = payload.objectAt("quic")
        val hostAutolearn = payload.objectAt("hostAutolearn")

        assertEquals("ui", payload.string("kind"))
        assertEquals("127.0.0.1", listen.string("ip"))
        assertEquals(1024, listen.int("maxConnections"))
        assertEquals("true", protocols.string("desyncHttp"))
        assertEquals("split", chains.array("tcpSteps")[0].jsonObject.string("kind"))
        assertEquals("blacklist", hosts.string("mode"))
        assertEquals("example.com", hosts.string("entries"))
        assertEquals("www.example.com", fakePackets.string("fakeSni"))
        assertEquals(HttpFakeProfileCloudflareGet, fakePackets.string("httpFakeProfile"))
        assertEquals("true", fakePackets.string("fakeTlsUseOriginal"))
        assertEquals(FakeTlsSniModeRandomized, fakePackets.string("fakeTlsSniMode"))
        assertEquals(TlsFakeProfileGoogleChrome, fakePackets.string("tlsFakeProfile"))
        assertEquals(UdpFakeProfileDnsQuery, fakePackets.string("udpFakeProfile"))
        assertEquals(9, fakePackets.int("adaptiveFakeTtlFallback"))
        assertEquals("true", fakePackets.string("quicBindLowPort"))
        assertEquals("true", fakePackets.string("quicMigrateAfterHandshake"))
        assertEquals(EntropyModeCombined, fakePackets.string("entropyMode"))
        assertEquals(3600, fakePackets.int("entropyPaddingTargetPermil"))
        assertEquals(384, fakePackets.int("entropyPaddingMax"))
        assertEquals(7900, fakePackets.int("shannonEntropyTargetPermil"))
        assertEquals(TlsFingerprintProfileChromeStable, fakePackets.string("tlsFingerprintProfile"))
        assertEquals("seqgroup", fakePackets.string("ipIdMode"))
        assertEquals(QuicFakeProfileRealisticInitial, quic.string("fakeProfile"))
        assertEquals("video.example.test", quic.string("fakeHost"))
        assertEquals("true", hostAutolearn.string("enabled"))
        assertEquals(12, hostAutolearn.int("penaltyTtlHours"))
        assertEquals(1024, hostAutolearn.int("maxHosts"))
        assertEquals(
            "/data/user/0/com.poyka.ripdpi/no_backup/ripdpi/host-autolearn-v2.json",
            hostAutolearn.string("storePath"),
        )
        assertFalse("desyncMethod" in payload)
        assertFalse("splitMarker" in payload)
        assertFalse("hostsMode" in payload)
        assertFalse("udpFakeCount" in payload)
    }

    @Test
    fun decodeUiPreferencesRejectsLegacyFlatUiPayload() {
        val decoded =
            decodeRipDpiProxyUiPreferences(
                """
                {
                  "kind":"ui",
                  "ip":"127.0.0.1",
                  "port":1080,
                  "desyncMethod":"disorder"
                }
                """.trimIndent(),
            )

        assertNull(decoded)
    }

    @Test
    fun uiPreferencesDropHostsWhenModeDisabled() {
        val preferences =
            RipDpiProxyUIPreferences(
                hosts = RipDpiHostsConfig(mode = RipDpiHostsConfig.Mode.Disable, entries = "example.com"),
            )

        val payload = preferences.toNativeConfigJson().parseJsonObject()
        val hosts = payload.objectAt("hosts")

        assertEquals("disable", hosts.string("mode"))
        assertEquals(null, hosts["entries"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun uiPreferencesEncodeQuicOverrides() {
        val preferences =
            RipDpiProxyUIPreferences(
                quic =
                    RipDpiQuicConfig(
                        initialMode = "route",
                        supportV1 = false,
                        supportV2 = true,
                        fakeProfile = "compat_default",
                        fakeHost = "Video.Example.TEST.",
                    ),
            )

        val payload = preferences.toNativeConfigJson().parseJsonObject().objectAt("quic")

        assertEquals("route", payload.string("initialMode"))
        assertEquals("false", payload.string("supportV1"))
        assertEquals("true", payload.string("supportV2"))
        assertEquals("compat_default", payload.string("fakeProfile"))
        assertEquals("video.example.test", payload.string("fakeHost"))
    }

    @Test
    fun uiPreferencesEncodeExtendedHttpParserEvasions() {
        val preferences =
            RipDpiProxyUIPreferences(
                parserEvasions =
                    RipDpiParserEvasionConfig(
                        hostMixedCase = true,
                        domainMixedCase = true,
                        hostRemoveSpaces = true,
                        httpMethodEol = true,
                        httpUnixEol = true,
                    ),
            )

        val payload = preferences.toNativeConfigJson().parseJsonObject().objectAt("parserEvasions")

        assertEquals("true", payload.string("hostMixedCase"))
        assertEquals("true", payload.string("domainMixedCase"))
        assertEquals("true", payload.string("hostRemoveSpaces"))
        assertEquals("true", payload.string("httpMethodEol"))
        assertEquals("true", payload.string("httpUnixEol"))
    }

    @Test
    fun uiPreferencesEncodeAndRoundTripRelayConfig() {
        val original =
            RipDpiProxyUIPreferences(
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindVlessReality,
                        profileId = "edge",
                        server = "relay.example.test",
                        serverPort = 443,
                        serverName = "cdn.example.test",
                        realityPublicKey = "public-key",
                        realityShortId = "short01",
                        localSocksHost = "127.0.0.5",
                        localSocksPort = 2090,
                        udpEnabled = false,
                        tcpFallbackEnabled = true,
                    ),
            )

        val payload = original.toNativeConfigJson().parseJsonObject().objectAt("upstreamRelay")
        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals("true", payload.string("enabled"))
        assertEquals(RelayKindVlessReality, payload.string("kind"))
        assertEquals("edge", payload.string("profileId"))
        assertEquals("relay.example.test", payload.string("server"))
        assertEquals(443, payload.int("serverPort"))
        assertEquals("cdn.example.test", payload.string("serverName"))
        assertEquals("public-key", payload.string("realityPublicKey"))
        assertEquals("short01", payload.string("realityShortId"))
        assertEquals("127.0.0.5", payload.string("localSocksHost"))
        assertEquals(2090, payload.int("localSocksPort"))
        assertEquals("false", payload.string("udpEnabled"))
        assertEquals("true", payload.string("tcpFallbackEnabled"))
        assertEquals(original.relay, decoded?.relay)
    }

    @Test
    fun uiPreferencesRoundTripRawMieruPresenceWithoutResolvingDefaults() {
        val sparse =
            MieruTrafficPattern(
                seed = 0,
                unlockAll = false,
                tcpFragment = MieruTcpFragment(enable = false, maxSleepMs = 0),
                padding = MieruPaddingPattern(maxEndPaddingLen = 0),
            )
        for (kind in listOf("mieru", RelayKindHysteria2)) {
            for (mode in listOf(null, MieruHandshakeDefault, MieruHandshakeStandard, MieruHandshakeNoWait)) {
                val original =
                    RipDpiProxyUIPreferences(
                        relay = RipDpiRelayConfig(kind = kind, mieruHandshakeMode = mode, mieruTrafficPattern = sparse),
                    )
                val wire = original.toNativeConfigJson()
                val relay = wire.parseJsonObject().objectAt("upstreamRelay")
                val pattern = relay.objectAt("mieruTrafficPattern")

                assertEquals(mode, relay["mieruHandshakeMode"]?.jsonPrimitive?.contentOrNull)
                assertEquals("false", pattern.string("unlockAll"))
                assertEquals(0, pattern.int("seed"))
                assertEquals("false", pattern.objectAt("tcpFragment").string("enable"))
                assertEquals(0, pattern.objectAt("tcpFragment").int("maxSleepMs"))
                assertNull(pattern.objectAt("padding")["maxMiddlePaddingLen"]?.jsonPrimitive?.contentOrNull)
                assertEquals(0, pattern.objectAt("padding").int("maxEndPaddingLen"))
                assertEquals(original.relay, decodeRipDpiProxyUiPreferences(wire)?.relay)
            }
        }
    }

    @Test
    fun uiPreferencesEncodeAndRoundTripGoogleAppsScriptRelayConfig() {
        val original =
            RipDpiProxyUIPreferences(
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindGoogleAppsScript,
                        profileId = "gas",
                        appsScriptScriptIds = listOf("script-a", "script-b"),
                        appsScriptGoogleIp = "142.250.185.142",
                        appsScriptFrontDomain = "script.google.com",
                        appsScriptSniHosts = listOf("script.google.com", "www.google.com"),
                        appsScriptVerifySsl = false,
                        appsScriptParallelRelay = true,
                        appsScriptDirectHosts = listOf("youtube.com", "ytimg.com"),
                    ),
            )

        val payload = original.toNativeConfigJson().parseJsonObject().objectAt("upstreamRelay")
        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals(RelayKindGoogleAppsScript, payload.string("kind"))
        assertEquals(
            listOf("script-a", "script-b"),
            payload.array("appsScriptScriptIds").map { it.jsonPrimitive.content },
        )
        assertEquals("142.250.185.142", payload.string("appsScriptGoogleIp"))
        assertEquals("script.google.com", payload.string("appsScriptFrontDomain"))
        assertEquals(
            listOf("script.google.com", "www.google.com"),
            payload.array("appsScriptSniHosts").map { it.jsonPrimitive.content },
        )
        assertEquals("false", payload.string("appsScriptVerifySsl"))
        assertEquals("true", payload.string("appsScriptParallelRelay"))
        assertEquals(
            listOf("youtube.com", "ytimg.com"),
            payload.array("appsScriptDirectHosts").map { it.jsonPrimitive.content },
        )
        assertEquals(original.relay, decoded?.relay)
    }

    @Test
    fun uiPreferencesEncodeHostfakeChainOptions() {
        val preferences =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.HostFake,
                                    marker = "endhost+8",
                                    midhostMarker = "midsld",
                                    fakeHostTemplate = "googlevideo.com",
                                ),
                            ),
                    ),
            )

        val step =
            preferences
                .toNativeConfigJson()
                .parseJsonObject()
                .objectAt("chains")
                .array("tcpSteps")[0]
                .jsonObject

        assertEquals("hostfake", step.string("kind"))
        assertEquals("endhost+8", step.string("marker"))
        assertEquals("midsld", step.string("midhostMarker"))
        assertEquals("googlevideo.com", step.string("fakeHostTemplate"))
        assertEquals(0, step.int("fragmentCount"))
        assertEquals(0, step.int("minFragmentSize"))
        assertEquals(0, step.int("maxFragmentSize"))
    }

    @Test
    fun uiPreferencesEncodeAndRoundTripSeqOverlapChainOptions() {
        val original =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.TlsRec,
                                    marker = "extlen",
                                ),
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.SeqOverlap,
                                    marker = "midsld",
                                    overlapSize = 16,
                                    fakeMode = "rand",
                                ),
                            ),
                    ),
            )

        val steps =
            original
                .toNativeConfigJson()
                .parseJsonObject()
                .objectAt("chains")
                .array("tcpSteps")
                .map { it.jsonObject }
        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals("tlsrec", steps[0].string("kind"))
        assertEquals("extlen", steps[0].string("marker"))
        assertEquals("seqovl", steps[1].string("kind"))
        assertEquals("midsld", steps[1].string("marker"))
        assertEquals(16, steps[1].int("overlapSize"))
        assertEquals("rand", steps[1].string("fakeMode"))
        assertEquals(original.chains.tcpSteps, decoded?.chains?.tcpSteps)
    }

    @Test
    fun uiPreferencesEncodeAndRoundTripMultidisorderChainOptions() {
        val original =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.TlsRec,
                                    marker = "extlen",
                                ),
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.MultiDisorder,
                                    marker = "sniext",
                                ),
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.MultiDisorder,
                                    marker = "host",
                                ),
                            ),
                    ),
            )

        val steps =
            original
                .toNativeConfigJson()
                .parseJsonObject()
                .objectAt("chains")
                .array("tcpSteps")
                .map { it.jsonObject }
        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals("tlsrec", steps[0].string("kind"))
        assertEquals("multidisorder", steps[1].string("kind"))
        assertEquals("sniext", steps[1].string("marker"))
        assertEquals("multidisorder", steps[2].string("kind"))
        assertEquals("host", steps[2].string("marker"))
        assertEquals(original.chains.tcpSteps, decoded?.chains?.tcpSteps)
    }

    @Test
    fun decodeUiPreferencesRoundTripsHostfakeAndQuicProfile() {
        val original =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.TlsRec,
                                    marker = "extlen",
                                ),
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.HostFake,
                                    marker = "endhost+8",
                                    midhostMarker = "midsld",
                                    fakeHostTemplate = "googlevideo.com",
                                ),
                            ),
                    ),
                quic =
                    RipDpiQuicConfig(
                        fakeProfile = QuicFakeProfileRealisticInitial,
                        fakeHost = "Video.Example.TEST.",
                    ),
                fakePackets =
                    RipDpiFakePacketConfig(
                        httpFakeProfile = HttpFakeProfileCloudflareGet,
                        tlsFakeProfile = TlsFakeProfileGoogleChrome,
                        udpFakeProfile = UdpFakeProfileDnsQuery,
                    ),
                hostAutolearn =
                    RipDpiHostAutolearnConfig(
                        enabled = true,
                        penaltyTtlHours = 6,
                        maxHosts = 512,
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals(original.chainSummary, decoded?.chainSummary)
        assertEquals(QuicFakeProfileRealisticInitial, decoded?.quic?.fakeProfile)
        assertEquals("video.example.test", decoded?.quic?.fakeHost)
        assertEquals(HttpFakeProfileCloudflareGet, decoded?.fakePackets?.httpFakeProfile)
        assertEquals(TlsFakeProfileGoogleChrome, decoded?.fakePackets?.tlsFakeProfile)
        assertEquals(UdpFakeProfileDnsQuery, decoded?.fakePackets?.udpFakeProfile)
        assertEquals(true, decoded?.hostAutolearn?.enabled)
    }

    @Test
    fun decodeUiPreferencesRoundTripsAdaptiveFakeTtl() {
        val original =
            RipDpiProxyUIPreferences(
                fakePackets =
                    RipDpiFakePacketConfig(
                        fakeTtl = 10,
                        adaptiveFakeTtlEnabled = true,
                        adaptiveFakeTtlDelta = 2,
                        adaptiveFakeTtlMin = 4,
                        adaptiveFakeTtlMax = 16,
                        adaptiveFakeTtlFallback = 11,
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals(true, decoded?.fakePackets?.adaptiveFakeTtlEnabled)
        assertEquals(2, decoded?.fakePackets?.adaptiveFakeTtlDelta)
        assertEquals(4, decoded?.fakePackets?.adaptiveFakeTtlMin)
        assertEquals(16, decoded?.fakePackets?.adaptiveFakeTtlMax)
        assertEquals(11, decoded?.fakePackets?.adaptiveFakeTtlFallback)
    }

    @Test
    fun uiPreferencesAdaptiveFakeTtlDefaultsUseUiBias() {
        val json =
            RipDpiProxyUIPreferences(
                fakePackets = RipDpiFakePacketConfig(adaptiveFakeTtlEnabled = true),
            ).toNativeConfigJson()
        val payload = json.parseJsonObject().objectAt("fakePackets")
        val decoded = decodeRipDpiProxyUiPreferences(json)

        assertEquals("true", payload.string("adaptiveFakeTtlEnabled"))
        assertEquals(DefaultAdaptiveFakeTtlDelta, payload.int("adaptiveFakeTtlDelta"))
        assertEquals(3, payload.int("adaptiveFakeTtlMin"))
        assertEquals(12, payload.int("adaptiveFakeTtlMax"))
        assertEquals(8, payload.int("adaptiveFakeTtlFallback"))
        assertEquals(true, decoded?.fakePackets?.adaptiveFakeTtlEnabled)
        assertEquals(DefaultAdaptiveFakeTtlDelta, decoded?.fakePackets?.adaptiveFakeTtlDelta)
    }

    @Test
    fun uiPreferencesEncodeAndRoundTripDetectionResistanceFields() {
        val original =
            RipDpiProxyUIPreferences(
                fakePackets =
                    RipDpiFakePacketConfig(
                        quicBindLowPort = true,
                        quicMigrateAfterHandshake = true,
                        entropyMode = EntropyModeCombined,
                        entropyPaddingTargetPermil = 3600,
                        entropyPaddingMax = 384,
                        shannonEntropyTargetPermil = 7900,
                    ),
                adaptiveFallback =
                    RipDpiAdaptiveFallbackConfig(
                        strategyEvolution = true,
                        evolutionEpsilon = 0.2,
                    ),
            )

        val payload = original.toNativeConfigJson().parseJsonObject()
        val fakePackets = payload.objectAt("fakePackets")
        val adaptiveFallback = payload.objectAt("adaptiveFallback")
        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals("true", fakePackets.string("quicBindLowPort"))
        assertEquals("true", fakePackets.string("quicMigrateAfterHandshake"))
        assertEquals(EntropyModeCombined, fakePackets.string("entropyMode"))
        assertEquals(3600, fakePackets.int("entropyPaddingTargetPermil"))
        assertEquals(384, fakePackets.int("entropyPaddingMax"))
        assertEquals(7900, fakePackets.int("shannonEntropyTargetPermil"))
        assertEquals("true", adaptiveFallback.string("strategyEvolution"))
        assertEquals(0.2, adaptiveFallback.double("evolutionEpsilon"), 0.0)
        assertEquals(original.fakePackets, decoded?.fakePackets)
        assertEquals(original.adaptiveFallback, decoded?.adaptiveFallback)
    }

    @Test
    fun uiPreferencesNormalizeTlsRandRecDefaults() {
        val preferences =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.TlsRandRec,
                                    marker = "sniext+4",
                                ),
                            ),
                    ),
            )

        val step =
            preferences
                .toNativeConfigJson()
                .parseJsonObject()
                .objectAt("chains")
                .array("tcpSteps")[0]
                .jsonObject

        assertEquals("tlsrandrec", step.string("kind"))
        assertEquals("sniext+4", step.string("marker"))
        assertEquals(4, step.int("fragmentCount"))
        assertEquals(16, step.int("minFragmentSize"))
        assertEquals(96, step.int("maxFragmentSize"))
    }

    @Test
    fun uiPreferencesRoundTripEchMarkersWithoutSchemaChanges() {
        val original =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.TlsRec,
                                    marker = "echext",
                                ),
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.Split,
                                    marker = "echext+4",
                                ),
                            ),
                    ),
            )

        val payload = original.toNativeConfigJson().parseJsonObject().objectAt("chains")
        val steps = payload.array("tcpSteps").map { it.jsonObject }
        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals("tlsrec", steps[0].string("kind"))
        assertEquals("echext", steps[0].string("marker"))
        assertEquals("split", steps[1].string("kind"))
        assertEquals("echext+4", steps[1].string("marker"))
        assertEquals(original.chains.tcpSteps, decoded?.chains?.tcpSteps)
    }

    @Test
    fun uiPreferencesEncodeActivationFilters() {
        val preferences =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        groupActivationFilter =
                            ActivationFilterModel(
                                round = NumericRangeModel(start = 1, end = 2),
                                payloadSize = NumericRangeModel(start = 64, end = 512),
                                streamBytes = NumericRangeModel(start = 0, end = 2047),
                            ),
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.Fake,
                                    marker = "host",
                                    activationFilter =
                                        ActivationFilterModel(
                                            round = NumericRangeModel(start = 1, end = 2),
                                            payloadSize = NumericRangeModel(start = 64, end = 512),
                                            tcpHasTimestamp = true,
                                            tcpWindowBelow = 4096,
                                        ),
                                ),
                            ),
                    ),
            )

        val payload = preferences.toNativeConfigJson().parseJsonObject().objectAt("chains")
        val group = payload.objectAt("groupActivationFilter")
        val step = payload.array("tcpSteps")[0].jsonObject
        val filter = step.objectAt("activationFilter")

        assertEquals("1", group.objectAt("round").string("start"))
        assertEquals("2", group.objectAt("round").string("end"))
        assertEquals("64", group.objectAt("payloadSize").string("start"))
        assertEquals("2047", group.objectAt("streamBytes").string("end"))
        assertEquals("1", filter.objectAt("round").string("start"))
        assertEquals("512", filter.objectAt("payloadSize").string("end"))
        assertEquals("true", filter.string("tcpHasTimestamp"))
        assertEquals("4096", filter.string("tcpWindowBelow"))
    }

    @Test
    fun decodeUiPreferencesRoundTripsActivationFilters() {
        val original =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        groupActivationFilter =
                            ActivationFilterModel(
                                round = NumericRangeModel(start = 2, end = 4),
                                streamBytes = NumericRangeModel(start = 0, end = 1199),
                            ),
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(
                                    kind = TcpChainStepKind.Fake,
                                    marker = "host",
                                    activationFilter =
                                        ActivationFilterModel(
                                            round = NumericRangeModel(start = 1, end = 1),
                                            payloadSize = NumericRangeModel(start = 32, end = 256),
                                            tcpHasTimestamp = true,
                                            tcpHasEch = false,
                                            tcpWindowBelow = 4096,
                                            tcpMssBelow = 1400,
                                        ),
                                ),
                            ),
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals(original.chains.groupActivationFilter, decoded?.chains?.groupActivationFilter)
        assertEquals(
            original.chains.tcpSteps
                .first()
                .activationFilter,
            decoded
                ?.chains
                ?.tcpSteps
                ?.first()
                ?.activationFilter,
        )
    }

    @Test
    fun decodeUiPreferencesRoundTripsExtendedHttpParserEvasions() {
        val original =
            RipDpiProxyUIPreferences(
                parserEvasions =
                    RipDpiParserEvasionConfig(
                        hostMixedCase = true,
                        domainMixedCase = true,
                        hostRemoveSpaces = true,
                        httpMethodEol = true,
                        httpUnixEol = true,
                    ),
            )

        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals(true, decoded?.parserEvasions?.hostMixedCase)
        assertEquals(true, decoded?.parserEvasions?.domainMixedCase)
        assertEquals(true, decoded?.parserEvasions?.hostRemoveSpaces)
        assertEquals(true, decoded?.parserEvasions?.httpMethodEol)
        assertEquals(true, decoded?.parserEvasions?.httpUnixEol)
    }

    @Test
    fun awgConfigOrNullReturnsNullWhenNoAwgSet() {
        val preferences = RipDpiProxyUIPreferences()

        assertNull(preferences.awgConfigOrNull())
    }

    @Test
    fun awgConfigOrNullReturnsRequestWhenAwgSet() {
        val request =
            AwgActivationRequest(
                profileId = "test",
                privateKey = "priv",
                peerPublicKey = "pub",
                endpointHost = "1.2.3.4",
                endpointPort = 51820,
                interfaceAddressV4 = "10.0.0.2",
            )
        val preferences = RipDpiProxyUIPreferences(awg = request)

        assertEquals(request, preferences.awgConfigOrNull())
    }

    @Test
    fun awgConfigOrNullAlwaysNullForCmdPreferences() {
        val preferences = RipDpiProxyCmdPreferences("--port 1081")

        assertNull(preferences.awgConfigOrNull())
    }

    @Test
    fun withAwgEgressPortRoutesAllProxyTrafficToAwgSocks() {
        val preferences =
            RipDpiProxyUIPreferences(
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindVlessReality,
                        profileId = "relay-profile",
                    ),
            )

        val routed = preferences.withAwgEgressPort(10809, emptyList()) as RipDpiProxyUIPreferences

        assertNull(routed.awg)
        assertFalse(routed.relay.enabled)
        assertTrue(routed.warp.enabled)
        assertEquals(WarpRouteModeRules, routed.warp.routeMode)
        assertEquals(AmneziaWgAllTrafficRouteHosts, routed.warp.routeHosts)
        assertEquals("127.0.0.1", routed.warp.localSocksHost)
        assertEquals(10809, routed.warp.localSocksPort)
    }

    @Test
    fun localProxySessionOverridesPreserveAwgPrecedenceUntilProxyStackConsumesIt() {
        val request =
            AwgActivationRequest(
                profileId = "awg-selected",
                privateKey = "private",
                peerPublicKey = "peer",
                endpointHost = "198.51.100.10",
                endpointPort = 51820,
                interfaceAddressV4 = "10.8.0.2/32",
            )
        val preferences =
            RipDpiProxyUIPreferences(
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindVlessReality,
                        profileId = "relay-profile",
                    ),
                awg = request,
            ).withLocalProxySessionOverrides(LocalProxySessionOverrides(listenPortOverride = 0, authToken = "token"))

        assertEquals(request, preferences.awgConfigOrNull())

        val withLogContext = preferences.withProxyLogContext(RipDpiLogContext(runtimeId = "runtime", mode = "vpn"))

        assertEquals(request, withLogContext.awgConfigOrNull())

        val routed = withLogContext.withAwgEgressPort(10809, emptyList())
        val payload = routed.toNativeConfigJson().parseJsonObject()
        val relay = payload.objectAt("upstreamRelay")
        val warp = payload.objectAt("warp")
        val overrides = payload.objectAt("sessionOverrides")

        assertNull(routed.awgConfigOrNull())
        assertNull(routed.relayConfigOrNull())
        assertFalse(relay.boolean("enabled"))
        assertEquals("off", relay.string("kind"))
        assertTrue(warp.boolean("enabled"))
        assertEquals(WarpRouteModeRules, warp.string("routeMode"))
        assertEquals(AmneziaWgAllTrafficRouteHosts, warp.string("routeHosts"))
        assertEquals(10809, warp.int("localSocksPort"))
        assertEquals(0, overrides.int("listenPortOverride"))
        assertEquals("token", overrides.string("authToken"))
    }

    @Test
    fun jsonPreferencesPreserveAwgSelectionAndRouteToAwgSocks() {
        val request =
            AwgActivationRequest(
                profileId = "awg-remembered",
                privateKey = "private",
                peerPublicKey = "peer",
                endpointHost = "198.51.100.20",
                endpointPort = 51820,
                interfaceAddressV4 = "10.8.0.3/32",
            )
        val rememberedJson =
            RipDpiProxyUIPreferences(
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindVlessReality,
                        profileId = "remembered-relay",
                    ),
            ).toNativeConfigJson()
        val preferences =
            RipDpiProxyJsonPreferences(
                configJson = rememberedJson,
                localProxyOverrides =
                    LocalProxySessionOverrides(listenPortOverride = 0, authToken = "token"),
                awg = request,
            )

        assertEquals(request, preferences.awgConfigOrNull())

        val routed = preferences.withAwgEgressPort(10809, emptyList())
        val payload = routed.toNativeConfigJson().parseJsonObject()
        val relay = payload.objectAt("upstreamRelay")
        val warp = payload.objectAt("warp")
        val overrides = payload.objectAt("sessionOverrides")

        assertNull(routed.awgConfigOrNull())
        assertNull(routed.relayConfigOrNull())
        assertFalse(relay.boolean("enabled"))
        assertEquals("off", relay.string("kind"))
        assertTrue(warp.boolean("enabled"))
        assertEquals(WarpRouteModeRules, warp.string("routeMode"))
        assertEquals(AmneziaWgAllTrafficRouteHosts, warp.string("routeHosts"))
        assertEquals(10809, warp.int("localSocksPort"))
        assertEquals(0, overrides.int("listenPortOverride"))
        assertEquals("token", overrides.string("authToken"))
    }

    @Test
    fun jsonPreferencesRouteToPromotedRelayRaceEndpoint() {
        val encodedRememberedJson =
            RipDpiProxyUIPreferences(
                nativeLogLevel = "debug",
                relay =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindVlessReality,
                        profileId = "remembered-relay",
                        server = "relay.example",
                        serverPort = 2053,
                        realityPublicKey = "remembered-public-key",
                        localSocksHost = "127.0.0.1",
                        localSocksPort = 11980,
                    ),
            ).toNativeConfigJson()
        val rememberedPayload = encodedRememberedJson.parseJsonObject()
        val rememberedRelay = rememberedPayload.objectAt("upstreamRelay")
        val rememberedJson =
            JsonObject(
                rememberedPayload.toMutableMap().apply {
                    put(
                        "upstreamRelay",
                        JsonObject(
                            rememberedRelay.toMutableMap().apply {
                                put("futureRelayField", JsonPrimitive("preserved"))
                            },
                        ),
                    )
                },
            ).toString()
        val preferences =
            RipDpiProxyJsonPreferences(
                configJson = rememberedJson,
                logContext = RipDpiLogContext(runtimeId = "runtime", mode = "vpn"),
                localProxyOverrides =
                    LocalProxySessionOverrides(listenPortOverride = 0, authToken = "token"),
            )

        val routed =
            preferences.withRelayRuntimeSelection(
                selectedConfig =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindHysteria2,
                        profileId = "promoted-relay",
                        localSocksCredentials = LocalSocksCredentials("session-user", "pass-1"),
                    ),
                localSocksHost = "127.0.0.1",
                localSocksPort = 41255,
            )
        val payload = routed.toNativeConfigJson().parseJsonObject()
        val relay = payload.objectAt("upstreamRelay")
        // The native proxy authenticates to the started relay listener with its session credentials.
        assertEquals("session-user", relay.string("localSocksUsername"))
        assertEquals("pass-1", relay.string("localSocksPassword"))
        assertEquals("pass-1", routed.relayConfigOrNull()?.localSocksCredentials?.password)
        val overrides = payload.objectAt("sessionOverrides")
        val logContext = payload.objectAt("logContext")

        assertTrue(relay.boolean("enabled"))
        val defaults = RipDpiRelayConfig()
        assertEquals(RelayKindHysteria2, relay.string("kind"))
        assertEquals("promoted-relay", relay.string("profileId"))
        assertEquals("127.0.0.1", relay.string("localSocksHost"))
        assertEquals(41255, relay.int("localSocksPort"))
        assertEquals(defaults.server, relay.string("server"))
        assertEquals(defaults.serverPort, relay.int("serverPort"))
        assertEquals(defaults.realityPublicKey, relay.string("realityPublicKey"))
        assertEquals("preserved", relay.string("futureRelayField"))
        assertEquals("debug", payload.string("nativeLogLevel"))
        assertEquals(0, overrides.int("listenPortOverride"))
        assertEquals("token", overrides.string("authToken"))
        assertEquals("runtime", logContext.string("runtimeId"))
        assertEquals("vpn", logContext.string("mode"))
    }

    @Test
    fun decodeUiPreferencesRoundTripsAdaptiveMarkersUnchanged() {
        val original =
            RipDpiProxyUIPreferences(
                chains =
                    RipDpiChainConfig(
                        tcpSteps =
                            listOf(
                                TcpChainStepModel(TcpChainStepKind.TlsRec, "extlen"),
                                TcpChainStepModel(TcpChainStepKind.Split, AdaptiveMarkerMethod),
                            ),
                    ),
            )

        val payload = original.toNativeConfigJson().parseJsonObject().objectAt("chains")
        val decoded = decodeRipDpiProxyUiPreferences(original.toNativeConfigJson())

        assertEquals(AdaptiveMarkerMethod, payload.array("tcpSteps")[1].jsonObject.string("marker"))
        assertEquals(
            AdaptiveMarkerMethod,
            decoded
                ?.chains
                ?.tcpSteps
                ?.get(1)
                ?.marker,
        )
    }
}

private fun String.parseJsonObject(): JsonObject = Json.parseToJsonElement(this).jsonObject

private fun String.withTopLevelString(
    name: String,
    value: String,
): String =
    JsonObject(
        parseJsonObject()
            .toMutableMap()
            .apply { put(name, JsonPrimitive(value)) },
    ).toString()

private fun JsonObject.objectAt(name: String): JsonObject = getValue(name).jsonObject

private fun JsonObject.string(name: String): String = (getValue(name) as JsonPrimitive).content

private fun JsonObject.boolean(name: String): Boolean = (getValue(name) as JsonPrimitive).content.toBoolean()

private fun JsonObject.int(name: String): Int = (getValue(name) as JsonPrimitive).content.toInt()

private fun JsonObject.double(name: String): Double = (getValue(name) as JsonPrimitive).content.toDouble()

private fun JsonObject.array(name: String): JsonArray = getValue(name).jsonArray

class OwnedRelayQuicMigrationConfigTest {
    @Test
    fun `settings projection matches canonical UI preferences for all QUIC flag combinations`() {
        for (bindLowPort in listOf(false, true)) {
            for (migrateAfterHandshake in listOf(false, true)) {
                val settings =
                    AppSettingsSerializer.defaultValue
                        .toBuilder()
                        .setEnableCmdSettings(false)
                        .setQuicBindLowPort(bindLowPort)
                        .setQuicMigrateAfterHandshake(migrateAfterHandshake)
                        .build()
                assertEquals(
                    RipDpiProxyUIPreferences.fromSettings(settings).ownedRelayQuicMigrationConfig(),
                    settings.ownedRelayQuicMigrationConfig(),
                )
            }
        }
    }

    @Test
    fun `command mode ignores stored UI flags just like canonical command preferences`() {
        for (bindLowPort in listOf(false, true)) {
            for (migrateAfterHandshake in listOf(false, true)) {
                val settings =
                    AppSettingsSerializer.defaultValue
                        .toBuilder()
                        .setEnableCmdSettings(true)
                        .setCmdArgs("--port 1081")
                        .setQuicBindLowPort(bindLowPort)
                        .setQuicMigrateAfterHandshake(migrateAfterHandshake)
                        .build()
                assertEquals(
                    RipDpiProxyCmdPreferences(settings.cmdArgs).ownedRelayQuicMigrationConfig(),
                    settings.ownedRelayQuicMigrationConfig(),
                )
                assertEquals(OwnedRelayQuicMigrationConfig(), settings.ownedRelayQuicMigrationConfig())
            }
        }
    }
}
