package com.poyka.ripdpi.service.relay.resolver

import com.poyka.ripdpi.core.OwnedRelayQuicMigrationConfig
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindShadowTlsV3
import com.poyka.ripdpi.data.RelayKindTuicV5
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.relay.RelayTrustDomain
import com.poyka.ripdpi.data.relay.detectRelayChainTrustWarning
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileEdgeStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileFirefoxStable
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileSafariStable
import com.poyka.ripdpi.service.relay.config.StaticTorPluggableTransportProvider
import com.poyka.ripdpi.service.relay.config.StaticTorRuntimePathProvider
import com.poyka.ripdpi.service.relay.config.resolveChainRelayConfigSupport
import com.poyka.ripdpi.service.relay.kind.createDefaultRelayKindResolverRegistry
import com.poyka.ripdpi.service.relay.supervisor.StaticMasquePrivacyPassProvider
import com.poyka.ripdpi.service.testsupport.TestRelayCredentialStore
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestSelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.testsupport.TestVlessRealityEntryShortId
import com.poyka.ripdpi.service.testsupport.TestVlessRealityExitShortId
import com.poyka.ripdpi.service.testsupport.TestVlessRealityPublicKey
import com.poyka.ripdpi.service.testsupport.TestVlessRealityShortId
import com.poyka.ripdpi.service.testsupport.testRelayResolutionInputs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

