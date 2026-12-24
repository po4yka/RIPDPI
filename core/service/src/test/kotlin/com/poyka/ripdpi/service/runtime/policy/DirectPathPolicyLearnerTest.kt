package com.poyka.ripdpi.service.runtime.policy

import com.poyka.ripdpi.data.DirectPathLearningEvent
import com.poyka.ripdpi.data.DirectPathLearningSignal
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpoch
import com.poyka.ripdpi.data.network.DirectModeNoDirectSolutionCooldownMs
import com.poyka.ripdpi.data.network.DirectModeOutcome
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.data.network.PreferredStack
import com.poyka.ripdpi.data.network.QuicMode
import com.poyka.ripdpi.data.network.TcpFamily
import com.poyka.ripdpi.data.runtime.evidence.effectiveTransportPolicyEnvelope
import com.poyka.ripdpi.service.policy.DirectPathLearningOrigin
import com.poyka.ripdpi.service.routing.attribution.FlowAppAttributionStore
import com.poyka.ripdpi.service.routing.attribution.FlowAttribution
import com.poyka.ripdpi.service.routing.attribution.InvalidUid
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestServerCapabilityStore
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * In-memory [FlowAppAttributionStore] double. Tests seed it by the same
 * opaque app scope carried by each learning signal.
 */
private class FakeFlowAppAttributionStore : FlowAppAttributionStore {
    private val map = mutableMapOf<String, FlowAttribution.Attributed>()

    fun seed(
        appScope: String,
        packageName: String,
        versionCode: Long,
    ) {
        map[appScope] = FlowAttribution.Attributed(packageName, versionCode)
    }

    override fun noteFlow(
        protocol: Int,
        localIp: String,
        localPort: Int,
        remoteIp: String,
        remotePort: Int,
    ) = Unit

    override fun resolveFlowUidOnly(
        protocol: Int,
        localIp: String,
        localPort: Int,
        remoteIp: String,
        remotePort: Int,
    ): Int = InvalidUid

    override fun lookup(appScope: String): FlowAttribution.Attributed? = map[appScope]

    override fun invalidateOnAppUpdate(
        packageName: String,
        newVersionCode: Long,
    ) {
        map.entries.removeIf { (_, attribution) ->
            attribution.packageName == packageName && attribution.versionCode != newVersionCode
        }
    }

    override fun clear() = map.clear()
}

class DirectPathPolicyLearnerTest {
    @Test
    fun `late proxy evidence does not update the replacement network`() =
        runTest {
            val wifi = sampleFingerprint()
            val cellular = wifi.copy(transport = "cellular")
            val provider = TestNetworkFingerprintProvider(cellular)
            val store = TestServerCapabilityStore()
            val learner = DirectPathPolicyLearner(provider, store, FakeFlowAppAttributionStore())
            learner.consumeSignal(
                "example.org:443",
                "deadbeef",
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                100L,
                origin = DirectPathLearningOrigin(run = Any()) { false },
            )
            assertTrue(store.directPathCapabilitiesForFingerprint(wifi.scopeKey()).isEmpty())
            assertTrue(store.directPathCapabilitiesForFingerprint(cellular.scopeKey()).isEmpty())

            learner.consumeSignal("example.org:443", "deadbeef", DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK, 200L)
            assertEquals(1, store.directPathCapabilitiesForFingerprint(cellular.scopeKey()).size)
        }

    @Test
    fun `a scoped app does not inherit another app's cached no fallback reason`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val flowStore = FakeFlowAppAttributionStore()
            flowStore.seed("scope-a", "com.app.a", 1L)
            flowStore.seed("scope-b", "com.app.b", 1L)
            val learner = DirectPathPolicyLearner(TestNetworkFingerprintProvider(fingerprint), store, flowStore)
            learner.consumeSignal(
                "same.example:443",
                "same-ip",
                DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED,
                100L,
                appScope = "scope-a",
            )
            learner.consumeSignal(
                "same.example:443",
                "same-ip",
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                200L,
                appScope = "scope-b",
            )

