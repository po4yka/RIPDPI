package com.poyka.ripdpi.core.detection.checker.stun

import com.poyka.ripdpi.core.detection.CallTransportPath
import com.poyka.ripdpi.core.detection.CallTransportStunScope
import com.poyka.ripdpi.core.detection.CallTransportStunServer
import com.poyka.ripdpi.core.detection.CheckExecutionStatus
import com.poyka.ripdpi.core.detection.EvidenceConfidence
import com.poyka.ripdpi.core.detection.EvidenceSource
import com.poyka.ripdpi.core.detection.probe.ProxyEndpoint
import com.poyka.ripdpi.core.detection.probe.ProxyType
import com.poyka.ripdpi.core.detection.verdict.IpConsensusBuilder
import com.poyka.ripdpi.core.detection.verdict.IpConsensusChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class CallTransportLeakCheckerTest {
    @Test
    fun noCallsWhenDisabled() =
        runTest {
            val stunClient = RecordingCallTransportStunClient()
            val mtProtoProber = RecordingCallTransportMtProtoProber()

            val result =
                CallTransportLeakChecker.check(
                    enabled = false,
                    stunClient = stunClient,
                    mtProtoProber = mtProtoProber,
                    proxyEndpoint = socks5Proxy,
                    socks5StunClient = Socks5StunClient { error("SOCKS5 STUN should not run") },
                    socks5MtProtoProber = MtProtoProber { error("SOCKS5 MTProto should not run") },
                )

            assertFalse(result.category.detected)
            assertEquals(CheckExecutionStatus.SKIPPED, result.category.executionStatus)
            assertEquals(emptyList<CallTransportStunRequest>(), stunClient.requests)
            assertEquals(emptyList<CallTransportPath>(), mtProtoProber.paths)
        }

    @Test
    fun differentVpnAndUnderlyingExitsAreNotProofOfALeak() =
        runTest {
            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient =
                        PathAwareRecordingCallTransportStunClient(
                            mapOf(
                                CallTransportPath.VPN to "1.2.3.4",
                                CallTransportPath.UNDERLYING to "5.6.7.8",
                            ),
                        ),
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                )

            assertFalse(result.category.detected)
            assertFalse(result.category.evidence.any { it.detected })
            assertEquals(CheckExecutionStatus.INCONCLUSIVE, result.category.executionStatus)
            val consensus = IpConsensusBuilder.build(IpConsensusBuilder.observationsFrom(result))
            assertTrue(consensus.channelConflicts.isEmpty())
            assertEquals(listOf("1.2.3.4"), consensus.observedIps[IpConsensusChannel.CALL_TRANSPORT_VPN])
            assertEquals(listOf("5.6.7.8"), consensus.observedIps[IpConsensusChannel.CALL_TRANSPORT_UNDERLYING])
        }

    @Test
    fun noLeakFindingWhenBothPathsReturnSameReflexiveAddress() =
        runTest {
            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient =
                        PathAwareRecordingCallTransportStunClient(
                            mapOf(
                                CallTransportPath.VPN to "1.2.3.4",
                                CallTransportPath.UNDERLYING to "1.2.3.4",
                            ),
                        ),
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                )

            assertFalse(result.category.detected)
            assertFalse(result.category.findings.any { it.detected })
        }

    @Test
    fun mtprotoReachabilityRecordedAsMediumConfidence() =
        runTest {
            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient = RecordingCallTransportStunClient(),
                    mtProtoProber = RecordingCallTransportMtProtoProber(reachable = true),
                )

            assertTrue(result.mtProtoReachable)
            assertTrue(
                result.category.findings.any { finding ->
                    finding.description.contains("MTProto") &&
                        finding.confidence == EvidenceConfidence.MEDIUM &&
                        finding.source == EvidenceSource.CALL_TRANSPORT
                },
            )
        }

    @Test
    fun pathBlindStunClientOnlyProbesAppDefaultPath() =
        runTest {
            val stunClient =
                RecordingCallTransportStunClient(
                    mapOf(
                        CallTransportPath.APP_DEFAULT to "1.2.3.4",
                        CallTransportPath.UNDERLYING to "5.6.7.8",
                    ),
                )

            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient = stunClient,
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                    servers = listOf(testStunServer),
                )

            assertEquals(
                listOf(CallTransportStunRequest(CallTransportPath.APP_DEFAULT, testStunServer)),
                stunClient.requests,
            )
            assertFalse(result.category.detected)
            assertEquals(
                listOf(CallTransportPath.APP_DEFAULT),
                result.stunObservations.map { observation ->
                    observation.path
                },
            )
            assertTrue(result.category.findings.any { it.description.contains("not evaluated") })
        }

    @Test
    fun mixedExitObservationsDoNotProveSplitStun() =
        runTest {
            val stunClient =
                object : CallTransportPathAwareStunClient {
                    override val supportedPaths: Set<CallTransportPath> = CallTransportPath.entries.toSet()

                    override suspend fun reflexiveAddress(
                        path: CallTransportPath,
                        server: CallTransportStunServer,
                    ): String? =
                        when {
                            path == CallTransportPath.UNDERLYING -> "1.2.3.4"
                            server == testStunServer -> "1.2.3.4"
                            else -> "1.2.3.5"
                        }
                }

            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient = stunClient,
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                    servers = listOf(testStunServer, otherStunServer),
                )

            assertFalse(result.category.detected)
            assertTrue(result.category.findings.any { it.description.contains("not evaluated") })
            assertEquals(CheckExecutionStatus.INCONCLUSIVE, result.category.executionStatus)
        }

    @Test
    fun stunCancellationIsRethrown() =
        runTest {
            try {
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient =
                        CallTransportStunClient { _, _ ->
                            throw CancellationException("stun cancelled")
                        },
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                    servers = listOf(testStunServer),
                )
                fail("Expected STUN cancellation to be rethrown")
            } catch (cancellation: CancellationException) {
                assertEquals("stun cancelled", cancellation.message)
            }
        }

    @Test
    fun mtprotoCancellationIsRethrown() =
        runTest {
            try {
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient = RecordingCallTransportStunClient(),
                    mtProtoProber =
                        CallTransportMtProtoProber {
                            throw CancellationException("mtproto cancelled")
                        },
                    servers = listOf(testStunServer),
                )
                fail("Expected MTProto cancellation to be rethrown")
            } catch (cancellation: CancellationException) {
                assertEquals("mtproto cancelled", cancellation.message)
            }
        }

    @Test
    fun socks5UdpAssociateUsedWhenLocalProxyDetected() =
        runTest {
            val calls = mutableListOf<ProxyEndpoint>()
            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient = RecordingCallTransportStunClient(),
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                    proxyEndpoint = socks5Proxy,
                    socks5StunClient =
                        Socks5StunClient { endpoint ->
                            calls += endpoint
                            "9.9.9.9"
                        },
                    socks5MtProtoProber = MtProtoProber { false },
                )

            assertEquals(listOf(socks5Proxy), calls)
            assertEquals(listOf("9.9.9.9"), result.proxyStunReflexiveAddresses)
        }

    @Test
    fun stunReflexiveAddressAddedToIpConsensusChannel() =
        runTest {
            val callTransport =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient =
                        RecordingCallTransportStunClient(
                            mapOf(CallTransportPath.APP_DEFAULT to "1.2.3.4"),
                        ),
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                )

            val result =
                IpConsensusBuilder.build(
                    observations = IpConsensusBuilder.observationsFrom(callTransport),
                )

            assertEquals(
                listOf("1.2.3.4"),
                result.observedIps[IpConsensusChannel.CALL_TRANSPORT],
            )
        }

    @Test
    fun explicitlyUnsupportedClientsDoNotProduceObservations() =
        runTest {
            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient =
                        object : CallTransportPathAwareStunClient {
                            override val supportedPaths = emptySet<CallTransportPath>()

                            override suspend fun reflexiveAddress(
                                path: CallTransportPath,
                                server: CallTransportStunServer,
                            ): String = throw CancellationException("Unsupported STUN path must not run")
                        },
                    mtProtoProber =
                        object : CallTransportPathAwareMtProtoProber {
                            override val supportedPaths = emptySet<CallTransportPath>()

                            override suspend fun canReach(path: CallTransportPath): Boolean =
                                throw CancellationException("Unsupported MTProto path must not run")
                        },
                    servers = listOf(testStunServer),
                )

            assertTrue(result.stunObservations.isEmpty())
            assertEquals(CheckExecutionStatus.SKIPPED, result.category.executionStatus)
            assertFalse(result.mtProtoReachable)
            assertTrue(result.category.findings.any { it.description.contains("not evaluated") })
        }

    @Test
    fun equivalentIpv6AddressesAreNormalizedWithoutDns() =
        runTest {
            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient =
                        PathAwareRecordingCallTransportStunClient(
                            mapOf(
                                CallTransportPath.VPN to "2001:db8::1",
                                CallTransportPath.UNDERLYING to "2001:db8:0:0:0:0:0:1",
                            ),
                        ),
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                    servers = listOf(testStunServer),
                )

            assertFalse(result.category.detected)
            assertEquals(setOf("2001:db8:0:0:0:0:0:1"), result.stunObservations.map { it.reflexiveAddress }.toSet())
        }

    @Test
    fun missingBindingResponsesRemainUnavailable() =
        runTest {
            val result =
                CallTransportLeakChecker.check(
                    enabled = true,
                    stunClient = RecordingCallTransportStunClient(),
                    mtProtoProber = RecordingCallTransportMtProtoProber(),
                    servers = listOf(testStunServer),
                )

            assertFalse(result.category.detected)
            assertEquals(CheckExecutionStatus.INCONCLUSIVE, result.category.executionStatus)
        }

    private open class RecordingCallTransportStunClient(
        private val addresses: Map<CallTransportPath, String?> = emptyMap(),
    ) : CallTransportStunClient {
        val requests = CopyOnWriteArrayList<CallTransportStunRequest>()

        override suspend fun reflexiveAddress(
            path: CallTransportPath,
            server: CallTransportStunServer,
        ): String? {
            requests += CallTransportStunRequest(path, server)
            return addresses[path]
        }
    }

    private class PathAwareRecordingCallTransportStunClient(
        addresses: Map<CallTransportPath, String?> = emptyMap(),
        override val supportedPaths: Set<CallTransportPath> = CallTransportPath.entries.toSet(),
    ) : RecordingCallTransportStunClient(addresses),
        CallTransportPathAwareStunClient

    private class RecordingCallTransportMtProtoProber(
        private val reachable: Boolean = false,
    ) : CallTransportMtProtoProber {
        val paths = CopyOnWriteArrayList<CallTransportPath>()

        override suspend fun canReach(path: CallTransportPath): Boolean {
            paths += path
            return reachable
        }
    }

    private companion object {
        val socks5Proxy = ProxyEndpoint("127.0.0.1", 1080, ProxyType.SOCKS5)
        val testStunServer = CallTransportStunServer("stun.example.test", 19_302, CallTransportStunScope.RU)
        val otherStunServer = CallTransportStunServer("stun2.example.test", 3_478, CallTransportStunScope.GLOBAL)
    }
}

private data class CallTransportStunRequest(
    val path: CallTransportPath,
    val server: CallTransportStunServer,
)