internal class ChainRelayTrustDomainResolverTest : ChainRelayTrustDomainResolverTestSupport() {
    @Test
    fun `resolve chain relay family resolves referenced hop profiles`() =
        runTest {
            val resolver =
                resolver(
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "chain",
                                    kind = RelayKindChainRelay,
                                    chainEntryProfileId = "entry-hop",
                                    chainExitProfileId = "exit-hop",
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "entry-hop",
                                    kind = RelayKindVlessReality,
                                    server = "entry.example",
                                    serverPort = 443,
                                    serverName = "entry-sni.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityEntryShortId,
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "exit-hop",
                                    kind = RelayKindVlessReality,
                                    server = "exit.example",
                                    serverPort = 8443,
                                    serverName = "exit-sni.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityExitShortId,
                                ),
                            )
                        },
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "entry-hop",
                                    vlessUuid = "11111111-1111-1111-1111-111111111111",
                                ),
                            )
                            save(
                                RelayCredentialRecord(
                                    profileId = "exit-hop",
                                    vlessUuid = "22222222-2222-2222-2222-222222222222",
                                ),
                            )
                        },
                )

            val resolved =
                resolver.resolve(
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindChainRelay,
                            profileId = "chain",
                        ),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                )

            assertEquals("entry-hop", resolved.chainEntryProfileId)
            assertEquals("entry.example", resolved.chainEntryServer)
            assertEquals("11111111-1111-1111-1111-111111111111", resolved.chainEntryUuid)
            assertEquals("exit-hop", resolved.chainExitProfileId)
            assertEquals("exit.example", resolved.chainExitServer)
            assertEquals("22222222-2222-2222-2222-222222222222", resolved.chainExitUuid)
        }

    @Test
    fun `resolve three-hop chain carries every ordered hop over the wire as chainHops`() =
        runTest {
            val resolved = resolveThreeHopChain()
            assertThreeHopChainHops(resolved)
        }

    @Test
    fun `resolve chain relay family preserves heterogeneous referenced hop configs`() =
        runTest {
            val resolver =
                resolver(
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "chain",
                                    kind = RelayKindChainRelay,
                                    chainEntryProfileId = "entry-hop",
                                    chainExitProfileId = "masque-exit",
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "entry-hop",
                                    kind = RelayKindVlessReality,
                                    server = "entry.example",
                                    serverPort = 443,
                                    serverName = "entry-sni.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityEntryShortId,
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "masque-exit",
                                    kind = RelayKindMasque,
                                    masqueUrl = "https://masque.example/.well-known/masque/tcp/",
                                    masqueUseHttp2Fallback = true,
                                ),
                            )
                        },
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "entry-hop",
                                    vlessUuid = "11111111-1111-1111-1111-111111111111",
                                ),
                            )
                            save(
                                RelayCredentialRecord(
                                    profileId = "masque-exit",
                                    masqueAuthToken = credentialFixture("masque-exit"),
                                ),
                            )
                        },
                )

            val resolved =
                resolver.resolve(
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindChainRelay,
                            profileId = "chain",
                        ),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                )

            assertNotNull(resolved.chainEntry)
            assertNotNull(resolved.chainExit)
            assertEquals(RelayKindVlessReality, resolved.chainEntry?.kind)
            assertEquals("entry-hop", resolved.chainEntry?.profileId)
            assertEquals("11111111-1111-1111-1111-111111111111", resolved.chainEntry?.vlessUuid)
            assertEquals(RelayKindMasque, resolved.chainExit?.kind)
            assertEquals("masque-exit", resolved.chainExit?.profileId)
            assertEquals("https://masque.example/.well-known/masque/tcp/", resolved.chainExit?.masqueUrl)
            assertEquals(credentialFixture("masque-exit"), resolved.chainExit?.masqueAuthToken)
        }

    @Test
    fun `resolve chain relay config carries hop trust domains and warns on shared jurisdiction`() =
        runTest {
            val resolved =
                resolveChainRelayConfigSupport(
                    chainProfileId = "chain",
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindChainRelay,
                            profileId = "chain",
                            chainEntryProfileId = "entry-hop",
                            chainExitProfileId = "exit-hop",
                        ),
                    credentials = null,
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "entry-hop",
                                    kind = RelayKindVlessReality,
                                    jurisdiction = "RU",
                                    operatorName = "Entry Transit",
                                    server = "entry.example",
                                    serverName = "entry.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityEntryShortId,
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "exit-hop",
                                    kind = RelayKindMasque,
                                    jurisdiction = "ru",
                                    operatorName = "Exit Transit",
                                    masqueUrl = "https://masque.example/.well-known/masque/tcp/",
                                ),
                            )
                        },
                    relayCredentialStore = entryCredentialStore(),
                    fallbackTlsFingerprintProfile = TlsFingerprintProfileChromeStable,
                )

            assertEquals("RU", resolved.entry.trustDomain.jurisdiction)
            assertEquals("Entry Transit", resolved.entry.trustDomain.operatorName)
            assertEquals("ru", resolved.exit.trustDomain.jurisdiction)
            assertEquals("Exit Transit", resolved.exit.trustDomain.operatorName)
            assertEquals("RU", resolved.trustWarning?.sharedJurisdiction)
            assertEquals(null, resolved.trustWarning?.sharedOperatorName)
        }

    @Test
    fun `resolve chain relay config warns on shared operator across different jurisdictions`() =
        runTest {
            val resolved =
                resolveChainRelayConfigSupport(
                    chainProfileId = "chain",
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindChainRelay,
                            profileId = "chain",
                            chainEntryProfileId = "entry-hop",
                            chainExitProfileId = "exit-hop",
                        ),
                    credentials = null,
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "entry-hop",
                                    kind = RelayKindVlessReality,
                                    jurisdiction = "US",
                                    operatorName = "Acme Relay",
                                    server = "entry.example",
                                    serverName = "entry.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityEntryShortId,
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "exit-hop",
                                    kind = RelayKindMasque,
                                    jurisdiction = "NL",
                                    operatorName = " acme relay ",
                                    masqueUrl = "https://masque.example/.well-known/masque/tcp/",
                                ),
                            )
                        },
                    relayCredentialStore = entryCredentialStore(),
                    fallbackTlsFingerprintProfile = TlsFingerprintProfileChromeStable,
                )

            assertEquals(null, resolved.trustWarning?.sharedJurisdiction)
            assertEquals("Acme Relay", resolved.trustWarning?.sharedOperatorName)
        }

    @Test
    fun `resolve chain relay config rejects quic exit profile before native launch`() =
        runTest {
            try {
                resolveChainRelayConfigSupport(
                    chainProfileId = "chain",
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindChainRelay,
                            profileId = "chain",
                            chainEntryProfileId = "entry-hop",
                            chainExitProfileId = "quic-exit",
                        ),
                    credentials = null,
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "entry-hop",
                                    kind = RelayKindVlessReality,
                                    server = "entry.example",
                                    serverName = "entry.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityEntryShortId,
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "quic-exit",
                                    kind = RelayKindHysteria2,
                                    server = "exit.example",
                                    serverName = "exit.example",
                                ),
                            )
                        },
                    relayCredentialStore = entryCredentialStore(),
                    fallbackTlsFingerprintProfile = TlsFingerprintProfileChromeStable,
                )
                fail("Expected QUIC exit profile to be rejected")
            } catch (error: ServiceStartupRejectedException) {
                val reason = error.reason as? FailureReason.RelayConfigRejected
                assertTrue(reason != null)
                assertTrue(
                    reason?.message?.contains("chain relay exit profile kind hysteria2 is entry-only") == true,
                )
            }
        }

    @Test
    fun `resolve chain relay config rejects quic-only intermediate profiles before native launch`() =
        runTest {
            listOf(RelayKindHysteria2, RelayKindTuicV5).forEach { quicKind ->
                val error =
                    runCatching {
                        resolver(
                            relayProfileStore =
                                TestRelayProfileStore().apply {
                                    save(threeHopChainRecord())
                                    save(vlessRealityHopRecord("entry-hop", "entry.example", 443, "entry"))
                                    save(
                                        RelayProfileRecord(
                                            id = "middle-hop",
                                            kind = quicKind,
                                            server = "middle.example",
                                            serverName = "middle.example",
                                        ),
                                    )
                                    save(vlessRealityHopRecord("exit-hop", "exit.example", 443, "exit"))
                                },
                            relayCredentialStore = threeHopChainCredentialStore(),
                        ).resolve(
                            config = chainRelayConfig(),
                            inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                            expectedSelection =
                                com.poyka.ripdpi.data.runtime.state
                                    .RuntimeConfigurationSelection("native"),
                        )
                    }.exceptionOrNull()

                assertTrue(error is ServiceStartupRejectedException)
                val reason = (error as? ServiceStartupRejectedException)?.reason as? FailureReason.RelayConfigRejected
                assertNotNull(reason)
                assertTrue(reason?.message.orEmpty().contains("intermediate"))
                assertTrue(reason?.message.orEmpty().contains(quicKind))
                assertTrue(reason?.message.orEmpty().contains("entry"))
            }
        }

    @Test
    fun `resolve chain relay keeps quic-only profiles valid at the entry hop`() =
        runTest {
            listOf(RelayKindHysteria2, RelayKindTuicV5).forEach { quicKind ->
                val profileStore =
                    TestRelayProfileStore().apply {
                        save(
                            RelayProfileRecord(
                                id = "chain",
                                kind = RelayKindChainRelay,
                                chainEntryProfileId = "entry-hop",
                                chainExitProfileId = "exit-hop",
                            ),
                        )
                        save(
                            RelayProfileRecord(
                                id = "entry-hop",
                                kind = quicKind,
                                server = "entry.example",
                                serverName = "entry.example",
                            ),
                        )
                        save(vlessRealityHopRecord("exit-hop", "exit.example", 443, "exit"))
                    }
                val credentialStore =
                    TestRelayCredentialStore().apply {
                        save(
                            RelayCredentialRecord(
                                profileId = "entry-hop",
                                hysteriaPassword =
                                    credentialFixture("hysteria").takeIf { quicKind == RelayKindHysteria2 },
                                tuicUuid =
                                    "33333333-3333-3333-3333-333333333333".takeIf { quicKind == RelayKindTuicV5 },
                                tuicPassword = credentialFixture("tuic").takeIf { quicKind == RelayKindTuicV5 },
                            ),
                        )
                        save(vlessCredential("exit-hop", "22222222-2222-2222-2222-222222222222"))
                    }

                val resolved =
                    resolver(profileStore, credentialStore).resolve(
                        config = chainRelayConfig(),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                    )

                assertEquals(quicKind, resolved.chainEntry?.kind)
            }
        }

    @Test
    fun `resolve chain relay rejects h3-only masque intermediate instead of coercing it to h2`() =
        runTest {
            val error =
                runCatching {
                    resolver(
                        relayProfileStore =
                            TestRelayProfileStore().apply {
                                save(threeHopChainRecord())
                                save(vlessRealityHopRecord("entry-hop", "entry.example", 443, "entry"))
                                save(
                                    RelayProfileRecord(
                                        id = "middle-hop",
                                        kind = RelayKindMasque,
                                        masqueUrl = "https://masque.example/.well-known/masque/tcp/",
                                        masqueTcpProtocol = "http3",
                                        masqueUseHttp2Fallback = false,
                                    ),
                                )
                                save(vlessRealityHopRecord("exit-hop", "exit.example", 443, "exit"))
                            },
                        relayCredentialStore = threeHopChainCredentialStore(),
                    ).resolve(
                        config = chainRelayConfig(),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                    )
                }.exceptionOrNull()

            assertTrue(error is ServiceStartupRejectedException)
            val reason = (error as? ServiceStartupRejectedException)?.reason as? FailureReason.RelayConfigRejected
            assertTrue(reason?.message.orEmpty().contains("MASQUE"))
            assertTrue(reason?.message.orEmpty().contains("HTTP/2"))
        }

    @Test
    fun `resolve chain relay rejects h3-only masque entry before native startup`() =
        runTest {
            val error =
                runCatching {
                    resolver(
                        relayProfileStore =
                            TestRelayProfileStore().apply {
                                save(
                                    RelayProfileRecord(
                                        id = "chain",
                                        kind = RelayKindChainRelay,
                                        chainEntryProfileId = "entry-hop",
                                        chainExitProfileId = "exit-hop",
                                    ),
                                )
                                save(
                                    RelayProfileRecord(
                                        id = "entry-hop",
                                        kind = RelayKindMasque,
                                        masqueUrl = "https://masque.example/",
                                        masqueTcpProtocol = "http3",
                                        masqueUseHttp2Fallback = false,
                                    ),
                                )
                                save(vlessRealityHopRecord("exit-hop", "exit.example", 443, "exit"))
                            },
                        relayCredentialStore =
                            TestRelayCredentialStore().apply {
                                save(vlessCredential("exit-hop", "22222222-2222-2222-2222-222222222222"))
                            },
                    ).resolve(
                        config = chainRelayConfig(),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                    )
                }.exceptionOrNull()

            assertTrue(error is ServiceStartupRejectedException)
            val reason = (error as? ServiceStartupRejectedException)?.reason as? FailureReason.RelayConfigRejected
            assertTrue(reason?.message.orEmpty().contains("entry"))
            assertTrue(reason?.message.orEmpty().contains("HTTP/3 TCP"))
        }

    @Test
    fun `resolve chain relay fully resolves shadowtls intermediate profile`() =
        runTest {
            val innerRecord = vlessRealityHopRecord("shadow-inner", "inner.example", 8443, "inner")
            val profileStore =
                TestRelayProfileStore().apply {
                    save(threeHopChainRecord())
                    save(vlessRealityHopRecord("entry-hop", "entry.example", 443, "entry"))
                    save(
                        RelayProfileRecord(
                            id = "middle-hop",
                            kind = RelayKindShadowTlsV3,
                            server = "shadow.example",
                            serverName = "shadow.example",
                            shadowTlsInnerProfileId = "shadow-inner",
                        ),
                    )
                    save(
                        innerRecord.copy(
                            vlessFlow = "xtls-rprx-vision-udp443",
                            vlessFingerprint = "firefox",
                            // A pasted key keeps its whitespace in the store; the resolved hop is trimmed.
                            realityPublicKey = " ${innerRecord.realityPublicKey}\n",
                            realityShortId = "${innerRecord.realityShortId} ",
                        ),
                    )
                    save(vlessRealityHopRecord("exit-hop", "exit.example", 443, "exit"))
                }
            val credentialStore =
                threeHopChainCredentialStore().apply {
                    save(
                        RelayCredentialRecord(
                            profileId = "middle-hop",
                            shadowTlsPassword = credentialFixture("shadowtls"),
                        ),
                    )
                    save(vlessCredential("shadow-inner", "55555555-5555-5555-5555-555555555555"))
                }

            val resolved =
                resolver(profileStore, credentialStore).resolve(
                    config = chainRelayConfig(),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                )

            val shadowHop = resolved.chainHops[1]
            assertEquals(RelayKindShadowTlsV3, shadowHop.kind)
            assertEquals("middle-hop", shadowHop.profileId)
            assertEquals("shadow-inner", shadowHop.shadowTlsInnerProfileId)
            assertEquals(credentialFixture("shadowtls"), shadowHop.shadowTlsPassword)
            assertNotNull(shadowHop.shadowTlsInner)
            assertEquals("shadow-inner", shadowHop.shadowTlsInner?.profileId)
            assertEquals("inner.example", shadowHop.shadowTlsInner?.server)
            assertEquals("xtls-rprx-vision-udp443", shadowHop.shadowTlsInner?.vlessFlow)
            assertEquals(innerRecord.realityPublicKey, shadowHop.shadowTlsInner?.realityPublicKey)
            assertEquals(innerRecord.realityShortId, shadowHop.shadowTlsInner?.realityShortId)
            assertEquals("55555555-5555-5555-5555-555555555555", shadowHop.shadowTlsInner?.vlessUuid)
            assertEquals(TlsFingerprintProfileFirefoxStable, shadowHop.shadowTlsInner?.tlsFingerprintProfile)
        }

    @Test
    fun `resolve chain relay preserves explicit fingerprints and uses selected fallback per hop`() =
        runTest {
            val profileStore =
                TestRelayProfileStore().apply {
                    save(threeHopChainRecord())
                    save(
                        vlessRealityHopRecord("entry-hop", "entry.example", 443, "entry").copy(
                            vlessFingerprint = "firefox",
                        ),
                    )
                    save(vlessRealityHopRecord("middle-hop", "middle.example", 8443, "middle"))
                    save(
                        vlessRealityHopRecord("exit-hop", "exit.example", 9443, "exit").copy(
                            vlessFingerprint = "safari",
                        ),
                    )
                }

            val resolved =
                resolver(
                    relayProfileStore = profileStore,
                    relayCredentialStore = threeHopChainCredentialStore(),
                ).resolve(
                    config = chainRelayConfig(),
                    inputs =
                        testRelayResolutionInputs(
                            quic = OwnedRelayQuicMigrationConfig(),
                            tlsProfile = TlsFingerprintProfileEdgeStable,
                        ),
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                )

            assertEquals(
                listOf(
                    TlsFingerprintProfileFirefoxStable,
                    TlsFingerprintProfileEdgeStable,
                    TlsFingerprintProfileSafariStable,
                ),
                resolved.chainHops.map { it.tlsFingerprintProfile },
            )
        }

    @Test
    fun `resolve chain relay rejects unknown stored hop fingerprint with typed error`() =
        runTest {
            val profileStore =
                TestRelayProfileStore().apply {
                    save(threeHopChainRecord())
                    save(
                        vlessRealityHopRecord("entry-hop", "entry.example", 443, "entry").copy(
                            vlessFingerprint = "unsupported-browser",
                        ),
                    )
                    save(vlessRealityHopRecord("middle-hop", "middle.example", 8443, "middle"))
                    save(vlessRealityHopRecord("exit-hop", "exit.example", 9443, "exit"))
                }

            val error =
                runCatching {
                    resolver(profileStore, threeHopChainCredentialStore()).resolve(
                        config = chainRelayConfig(),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                    )
                }.exceptionOrNull()

            assertTrue(error is ServiceStartupRejectedException)
            assertTrue((error as? ServiceStartupRejectedException)?.reason is FailureReason.RelayConfigRejected)
        }
}