            val record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            assertEquals(200L, record.updatedAt)
            assertEquals(QuicMode.SOFT_DISABLE, record.effectiveTransportPolicyEnvelope().policy.quicMode)
        }

    @Test
    fun `authority coalescing preserves each app's no fallback evidence`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val flowStore = FakeFlowAppAttributionStore()
            flowStore.seed("scope-a", "com.app.a", 1L)
            flowStore.seed("scope-b", "com.app.b", 1L)
            val learner =
                DirectPathPolicyLearner(
                    TestNetworkFingerprintProvider(fingerprint),
                    store,
                    flowStore,
                )
            learner.consume(
                NativeRuntimeSnapshot(
                    source = "proxy",
                    directPathLearningSignals =
                        listOf(
                            DirectPathLearningSignal(
                                "same.example:443",
                                "same-ip",
                                DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED,
                                capturedAt = 100L,
                                appScope = "scope-a",
                            ),
                            DirectPathLearningSignal(
                                "same.example:443",
                                "same-ip",
                                DirectPathLearningEvent.QUIC_SUCCESS,
                                capturedAt = 200L,
                                appScope = "scope-b",
                            ),
                        ),
                ),
            )
            learner.consumeSignal(
                "another.example:443",
                "other-ip",
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                300L,
                appScope = "scope-a",
            )

            assertNull(
                store
                    .directPathCapabilitiesForFingerprint(fingerprint.scopeKey())
                    .firstOrNull { it.authority == "another.example:443" },
            )
        }

    @Test
    fun `missing app scope never borrows destination attribution`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val flowStore = FakeFlowAppAttributionStore()
            flowStore.seed("deadbeef", "com.app.a", 1L)
            val learner = DirectPathPolicyLearner(TestNetworkFingerprintProvider(fingerprint), store, flowStore)
            learner.consumeSignal(
                "first.example:443",
                "deadbeef",
                DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED,
                100L,
            )
            learner.consumeSignal(
                "second.example:443",
                "other-ip",
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                200L,
                appScope = "deadbeef",
            )

            val record =
                store
                    .directPathCapabilitiesForFingerprint(fingerprint.scopeKey())
                    .single { it.authority == "second.example:443" }
            assertEquals(QuicMode.SOFT_DISABLE, record.effectiveTransportPolicyEnvelope().policy.quicMode)
        }

    @Test
    fun `quic blocked tcp ok persists soft disable and duplicate poll does not rewrite`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                )
            val firstSnapshot =
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    directPathLearningSignals =
                        listOf(
                            DirectPathLearningSignal(
                                authority = "Example.org:443",
                                ipSetDigest = "deadbeef",
                                event = DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                                capturedAt = 100L,
                            ),
                        ),
                )

            learner.consume(firstSnapshot)
            learner.consume(firstSnapshot.copy(directPathLearningSignals = firstSnapshot.directPathLearningSignals))

            val record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            val envelope = record.effectiveTransportPolicyEnvelope()

            assertEquals(100L, record.updatedAt)
            assertEquals("example.org:443", record.authority)
            assertEquals("deadbeef", envelope.ipSetDigest)
            assertEquals(QuicMode.SOFT_DISABLE, envelope.policy.quicMode)
            assertEquals(PreferredStack.H2, envelope.policy.preferredStack)
            assertEquals(TcpFamily.NONE, envelope.policy.tcpFamily)
            assertEquals(DirectModeOutcome.TRANSPARENT_OK, envelope.policy.outcome)
            assertEquals(DirectTransportClass.QUIC_BLOCK_SUSPECT, envelope.transportClass)
            assertEquals(DirectModeReasonCode.QUIC_BLOCKED, envelope.reasonCode)
            assertNull(envelope.cooldownUntil)
        }

    @Test
    fun `no tcp fallback blocks soft disable relearning until quic success`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                )
            val tupleAuthority = "example.org:443"
            val ipSetDigest = "deadbeef"

            learner.consumeSignal(tupleAuthority, ipSetDigest, DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED, 100L)
            learner.consumeSignal(
                tupleAuthority,
                ipSetDigest,
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                200L,
                appScope = "scope-of-a-shared-uid",
            )

            var record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            var envelope = record.effectiveTransportPolicyEnvelope()
            assertEquals(100L, record.updatedAt)
            assertEquals(QuicMode.ALLOW, envelope.policy.quicMode)
            assertEquals(DirectModeReasonCode.NO_TCP_FALLBACK, envelope.reasonCode)

            learner.consumeSignal(tupleAuthority, ipSetDigest, DirectPathLearningEvent.QUIC_SUCCESS, 300L)
            learner.consumeSignal(tupleAuthority, ipSetDigest, DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK, 400L)

            record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            envelope = record.effectiveTransportPolicyEnvelope()
            assertEquals(400L, record.updatedAt)
            assertEquals(QuicMode.SOFT_DISABLE, envelope.policy.quicMode)
            assertEquals(DirectModeReasonCode.QUIC_BLOCKED, envelope.reasonCode)
        }

    @Test
    fun `all ips failed requires revalidation before persisting no direct solution`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                    clock = TestServiceClock(),
                )
            val authority = "example.org:443"
            val digest = "feedface"

            learner.consume(
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    directPathLearningSignals =
                        listOf(
                            DirectPathLearningSignal(
                                authority = authority,
                                ipSetDigest = digest,
                                event = DirectPathLearningEvent.TCP_POST_CLIENT_HELLO_FAILURE_TCP_OK,
                                strategyFamily = "tlsrec_disorder",
                                capturedAt = 100L,
                            ),
                        ),
                ),
            )
            learner.consume(
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    directPathLearningSignals =
                        listOf(
                            DirectPathLearningSignal(
                                authority = authority,
                                ipSetDigest = digest,
                                event = DirectPathLearningEvent.ALL_IPS_FAILED,
                                capturedAt = 200L,
                            ),
                        ),
                ),
            )

            val record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            val envelope = record.effectiveTransportPolicyEnvelope()

            assertEquals(100L, record.updatedAt)
            assertEquals(DirectModeOutcome.TRANSPARENT_OK, envelope.policy.outcome)
            assertEquals(DirectTransportClass.SNI_TLS_SUSPECT, envelope.transportClass)
            assertEquals(DirectModeReasonCode.TCP_POST_CLIENT_HELLO_FAILURE, envelope.reasonCode)
            assertNull(envelope.cooldownUntil)
        }

    @Test
    fun `verified all ips failed sets cooldown and later quic success clears negative verdict`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                    clock = TestServiceClock(),
                )
            val authority = "example.org:443"
            val digest = "feedface"

            learner.consumeSignal(
                authority,
                digest,
                DirectPathLearningEvent.TCP_POST_CLIENT_HELLO_FAILURE_TCP_OK,
                100L,
                strategyFamily = "tlsrec_disorder",
            )
            learner.consumeSignal(authority, digest, DirectPathLearningEvent.ALL_IPS_FAILED, 200L)
            learner.consumeSignal(authority, digest, DirectPathLearningEvent.ALL_IPS_FAILED, 250L)

            var record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            var envelope = record.effectiveTransportPolicyEnvelope()
            assertEquals(QuicMode.HARD_DISABLE, envelope.policy.quicMode)
            assertEquals(TcpFamily.REC_PRE_SNI, envelope.policy.tcpFamily)
            assertEquals(DirectModeOutcome.NO_DIRECT_SOLUTION, envelope.policy.outcome)
            assertEquals(DirectTransportClass.IP_BLOCK_SUSPECT, envelope.transportClass)
            assertEquals(DirectModeReasonCode.IP_BLOCKED, envelope.reasonCode)
            assertEquals(250L + DirectModeNoDirectSolutionCooldownMs, envelope.cooldownUntil)

            learner.consumeSignal(authority, digest, DirectPathLearningEvent.QUIC_SUCCESS, 300L)

            record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            envelope = record.effectiveTransportPolicyEnvelope()
            assertEquals(300L, record.updatedAt)
            assertEquals(QuicMode.ALLOW, envelope.policy.quicMode)
            assertEquals(PreferredStack.H3, envelope.policy.preferredStack)
            assertEquals(TcpFamily.NONE, envelope.policy.tcpFamily)
            assertEquals(DirectModeOutcome.TRANSPARENT_OK, envelope.policy.outcome)
            assertNull(envelope.transportClass)
            assertNull(envelope.reasonCode)
            assertNull(envelope.cooldownUntil)
        }

    @Test
    fun `no tcp fallback memory skips soft disable for the same app on a different host`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val flowStore = FakeFlowAppAttributionStore()
            // App P keeps the same opaque scope on both hosts.
            flowStore.seed("scope-p", "com.app.p", 1L)
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = flowStore,
                )

            // App P never falls back to TCP on host A — remember it per app family.
            learner.consumeSignal(
                "host-a.example:443",
                "aaaa",
                DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED,
                100L,
                appScope = "scope-p",
            )
            // The same app hits a DIFFERENT host: the per-host record for B is empty,
            // but the per-app memory must still suppress soft-disable.
            learner.consumeSignal(
                "host-b.example:443",
                "bbbb",
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                200L,
                appScope = "scope-p",
            )

            val records = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey())
            assertNull(records.firstOrNull { it.authority == "host-b.example:443" })
        }

    @Test
    fun `app version change reverts the no tcp fallback memory`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val flowStore = FakeFlowAppAttributionStore()
            flowStore.seed("scope-p", "com.app.p", 1L)
            // Host B is served by app P at a NEWER version.
            flowStore.seed("scope-updated-p", "com.app.p", 2L)
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = flowStore,
                )

            learner.consumeSignal(
                "host-a.example:443",
                "aaaa",
                DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED,
                100L,
                appScope = "scope-p",
            )
            // App P updated to v2 — the v1 mark no longer applies, so soft-disable is learned.
            learner.consumeSignal(
                "host-b.example:443",
                "bbbb",
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                200L,
                appScope = "scope-updated-p",
            )

            val record =
                store
                    .directPathCapabilitiesForFingerprint(fingerprint.scopeKey())
                    .single { it.authority == "host-b.example:443" }
            assertEquals(QuicMode.SOFT_DISABLE, record.effectiveTransportPolicyEnvelope().policy.quicMode)
        }

    @Test
    fun `no tcp fallback memory does not skip soft disable for a different app`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val flowStore = FakeFlowAppAttributionStore()
            flowStore.seed("scope-p", "com.app.p", 1L)
            // Host B is owned by a DIFFERENT app.
            flowStore.seed("scope-q", "com.app.q", 1L)
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = flowStore,
                )

            learner.consumeSignal(
                "host-a.example:443",
                "aaaa",
                DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED,
                100L,
                appScope = "scope-p",
            )
            learner.consumeSignal(
                "host-b.example:443",
                "bbbb",
                DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                200L,
                appScope = "scope-q",
            )

            val record =
                store
                    .directPathCapabilitiesForFingerprint(fingerprint.scopeKey())
                    .single { it.authority == "host-b.example:443" }
            assertEquals(QuicMode.SOFT_DISABLE, record.effectiveTransportPolicyEnvelope().policy.quicMode)
        }

    @Test
    fun `unattributed flow does not arm the per app memory`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            // Empty store: no flow is attributed — conservative default.
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                )

            learner.consumeSignal("host-a.example:443", "aaaa", DirectPathLearningEvent.NO_TCP_FALLBACK_DETECTED, 100L)
            learner.consumeSignal("host-b.example:443", "bbbb", DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK, 200L)

            val record =
                store
                    .directPathCapabilitiesForFingerprint(fingerprint.scopeKey())
                    .single { it.authority == "host-b.example:443" }
            assertEquals(QuicMode.SOFT_DISABLE, record.effectiveTransportPolicyEnvelope().policy.quicMode)
        }

    @Test
    fun `soft disable is scoped to its host tuple and leaves other hosts unaffected`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                )

            learner.consumeSignal("host-a.example:443", "aaaa", DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK, 100L)
            learner.consumeSignal("host-b.example:443", "bbbb", DirectPathLearningEvent.QUIC_SUCCESS, 200L)

            val records = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey())
            val hostA = records.single { it.authority == "host-a.example:443" }
            val hostB = records.single { it.authority == "host-b.example:443" }
            assertEquals(QuicMode.SOFT_DISABLE, hostA.effectiveTransportPolicyEnvelope().policy.quicMode)
            assertEquals(QuicMode.ALLOW, hostB.effectiveTransportPolicyEnvelope().policy.quicMode)
        }

    @Test
    fun `unknown direct path learning event is ignored and persists nothing`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                )

            learner.consume(
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    directPathLearningSignals =
                        listOf(
                            DirectPathLearningSignal(
                                authority = "example.org:443",
                                ipSetDigest = "deadbeef",
                                event = DirectPathLearningEvent("FUTURE_DIRECT_PATH_EVENT_V2"),
                                capturedAt = 100L,
                            ),
                        ),
                ),
            )

            assertTrue(store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).isEmpty())
        }

    @Test
    fun `unknown event alongside a known event leaves the known event learned`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val store = TestServerCapabilityStore()
            val learner =
                DirectPathPolicyLearner(
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = store,
                    flowAppAttributionStore = FakeFlowAppAttributionStore(),
                )

            learner.consume(
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    directPathLearningSignals =
                        listOf(
                            DirectPathLearningSignal(
                                authority = "unknown.example:443",
                                ipSetDigest = "cafef00d",
                                event = DirectPathLearningEvent("FUTURE_DIRECT_PATH_EVENT_V2"),
                                capturedAt = 100L,
                            ),
                            DirectPathLearningSignal(
                                authority = "Example.org:443",
                                ipSetDigest = "deadbeef",
                                event = DirectPathLearningEvent.QUIC_BLOCKED_TCP_OK,
                                capturedAt = 200L,
                            ),
                        ),
                ),
            )

            // The unknown event is dropped; the known event learns exactly as
            // it would have without the unknown sibling present.
            val record = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey()).single()
            val envelope = record.effectiveTransportPolicyEnvelope()
            assertEquals("example.org:443", record.authority)
            assertEquals("deadbeef", envelope.ipSetDigest)
            assertEquals(QuicMode.SOFT_DISABLE, envelope.policy.quicMode)
            assertEquals(DirectModeReasonCode.QUIC_BLOCKED, envelope.reasonCode)
        }
}

