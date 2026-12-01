package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.core.ProxyForwardingEvidence
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.codec.LocalProxySessionOverrides
import com.poyka.ripdpi.core.withLocalProxySessionOverrides
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpoch
import com.poyka.ripdpi.data.network.DiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.platform.supervision.SupervisorStartupFailureException
import com.poyka.ripdpi.service.session.VpnLocalProxyUsername
import com.poyka.ripdpi.service.telemetry.evidence.RuntimeForwardingEvidence
import com.poyka.ripdpi.service.testsupport.ScriptedSupervisorExit
import com.poyka.ripdpi.service.testsupport.ScriptedSupervisorExitSequence
import com.poyka.ripdpi.service.testsupport.TestNativeNetworkSnapshotProvider
import com.poyka.ripdpi.service.testsupport.TestProxyRuntime
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private const val TestLocalProxyAuth = "alpha-123"

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyRuntimeLearningOriginTest {
    @Test
    fun `learning authority belongs to the starting epoch and the proxy run`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var epoch: DiagnosticsNetworkEpoch? = object : DiagnosticsNetworkEpoch {}
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = TestRipDpiProxyFactory { TestProxyRuntime() },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    networkEpochProvider = DiagnosticsNetworkEpochProvider { epoch },
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}
            val original = requireNotNull(supervisor.pollTelemetryAndForwardingEvidence().directPathLearningOrigin)
            assertTrue(original.isCurrent())

            epoch = object : DiagnosticsNetworkEpoch {}
            assertFalse(original.isCurrent())
            supervisor.stop()
            supervisor.start(RipDpiProxyUIPreferences()) {}
            val replacement = requireNotNull(supervisor.pollTelemetryAndForwardingEvidence().directPathLearningOrigin)
            assertFalse(original.isCurrent())
            assertTrue(replacement.isCurrent())

            supervisor.stop()
            assertFalse(replacement.isCurrent())

            epoch = null
            supervisor.start(RipDpiProxyUIPreferences()) {}
            val unverified = requireNotNull(supervisor.pollTelemetryAndForwardingEvidence().directPathLearningOrigin)
            epoch = object : DiagnosticsNetworkEpoch {}
            assertFalse(unverified.isCurrent())
            supervisor.stop()
        }

    @Test
    fun `learning resumes one poll after the epoch settles within a run`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var epoch: DiagnosticsNetworkEpoch? = null
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = TestRipDpiProxyFactory { TestProxyRuntime() },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    networkEpochProvider = DiagnosticsNetworkEpochProvider { epoch },
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            // Callbacks arrive after the run starts: only the batch spanning that gap is untrusted.
            epoch = object : DiagnosticsNetworkEpoch {}
            assertFalse(supervisor.pollLearningOrigin().isCurrent())
            assertTrue(supervisor.pollLearningOrigin().isCurrent())

            // A callback between polls invalidates the batch drained across it, not the rest of the run.
            epoch = object : DiagnosticsNetworkEpoch {}
            assertFalse(supervisor.pollLearningOrigin().isCurrent())
            assertTrue(supervisor.pollLearningOrigin().isCurrent())
            supervisor.stop()
        }

    private suspend fun ProxyRuntimeSupervisor.pollLearningOrigin() =
        requireNotNull(pollTelemetryAndForwardingEvidence().directPathLearningOrigin)
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyRuntimeSupervisorTest {
    @Test
    fun pendingLearnedHostsEraseRunsBeforeEachNativeStart() =
        runTest {
            val events = mutableListOf<String>()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = CoroutineScope(SupervisorJob() + dispatcher),
                    dispatcher = dispatcher,
                    ripDpiProxyFactory =
                        TestRipDpiProxyFactory {
                            events += "create"
                            TestProxyRuntime()
                        },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    beforeNativeStart = { events += "erase" },
                )

            supervisor.start(RipDpiProxyUIPreferences()) {}
            supervisor.stop()
            supervisor.start(RipDpiProxyUIPreferences()) {}
            supervisor.stop()

            assertEquals(listOf("erase", "create", "erase", "create"), events)
        }

    @Test
    fun stopDuringPendingEraseHookAbortsTheStart() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val owner = CoroutineScope(SupervisorJob() + dispatcher)
            var creates = 0
            lateinit var supervisor: ProxyRuntimeSupervisor
            supervisor =
                ProxyRuntimeSupervisor(
                    scope = owner,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory =
                        TestRipDpiProxyFactory {
                            creates += 1
                            TestProxyRuntime()
                        },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    // A stop() that arrives while the erase hook runs sees no runtime and returns.
                    beforeNativeStart = { owner.launch(start = CoroutineStart.UNDISPATCHED) { supervisor.stop() } },
                )

            val startup = runCatching { supervisor.start(RipDpiProxyUIPreferences()) {} }

            assertTrue(startup.exceptionOrNull() is CancellationException)
            assertEquals(0, creates)
            assertNull(supervisor.runtime)
            owner.cancel()
        }

    @Test
    fun cancellingProxyJobBeforeReadinessStillSignalsNativeStop() =
        runTest {
            val readyGate = CompletableDeferred<Unit>()
            val runtime =
                TestProxyRuntime().apply {
                    ignoreStartCancellation = true
                    beforeReady = { readyGate.await() }
                }
            val owner = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = owner,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            val startup = backgroundScope.async { runCatching { supervisor.start(RipDpiProxyUIPreferences()) {} } }
            runCurrent()
            owner.cancel()
            readyGate.completeExceptionally(CancellationException("readiness cancelled"))

            assertTrue(startup.await().exceptionOrNull() is CancellationException)
            assertEquals(1, runtime.stopCount)
            assertNull(supervisor.runtime)
        }

    @Test
    fun readinessFailureRetainsProxyWhenCleanupIsPending() =
        runTest {
            val runtime =
                TestProxyRuntime().apply {
                    awaitReadyFailure = IOException("readiness failed")
                    stopFailure = IOException("stop failed")
                }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            assertTrue(
                runCatching { supervisor.start(RipDpiProxyUIPreferences()) {} }.exceptionOrNull()
                    is RuntimeCleanupPendingException,
            )
            assertSame(runtime, supervisor.runtime)
            runtime.stopFailure = null
            supervisor.stop()
            assertNull(supervisor.runtime)
        }

    @Test
    fun failedStopRetainsNativeProxyUntilRetry() =
        runTest {
            val runtime = TestProxyRuntime().apply { stopFailure = IOException("stop failed") }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            assertTrue(runCatching { supervisor.stop() }.exceptionOrNull() is RuntimeCleanupPendingException)
            assertSame(runtime, supervisor.runtime)
            runtime.stopFailure = null
            supervisor.stop()
            assertNull(supervisor.runtime)
            assertEquals(2, runtime.stopCount)
        }

    @Test
    fun failedStopWaitsForCompletedProxyBeforeDetaching() =
        runTest {
            val runtime =
                TestProxyRuntime().apply {
                    stopFailure = IOException("stop failed")
                    completeOnStopFailure = true
                }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            assertTrue(runCatching { supervisor.stop() }.exceptionOrNull() is IOException)
            assertNull(supervisor.runtime)
            supervisor.stop()
            assertEquals(1, runtime.stopCount)
        }

    @Test
    fun stopTimeoutRetainsNativeProxyUntilRetry() =
        runTest {
            val runtime = TestProxyRuntime().apply { keepRunningOnStop = true }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    stopTimeoutMillis = 100L,
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            assertTrue(runCatching { supervisor.stop() }.exceptionOrNull() is RuntimeCleanupPendingException)
            assertSame(runtime, supervisor.runtime)
            runtime.keepRunningOnStop = false
            supervisor.stop()
            assertNull(supervisor.runtime)
        }

    @Test
    fun blockedNativeStopTimesOutAndRetainsProxyUntilRetry() =
        runTest {
            val stopGate = CompletableDeferred<Unit>()
            val runtime = TestProxyRuntime().apply { beforeStop = { stopGate.await() } }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    stopTimeoutMillis = 100L,
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            assertTrue(runCatching { supervisor.stop() }.exceptionOrNull() is RuntimeCleanupPendingException)
            assertSame(runtime, supervisor.runtime)
            stopGate.complete(Unit)
            supervisor.stop()
            assertNull(supervisor.runtime)
        }

    @Test
    fun stopAtFormerSplitAcquisitionBoundaryRejectsRetiringRuntimeEvidence() =
        runTest {
            val leaseAcquired = CompletableDeferred<Unit>()
            val releaseLeaseAcquisition = CompletableDeferred<Unit>()
            val nativeStopStarted = CompletableDeferred<Unit>()
            val releaseNativeStop = CompletableDeferred<Unit>()
            val runtime =
                TestProxyRuntime().apply {
                    beforeStop = {
                        nativeStopStarted.complete(Unit)
                        releaseNativeStop.await()
                    }
                }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    afterForwardingLeaseAcquired = {
                        leaseAcquired.complete(Unit)
                        releaseLeaseAcquisition.await()
                    },
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            val poll = async { supervisor.pollTelemetryAndForwardingEvidence() }
            leaseAcquired.await()
            val stopping = async { supervisor.stop() }
            nativeStopStarted.await()
            releaseLeaseAcquisition.complete(Unit)

            assertSame(RuntimeForwardingEvidence.Unavailable, poll.await().forwardingEvidence)
            releaseNativeStop.complete(Unit)
            stopping.await()
        }

    @Test
    fun combinedPollRejectsEvidenceWhenRuntimeStopsMidPoll() =
        runTest {
            val evidencePollStarted = CompletableDeferred<Unit>()
            val releaseEvidencePoll = CompletableDeferred<Unit>()
            val runtime =
                TestProxyRuntime().apply {
                    beforeForwardingEvidence = {
                        evidencePollStarted.complete(Unit)
                        releaseEvidencePoll.await()
                    }
                }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            val poll = async { supervisor.pollTelemetryAndForwardingEvidence() }
            evidencePollStarted.await()
            val stopping = async { supervisor.stop() }
            runCurrent()
            releaseEvidencePoll.complete(Unit)

            assertSame(RuntimeForwardingEvidence.Unavailable, poll.await().forwardingEvidence)
            stopping.await()
        }

    @Test
    fun combinedPollPropagatesTelemetryCancellation() =
        runTest {
            val runtime = TestProxyRuntime()
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}
            runtime.telemetryFailure = CancellationException("cancel poll")

            val failure = runCatching { supervisor.pollTelemetryAndForwardingEvidence() }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            supervisor.stop()
        }

    @Test
    fun combinedPollRejectsEvidenceWhenRuntimeHandleDisappearsMidPoll() =
        runTest {
            val evidencePollStarted = CompletableDeferred<Unit>()
            val releaseEvidencePoll = CompletableDeferred<Unit>()
            val runtime =
                TestProxyRuntime().apply {
                    forwardingEvidence = ProxyForwardingEvidence.Empty
                    beforeForwardingEvidence = {
                        evidencePollStarted.complete(Unit)
                        releaseEvidencePoll.await()
                    }
                }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            val poll = async { supervisor.pollTelemetryAndForwardingEvidence() }
            evidencePollStarted.await()
            supervisor.detach()
            releaseEvidencePoll.complete(Unit)

            assertSame(RuntimeForwardingEvidence.Unavailable, poll.await().forwardingEvidence)
            runtime.complete(0)
        }

    @Test
    fun forwardingEvidencePollIsAvailableAndFailureSafeWhileRunning() =
        runTest {
            val runtime =
                TestProxyRuntime().apply {
                    forwardingEvidence = ProxyForwardingEvidence(upstreamApplicationBytes = 55)
                }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            supervisor.start(RipDpiProxyUIPreferences()) {}

            assertEquals(55L, supervisor.pollForwardingEvidence()?.upstreamApplicationBytes)
            runtime.forwardingEvidenceFailure = IOException("poll failed")
            assertNull(supervisor.pollForwardingEvidence())

            supervisor.stop()
        }

    @Test
    fun startAndStopManageRuntimeLifecycle() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime = TestProxyRuntime()
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            val result = supervisor.start(RipDpiProxyUIPreferences()) { exits += it }

            assertSame(runtime, supervisor.runtime)
            assertEquals(1, runtime.updatedSnapshots)
            assertEquals("127.0.0.1", result.endpoint.host)
            assertEquals(1080, result.endpoint.port)

            supervisor.stop()
            advanceUntilIdle()

            assertNull(supervisor.runtime)
            assertEquals(1, runtime.stopCount)
            assertEquals(1, exits.size)
            assertEquals(SupervisorExitCause.ExpectedStop, exits.single())
        }

    @Test
    fun `start returns endpoint with ready time native snapshot`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val readySnapshot =
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    health = "healthy",
                    listenerAddress = "127.0.0.1:18080",
                    autolearnEnabled = true,
                    capturedAt = 1787231291789069L,
                )
            val runtime = TestProxyRuntime().apply { telemetry = readySnapshot }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = TestRipDpiProxyFactory { runtime },
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            val result = supervisor.start(RipDpiProxyUIPreferences()) {}

            assertEquals("127.0.0.1", result.endpoint.host)
            assertEquals(18080, result.endpoint.port)
            assertSame(readySnapshot, result.readySnapshot)

            supervisor.stop()
        }

    @Test
    fun startupFailureCleansUpRuntimeFields() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime = TestProxyRuntime().apply { startFailure = IOException("proxy boom") }
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            val result =
                runCatching {
                    supervisor.start(RipDpiProxyUIPreferences()) {}
                }

            val error = result.exceptionOrNull()
            assertTrue(error is SupervisorStartupFailureException)
            assertTrue((error as SupervisorStartupFailureException).exitCause.throwable is IOException)
            assertNull(supervisor.runtime)
        }

    @Test
    fun nonZeroExitIsReportedToCallback() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime = TestProxyRuntime()
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            supervisor.start(RipDpiProxyUIPreferences()) { exits += it }
            runtime.complete(19)
            runCurrent()
            advanceUntilIdle()

            assertEquals(SupervisorExitCause.Crash(19), exits.single())
        }

    @Test
    fun repeatedStartStopRecoversAfterScriptedCrash() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val factory = TestRipDpiProxyFactory()
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )
            val exits = mutableListOf<SupervisorExitCause>()
            val scriptedExits = ScriptedSupervisorExitSequence(ScriptedSupervisorExit.Crash(19))

            supervisor.start(RipDpiProxyUIPreferences()) { cause ->
                exits += cause
                supervisor.detach()
            }
            scriptedExits.applyTo(factory.lastRuntime)
            runCurrent()
            advanceUntilIdle()

            supervisor.start(RipDpiProxyUIPreferences()) { exits += it }
            supervisor.stop()
            advanceUntilIdle()

            assertEquals(2, factory.runtimes.size)
            assertEquals(0, factory.runtimes[0].stopCount)
            assertEquals(1, factory.runtimes[1].stopCount)
            assertEquals(
                listOf(
                    SupervisorExitCause.Crash(19),
                    SupervisorExitCause.ExpectedStop,
                ),
                exits,
            )
        }

    @Test
    fun pollTelemetryReturnsEngineErrorWhenRuntimeThrows() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime = TestProxyRuntime()
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            supervisor.start(RipDpiProxyUIPreferences()) {}
            runtime.telemetryFailure = IOException("telemetry crash")

            val telemetry = supervisor.pollTelemetry()

            assertTrue(telemetry is RuntimeTelemetryOutcome.EngineError)
            assertEquals("telemetry crash", (telemetry as RuntimeTelemetryOutcome.EngineError).message)
        }

    @Test
    fun pollTelemetryReturnsNoDataWhenRuntimeIsMissing() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = TestRipDpiProxyFactory(),
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            val telemetry = supervisor.pollTelemetry()

            assertEquals(RuntimeTelemetryOutcome.NoData, telemetry)
        }

    @Test
    fun stopWithNullRuntimeIsSafeNoOp() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = TestRipDpiProxyFactory(),
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            supervisor.stop()

            assertNull(supervisor.runtime)
        }

    @Test
    fun networkSnapshotCaptureFailureIsSwallowedAndProxyKeepsRunning() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime = TestProxyRuntime()
            val factory = TestRipDpiProxyFactory { runtime }
            val snapshotProvider =
                TestNativeNetworkSnapshotProvider(captureFailure = RuntimeException("capture failed"))
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = snapshotProvider,
                )

            supervisor.start(RipDpiProxyUIPreferences()) {}

            assertNotNull(supervisor.runtime)
            assertEquals(0, runtime.updatedSnapshots)
        }

    @Test
    fun awaitReadyFailureCleansUpRuntimeAndPropagatesOriginalError() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val readinessError = IOException("readiness timeout")
            val runtime = TestProxyRuntime().apply { awaitReadyFailure = readinessError }
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            val error =
                runCatching {
                    supervisor.start(RipDpiProxyUIPreferences()) {}
                }.exceptionOrNull()

            assertNotNull(error)
            assertTrue(error is SupervisorStartupFailureException)
            assertNull(supervisor.runtime)
        }

    @Test
    fun startupFailsWhenReadyProxyDoesNotReportListenerAddress() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime =
                TestProxyRuntime().apply {
                    telemetry = telemetry.copy(listenerAddress = null)
                }
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            val error =
                runCatching {
                    supervisor.start(RipDpiProxyUIPreferences()) {}
                }.exceptionOrNull()

            assertTrue(error is SupervisorStartupFailureException)
            assertTrue((error as SupervisorStartupFailureException).exitCause.throwable is IllegalArgumentException)
            assertNull(supervisor.runtime)
            assertEquals(1, runtime.stopCount)
        }

    @Test
    fun resolvedEndpointCarriesVpnSessionCredentials() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime = TestProxyRuntime()
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            val endpoint =
                supervisor
                    .start(
                        RipDpiProxyUIPreferences().withLocalProxySessionOverrides(
                            LocalProxySessionOverrides(listenPortOverride = 0, authToken = TestLocalProxyAuth),
                        ),
                    ) {}
                    .endpoint

            assertEquals("127.0.0.1", endpoint.host)
            assertEquals(1080, endpoint.port)
            assertEquals(VpnLocalProxyUsername, endpoint.username)
            assertEquals(TestLocalProxyAuth, endpoint.password)
        }

    @Test
    fun detachClearsRuntimeWithoutStopping() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val runtime = TestProxyRuntime()
            val factory = TestRipDpiProxyFactory { runtime }
            val supervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = factory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                )

            supervisor.start(RipDpiProxyUIPreferences()) {}
            supervisor.detach()

            assertNull(supervisor.runtime)
            assertEquals(0, runtime.stopCount)
        }
}