internal abstract class ChainRelayTrustDomainResolverTestSupport {
    @Test
    fun `detect chain trust warning scans every hop pair across an N-hop chain`() {
        val warning =
            detectRelayChainTrustWarning(
                listOf(
                    RelayTrustDomain(jurisdiction = "US", operatorName = "Acme Entry"),
                    RelayTrustDomain(jurisdiction = "NL", operatorName = "Transit Co"),
                    RelayTrustDomain(jurisdiction = "us", operatorName = "Final Exit"),
                ),
            )
        assertNotNull(warning)
        assertEquals("US", warning?.sharedJurisdiction)
        assertEquals(null, warning?.sharedOperatorName)
        assertEquals(3, warning?.cumulativeLatencyHops)
    }

    protected suspend fun entryCredentialStore(): TestRelayCredentialStore =
        TestRelayCredentialStore().apply {
            save(
                RelayCredentialRecord(
                    profileId = "entry-hop",
                    vlessUuid = "11111111-1111-1111-1111-111111111111",
                ),
            )
        }

    protected fun credentialFixture(label: String): String = "relay-test-credential-$label"

    protected suspend fun resolveThreeHopChain(): ResolvedRipDpiRelayConfig =
        threeHopChainResolver().resolve(
            config = chainRelayConfig(),
            inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
            expectedSelection =
                com.poyka.ripdpi.data.runtime.state
                    .RuntimeConfigurationSelection("native"),
        )