class DirectPathPolicyLearnerFreshnessTest {
    private val fingerprint = sampleFingerprint()
    private val store = TestServerCapabilityStore()
    private val clock = TestServiceClock()
    private val learner =
        DirectPathPolicyLearner(
            TestNetworkFingerprintProvider(fingerprint),
            store,
            FakeFlowAppAttributionStore(),
            clock,
        )
    private val run = Any()
    private val epoch = object : DiagnosticsNetworkEpoch {}
    private val origin = DirectPathLearningOrigin(run, epoch) { true }

    @Test
    fun `duplicate and older failures neither confirm nor renew a negative verdict`() =
        runTest {
            failBatch(100L, 100L)
            fail(99L)
            assertTrue(records().isEmpty())

            fail(101L)
            val confirmed = records().single()
            assertEquals(
                DirectModeOutcome.NO_DIRECT_SOLUTION,
                confirmed.effectiveTransportPolicyEnvelope().policy.outcome,
            )
            assertEquals(101L, confirmed.updatedAt)

            failBatch(100L, 101L, 102L, 102L)
            assertEquals(confirmed, records().single())

            fail(103L)
            val renewed = records().single()
            assertEquals(103L, renewed.updatedAt)
            assertEquals(
                103L + DirectModeNoDirectSolutionCooldownMs,
                renewed.effectiveTransportPolicyEnvelope().cooldownUntil,
            )
        }

