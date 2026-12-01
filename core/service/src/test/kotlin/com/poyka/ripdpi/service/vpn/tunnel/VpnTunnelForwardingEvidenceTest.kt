package com.poyka.ripdpi.service.vpn.tunnel

import com.poyka.ripdpi.core.TunForwardingEvidence
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.telemetry.evidence.RuntimeForwardingEvidence
import com.poyka.ripdpi.service.testsupport.TestAppSettingsRepository
import com.poyka.ripdpi.service.testsupport.TestProxyGroupRepository
import com.poyka.ripdpi.service.testsupport.TestTun2SocksBridge
import com.poyka.ripdpi.service.testsupport.TestTun2SocksBridgeFactory
import com.poyka.ripdpi.service.testsupport.TestVpnServiceHost
import com.poyka.ripdpi.service.testsupport.TestVpnTunnelSession
import com.poyka.ripdpi.service.testsupport.TestVpnTunnelSessionProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class VpnTunnelForwardingEvidenceTest {
    @Test
    fun stopAtFormerSplitAcquisitionBoundaryRejectsRetiringTunnelEvidence() =
        runTest {
            val leaseAcquired = CompletableDeferred<Unit>()
            val releaseLeaseAcquisition = CompletableDeferred<Unit>()
            val nativeStopStarted = CompletableDeferred<Unit>()
            val releaseNativeStop = CompletableDeferred<Unit>()
            val bridge =
                TestTun2SocksBridge().apply {
                    beforeStop = {
                        nativeStopStarted.complete(Unit)
                        releaseNativeStop.await()
                    }
                }
            val runtime =
                startedRuntime(
                    bridge = bridge,
                    afterForwardingLeaseAcquired = {
                        leaseAcquired.complete(Unit)
                        releaseLeaseAcquisition.await()
                    },
                )

            val poll = async { runtime.pollTelemetryAndForwardingEvidence() }
            leaseAcquired.await()
            val stopping = async { runtime.stop() }
            nativeStopStarted.await()
            releaseLeaseAcquisition.complete(Unit)

            val stale = poll.await()
            assertSame(RuntimeForwardingEvidence.Unavailable, stale.forwardingEvidence)
            assertSame(com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome.NoData, stale.telemetry)
            assertEquals(null, stale.tunnelGeneration)
            releaseNativeStop.complete(Unit)
            stopping.await()
        }

    @Test
    fun combinedPollRejectsEvidenceWhenForwardingIsRetainedFailClosedMidPoll() =
        runTest {
            val evidencePollStarted = CompletableDeferred<Unit>()
            val releaseEvidencePoll = CompletableDeferred<Unit>()
            val bridge =
                TestTun2SocksBridge().apply {
                    beforeForwardingEvidence = {
                        evidencePollStarted.complete(Unit)
                        releaseEvidencePoll.await()
                    }
                }
            val runtime = startedRuntime(bridge)

            val poll = async { runtime.pollTelemetryAndForwardingEvidence() }
            evidencePollStarted.await()
            assertTrue(runtime.retainFailClosedBarrier())
            releaseEvidencePoll.complete(Unit)

            assertSame(RuntimeForwardingEvidence.Unavailable, poll.await().forwardingEvidence)
            runtime.stop()
        }

    @Test
    fun combinedPollPropagatesTunnelTelemetryCancellation() =
        runTest {
            val bridge = TestTun2SocksBridge().apply { telemetryFailure = CancellationException("cancel poll") }
            val runtime = startedRuntime(bridge)

            val failure = runCatching { runtime.pollTelemetryAndForwardingEvidence() }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            runtime.stop()
        }

    @Test
    fun forwardingEvidencePollIsAvailableAndFailureSafeWhileRunning() =
        runTest {
            val bridge =
                TestTun2SocksBridge().apply {
                    forwardingEvidence = TunForwardingEvidence(tunReadBytes = 22, tunWriteBytes = 11)
                }
            val runtime =
                VpnTunnelRuntime(
                    vpnHost = TestVpnServiceHost(backgroundScope),
                    appSettingsRepository = TestAppSettingsRepository(),
                    proxyGroupRepository = TestProxyGroupRepository(),
                    tun2SocksBridgeFactory = TestTun2SocksBridgeFactory(bridge),
                    vpnTunnelSessionProvider = TestVpnTunnelSessionProvider(session = TestVpnTunnelSession()),
                )
            runtime.start(
                activeDns = AppSettingsSerializer.defaultValue.activeDnsSettings(),
                overrideReason = null,
                logContext = null,
                localProxyEndpoint =
                    LocalProxyEndpoint(
                        host = "127.0.0.1",
                        port = 18_080,
                    ),
                configurationInput = runtime.captureConfigurationInput(),
            )

            val combinedPoll = runtime.pollTelemetryAndForwardingEvidence()
            assertTrue(combinedPoll.telemetry is RuntimeTelemetryOutcome.Snapshot)
            val available = combinedPoll.forwardingEvidence as RuntimeForwardingEvidence.Available
            assertEquals(22L, available.value.tunReadBytes)
            assertEquals(11L, available.value.tunWriteBytes)
            bridge.forwardingEvidenceFailure = IOException("poll failed")
            assertNull(runtime.pollForwardingEvidence())
            assertSame(
                RuntimeForwardingEvidence.Unavailable,
                runtime.pollTelemetryAndForwardingEvidence().forwardingEvidence,
            )

            runtime.stop()
        }

    private suspend fun kotlinx.coroutines.CoroutineScope.startedRuntime(
        bridge: TestTun2SocksBridge,
        afterForwardingLeaseAcquired: suspend () -> Unit = {},
    ): VpnTunnelRuntime =
        VpnTunnelRuntime(
            vpnHost = TestVpnServiceHost(this),
            appSettingsRepository = TestAppSettingsRepository(),
            proxyGroupRepository = TestProxyGroupRepository(),
            tun2SocksBridgeFactory = TestTun2SocksBridgeFactory(bridge),
            vpnTunnelSessionProvider = TestVpnTunnelSessionProvider(session = TestVpnTunnelSession()),
            callbacks =
                VpnTunnelRuntimeCallbacks(
                    afterForwardingLeaseAcquired = afterForwardingLeaseAcquired,
                ),
        ).also { runtime ->
            runtime.start(
                activeDns = AppSettingsSerializer.defaultValue.activeDnsSettings(),
                overrideReason = null,
                logContext = null,
                localProxyEndpoint = LocalProxyEndpoint(host = "127.0.0.1", port = 18_080),
                configurationInput = runtime.captureConfigurationInput(),
            )
        }
}