    protected suspend fun threeHopChainResolver(): DefaultUpstreamRelayRuntimeConfigResolver =
        resolver(
            relayProfileStore = threeHopChainProfileStore(),
            relayCredentialStore = threeHopChainCredentialStore(),
        )

    protected suspend fun threeHopChainProfileStore(): TestRelayProfileStore =
        TestRelayProfileStore().apply {
            save(threeHopChainRecord())
            save(vlessRealityHopRecord(id = "entry-hop", server = "entry.example", port = 443, sni = "entry-sni"))
            save(vlessRealityHopRecord(id = "middle-hop", server = "middle.example", port = 8443, sni = "middle-sni"))
            save(vlessRealityHopRecord(id = "exit-hop", server = "exit.example", port = 9443, sni = "exit-sni"))
        }

    protected fun threeHopChainRecord(): RelayProfileRecord =
        RelayProfileRecord(
            id = "chain",
            kind = RelayKindChainRelay,
            chainEntryProfileId = "entry-hop",
            chainMiddleProfileIds = listOf("middle-hop"),
            chainExitProfileId = "exit-hop",
        )

    protected fun vlessRealityHopRecord(
        id: String,
        server: String,
        port: Int,
        sni: String,
    ): RelayProfileRecord =
        RelayProfileRecord(
            id = id,
            kind = RelayKindVlessReality,
            server = server,
            serverPort = port,
            serverName = "$sni.example",
            realityPublicKey = TestVlessRealityPublicKey,
            realityShortId = TestVlessRealityShortId,
        )