    @Test
    fun `different failures from one telemetry batch can confirm a negative verdict`() =
        runTest {
            failBatch(101L, 100L, 101L)

            assertEquals(101L, records().single().updatedAt)
        }

    @Test
    fun `an expired first failure cannot confirm a newer one`() =
        runTest {
            fail(clock.now)
            clock.advanceBy(120_001L)
            fail(clock.now - 120_001L)
            fail(clock.now + 1L)
            fail(0L)

            fail(clock.now)
            assertTrue(records().isEmpty())

            clock.advanceBy(1)
            fail(clock.now)
            assertEquals(clock.now, records().single().updatedAt)
        }

    @Test
    fun `returning to the same fingerprint starts confirmation on the new epoch`() =
        runTest {
            fail(100L)
            val returned = DirectPathLearningOrigin(run, object : DiagnosticsNetworkEpoch {}) { true }
            fail(101L, returned)
            assertTrue(records().isEmpty())
            fail(102L, returned)
            assertEquals(102L, records().single().updatedAt)
        }

    @Test
    fun `confirmation needs a known epoch and cannot cross proxy runs`() =
        runTest {
            val unverified = DirectPathLearningOrigin(run) { true }
            fail(100L, unverified)
            fail(101L, unverified)
            assertTrue(records().isEmpty())

            fail(102L)
            val newRun = DirectPathLearningOrigin(Any(), epoch) { true }
            fail(103L, newRun)
            assertTrue(records().isEmpty())
            fail(104L, newRun)
            assertEquals(104L, records().single().updatedAt)
        }

