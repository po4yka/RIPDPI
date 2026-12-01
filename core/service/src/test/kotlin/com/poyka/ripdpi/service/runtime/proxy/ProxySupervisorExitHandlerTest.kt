package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.data.DefaultServiceStateStore
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.runtime.status.ServiceStatusPublication
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelection
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryStatuses
import com.poyka.ripdpi.service.testsupport.NoOpRipDpiAmneziaWgFactory
import com.poyka.ripdpi.service.testsupport.TestAmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestNaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestProxyRuntime
import com.poyka.ripdpi.service.testsupport.TestRelayCredentialStore
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestSelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.TestTelemetryFingerprintHasher
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Regression guard for audit finding P1-1: a foreign relay that dies AFTER connecting must
 * raise a sticky "relay failed" signal (so the Home actuator flips Locked -> Degraded) while
 * keeping the base proxy runtime alive — it must NOT silently swallow the failure, and it
 * must NOT tear down the service. An expected stop must clear / do nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProxySupervisorExitHandlerTest {
    private class Harness(
        scope: CoroutineScope,
        dispatcher: CoroutineDispatcher,
    ) {
        val store = DefaultServiceStateStore()
        val statusReporter =
            ServiceStatusReporter(
                mode = Mode.Proxy,
                sender = Sender.Proxy,
                serviceStateStore = store,
                networkFingerprintProvider = TestNetworkFingerprintProvider(),
                telemetryFingerprintHasher = TestTelemetryFingerprintHasher(),
                runtimeExperimentSelectionProvider =
                    object : RuntimeExperimentSelectionProvider {
                        override fun current(): RuntimeExperimentSelection = RuntimeExperimentSelection()
                    },
                clock = TestServiceClock(now = 1_000L),
            )
        val failAndStopReasons = mutableListOf<FailureReason?>()

        val handler =
            ProxySupervisorExitHandler(
                upstreamRelaySupervisor =
                    UpstreamRelaySupervisor(
                        scope = scope,
                        dispatcher = dispatcher,
                        relayFactory = TestRipDpiRelayFactory(),
                        naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                        relayProfileStore = TestRelayProfileStore(),
                        selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                        relayCredentialStore = TestRelayCredentialStore(),
                    ),
                warpRuntimeSupervisor =
                    WarpRuntimeSupervisor(
                        scope = scope,
                        dispatcher = dispatcher,
                        warpFactory = TestRipDpiWarpFactory(),
                        runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                    ),
                amneziaWgRuntimeSupervisor =
                    AmneziaWgRuntimeSupervisor(
                        scope = scope,
                        dispatcher = dispatcher,
                        amneziaWgFactory = NoOpRipDpiAmneziaWgFactory(),
                        runtimeConfigResolver = TestAmneziaWgRuntimeConfigResolver(),
                        activeRegistry = ActiveAwgRuntimeRegistry(),
                    ),
                proxyRuntimeSupervisor =
                    ProxyRuntimeSupervisor(
                        scope = scope,
                        dispatcher = dispatcher,
                        ripDpiProxyFactory = TestRipDpiProxyFactory { TestProxyRuntime() },
                        networkSnapshotProvider =
                            object : NativeNetworkSnapshotProvider {
                                override fun capture(): NativeNetworkSnapshot =
                                    NativeNetworkSnapshot(transport = "wifi")
                            },
                    ),
                markForeignRelayFailed = statusReporter::markForeignRelayFailed,
                failAndStop = { reason -> failAndStopReasons += reason },
            )

        // Force the sticky signal onto a fresh live snapshot so the test can read relayFailed.
        fun currentRelayFailed(): Boolean {
            statusReporter.reportStatus(
                ServiceStatusPublication.Apply,
                newStatus = ServiceStatus.Connected,
                activePolicy = null,
                consumePendingNetworkHandoverClass = { null },
                currentNetworkHandoverState = { null },
                tunnelRecoveryRetryCount = 0L,
                telemetryStatuses = RuntimeTelemetryStatuses(),
                failureReason = null,
            )
            return store.telemetry.value.relayFailed
        }
    }

    @Test
    fun `unexpected relay crash raises the sticky signal without stopping the base`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val harness = Harness(backgroundScope, dispatcher)

            harness.handler.handleRelayExit(SupervisorExitCause.Crash(7))
            advanceUntilIdle()

            assertTrue("foreign relay failure must set the sticky signal", harness.currentRelayFailed())
            assertTrue("the base must not be failed or stopped", harness.failAndStopReasons.isEmpty())
        }

    @Test
    fun `startup failure after connect also raises the sticky signal`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val harness = Harness(backgroundScope, dispatcher)

            harness.handler.handleRelayExit(SupervisorExitCause.StartupFailure(IOException("relay boom")))
            advanceUntilIdle()

            assertTrue(harness.currentRelayFailed())
            assertTrue(harness.failAndStopReasons.isEmpty())
        }

    @Test
    fun `expected stop does not raise the sticky signal`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val harness = Harness(backgroundScope, dispatcher)

            harness.handler.handleRelayExit(SupervisorExitCause.ExpectedStop)
            advanceUntilIdle()

            assertFalse("an expected stop must not flag a degraded foreign exit", harness.currentRelayFailed())
            assertTrue(harness.failAndStopReasons.isEmpty())
        }
}