    protected suspend fun threeHopChainCredentialStore(): TestRelayCredentialStore =
        TestRelayCredentialStore().apply {
            save(vlessCredential(profileId = "entry-hop", uuid = "11111111-1111-1111-1111-111111111111"))
            save(vlessCredential(profileId = "middle-hop", uuid = "44444444-4444-4444-4444-444444444444"))
            save(vlessCredential(profileId = "exit-hop", uuid = "22222222-2222-2222-2222-222222222222"))
        }

    protected fun vlessCredential(
        profileId: String,
        uuid: String,
    ): RelayCredentialRecord =
        RelayCredentialRecord(
            profileId = profileId,
            vlessUuid = uuid,
        )

    protected fun chainRelayConfig(): RipDpiRelayConfig =
        RipDpiRelayConfig(
            enabled = true,
            kind = RelayKindChainRelay,
            profileId = "chain",
        )

    protected fun assertThreeHopChainHops(resolved: ResolvedRipDpiRelayConfig) {
        assertEquals(3, resolved.chainHops.size)
        assertEquals("entry-hop", resolved.chainHops[0].profileId)
        assertEquals("middle-hop", resolved.chainHops[1].profileId)
        assertEquals("middle.example", resolved.chainHops[1].server)
        assertEquals("44444444-4444-4444-4444-444444444444", resolved.chainHops[1].vlessUuid)
        assertEquals("exit-hop", resolved.chainHops[2].profileId)
        assertEquals("entry-hop", resolved.chainEntryProfileId)
        assertEquals("entry.example", resolved.chainEntryServer)
        assertEquals("exit-hop", resolved.chainExitProfileId)
        assertEquals("exit.example", resolved.chainExitServer)
    }

    protected fun resolver(
        relayProfileStore: TestRelayProfileStore,
        relayCredentialStore: TestRelayCredentialStore,
    ): DefaultUpstreamRelayRuntimeConfigResolver =
        DefaultUpstreamRelayRuntimeConfigResolver(
            relayProfileStore = relayProfileStore,
            selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
            relayCredentialStore = relayCredentialStore,
            relayKindResolverRegistry =
                createDefaultRelayKindResolverRegistry(
                    relayProfileStore = relayProfileStore,
                    relayCredentialStore = relayCredentialStore,
                    masquePrivacyPassProvider = StaticMasquePrivacyPassProvider(),
                ),
            torRuntimePathProvider = StaticTorRuntimePathProvider(),
            torPluggableTransportProvider = StaticTorPluggableTransportProvider(),
        )
}