    @Test
    fun `intervening success breaks confirmation even if a later failure wins the same batch`() =
        runTest {
            fail(100L)
            learner.consume(
                NativeRuntimeSnapshot(
                    source = "proxy",
                    directPathLearningSignals =
                        listOf(
                            DirectPathLearningSignal(
                                Authority,
                                Digest,
                                DirectPathLearningEvent.QUIC_SUCCESS,
                                capturedAt = 101L,
                            ),
                            DirectPathLearningSignal(
                                Authority,
                                Digest,
                                DirectPathLearningEvent.ALL_IPS_FAILED,
                                capturedAt = 102L,
                            ),
                        ),
                ),
                origin,
            )
            assertTrue(records().isEmpty())
            fail(103L)
            assertEquals(103L, records().single().updatedAt)
        }

    private suspend fun fail(
        capturedAt: Long,
        signalOrigin: DirectPathLearningOrigin = origin,
    ) = learner.consumeSignal(
        Authority,
        Digest,
        DirectPathLearningEvent.ALL_IPS_FAILED,
        capturedAt,
        origin = signalOrigin,
    )

    private suspend fun records() = store.directPathCapabilitiesForFingerprint(fingerprint.scopeKey())

    private suspend fun failBatch(vararg timestamps: Long) =
        learner.consume(
            NativeRuntimeSnapshot(
                source = "proxy",
                directPathLearningSignals =
                    timestamps.map {
                        DirectPathLearningSignal(
                            Authority,
                            Digest,
                            DirectPathLearningEvent.ALL_IPS_FAILED,
                            capturedAt = it,
                        )
                    },
            ),
            origin,
        )

    private companion object {
        const val Authority = "example.org:443"
        const val Digest = "feedface"
    }
}

private val TestDirectPathLearningOrigin =
    DirectPathLearningOrigin(run = Any(), networkEpoch = object : DiagnosticsNetworkEpoch {}) { true }

private suspend fun DirectPathPolicyLearner.consume(snapshot: NativeRuntimeSnapshot) =
    consume(snapshot, TestDirectPathLearningOrigin)

private suspend fun DirectPathPolicyLearner.consumeSignal(
    authority: String,
    ipSetDigest: String,
    event: DirectPathLearningEvent,
    capturedAt: Long,
    strategyFamily: String? = null,
    appScope: String? = null,
    origin: DirectPathLearningOrigin = TestDirectPathLearningOrigin,
) {
    consume(
        NativeRuntimeSnapshot(
            source = "proxy",
            state = "running",
            directPathLearningSignals =
                listOf(
                    DirectPathLearningSignal(
                        authority = authority,
                        ipSetDigest = ipSetDigest,
                        event = event,
                        capturedAt = capturedAt,
                        strategyFamily = strategyFamily,
                        appScope = appScope,
                    ),
                ),
        ),
        origin,
    )
}
