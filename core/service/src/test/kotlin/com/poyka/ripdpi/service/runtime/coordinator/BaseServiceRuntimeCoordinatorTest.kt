package com.poyka.ripdpi.service.runtime.coordinator

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationAttempt
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.service.lifecycle.command.PauseResumeAuthority
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCommandStartAuthority
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome
import com.poyka.ripdpi.service.lifecycle.command.ServiceStopRequests
import com.poyka.ripdpi.service.lifecycle.command.TerminalTelemetryRetryDelayMillis
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdog
import com.poyka.ripdpi.service.platform.network.NetworkHandoverEvent
import com.poyka.ripdpi.service.platform.network.NetworkHandoverMonitor
import com.poyka.ripdpi.service.platform.network.observeNetworkHandoverEvents
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolver
import com.poyka.ripdpi.service.policy.applied.AppliedRuntimeConfigurationStore
import com.poyka.ripdpi.service.policy.applied.RuntimeCommandSupersededException
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.policy.applied.testRuntimeAppliedReceiptConsumer
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.session.DefaultServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.ProxyRuntimeSession
import com.poyka.ripdpi.service.runtime.session.RuntimePolicyReloadIntent
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.testsupport.TestConnectionPolicyResolver
import com.poyka.ripdpi.service.testsupport.TestNetworkHandoverMonitor
import com.poyka.ripdpi.service.testsupport.TestPermissionWatchdog
import com.poyka.ripdpi.service.testsupport.TestPolicyHandoverEventStore
import com.poyka.ripdpi.service.testsupport.TestProxyServiceHost
import com.poyka.ripdpi.service.testsupport.TestRememberedNetworkPolicyStore
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.TestVpnServiceHost
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleRememberedPolicyEntity
import com.poyka.ripdpi.service.testsupport.sampleResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BaseServiceRuntimeCoordinatorTest {
    @Test
    fun `AWG WS reload allows bootstrap before native readiness`() =
        runTest {
            val env = newEnv()
            val key =
                java.util.Base64
                    .getEncoder()
                    .encodeToString(ByteArray(32) { 7 })
            env.coordinator.initialProxyPreferences =
                RipDpiProxyUIPreferences(
                    awg =
                        AwgActivationRequest(
                            profileId = "reload-test",
                            privateKey = key,
                            peerPublicKey = key,
                            endpointHost = "peer.example.test",
                            endpointPort = 51820,
                            interfaceAddressV4 = "10.8.0.2/32",
                            carrier = "ws",
                            carrierWsUrl = "wss://carrier.example.test/wg",
                        ),
                )
            env.coordinator.start()
            env.coordinator.revisionReceipt = { _, _ -> kotlinx.coroutines.delay(46_000L) }
            val session = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(session.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true })
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
        }

    @Test
    fun `ordinary policy reload retains its existing deadline`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            env.coordinator.revisionReceipt = { _, _ -> kotlinx.coroutines.delay(46_000L) }
            val session = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(
                runCatching { session.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true } }.isFailure,
            )
        }

    @Test
    fun `cold startup preserves a physical network switch until connected`() =
        runTest {
            val initial = sampleFingerprint()
            val replacement = initial.copy(transport = "cellular", physicalNetworkSignature = "replacement")
            val monitor = StartupHandoverMonitor(backgroundScope, initial) { testScheduler.currentTime }
            val env = newEnv(observationMonitor = monitor)
            val publication = CompletableDeferred<Unit>()
            env.coordinator.publishEvidenceGate = publication
            env.coordinator.beforeResolve = { monitor.update(replacement) }
            val start = launch { env.coordinator.start() }
            runCurrent()

            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(env.handoverEvents.published.isEmpty())

            publication.complete(Unit)
            start.join()
            runCurrent()

            val session = env.runtimeRegistry.current(Mode.Proxy) as ProxyRuntimeSession
            assertEquals(replacement.scopeKey(), session.lastSuccessfulHandoverFingerprintHash)
            assertEquals(
                replacement.scopeKey(),
                env.handoverEvents.published
                    .single()
                    .currentFingerprintHash,
            )
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            env.coordinator.stop()
        }

    @Test
    fun `unchanged cold startup does not create a handover`() =
        runTest {
            val monitor = StartupHandoverMonitor(backgroundScope, sampleFingerprint()) { testScheduler.currentTime }
            val env = newEnv(observationMonitor = monitor)

            env.coordinator.start()
            runCurrent()

            val session = env.runtimeRegistry.current(Mode.Proxy) as ProxyRuntimeSession
            assertNull(session.lastSuccessfulHandoverFingerprintHash)
            assertTrue(env.handoverEvents.published.isEmpty())
            env.coordinator.stop()
        }

    @Test
    fun `cancelled startup cannot replay its pending handover into a new session`() =
        runTest {
            val initial = sampleFingerprint()
            val monitor = StartupHandoverMonitor(backgroundScope, initial) { testScheduler.currentTime }
            val env = newEnv(observationMonitor = monitor)
            env.coordinator.publishEvidenceGate = CompletableDeferred()
            val start = launch { env.coordinator.start() }
            runCurrent()
            monitor.update(initial.copy(transport = "cellular", physicalNetworkSignature = "replacement"))
            runCurrent()

            start.cancelAndJoin()
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            env.coordinator.publishEvidenceGate = null
            env.coordinator.start()
            runCurrent()

            val session = env.runtimeRegistry.current(Mode.Proxy) as ProxyRuntimeSession
            assertNull(session.lastSuccessfulHandoverFingerprintHash)
            assertTrue(env.handoverEvents.published.isEmpty())
            env.coordinator.stop()
        }

    @Test
    fun `registered session reload keeps session and service alive`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true })
            assertSame(handle, env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(1, env.coordinator.restartCalls)
            assertEquals(0, env.coordinator.stopCalls)
            assertTrue(env.host.stopRequests.isEmpty())
            env.coordinator.stop()
            assertFalse(handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true })
            assertEquals(1, env.coordinator.restartCalls)
        }

    @Test
    fun `stale selector command does not replace running runtime`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            var current = true
            env.coordinator.beforeResolve = { current = false }
            assertFalse(handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { current })
            assertEquals(0, env.coordinator.restartCalls)
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
        }

    @Test
    fun `cancelled replacement completes before queued stop`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            val gate = CompletableDeferred<Unit>()
            env.coordinator.handoverRestartGate = gate
            val reload =
                backgroundScope.launch {
                    handle.reloadConnectionPolicy(
                        RuntimePolicyReloadIntent.Automatic,
                    ) { true }
                }
            runCurrent()
            reload.cancel()
            val stop = backgroundScope.launch { env.coordinator.stop() }
            runCurrent()
            assertFalse(reload.isCompleted)
            assertFalse(stop.isCompleted)
            assertEquals(0, env.coordinator.stopCalls)
            gate.complete(Unit)
            runCurrent()
            assertTrue(reload.isCompleted)
            assertTrue(stop.isCompleted)
            assertEquals(1, env.coordinator.stopCalls)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `replacement failure retains barrier and never reports success`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            env.coordinator.handoverFailuresRemaining = 1
            env.coordinator.handoverRetainResult = true
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            val result = runCatching { handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true } }
            assertTrue(result.isFailure)
            assertEquals(1, env.coordinator.handoverRetainCalls)
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertSame(handle, env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true })
        }

    @Test
    fun `failed replacement without confirmed barrier cleans up owning session`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            env.coordinator.handoverFailuresRemaining = 1
            env.coordinator.handoverRetainResult = false
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(
                runCatching { handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true } }.isFailure,
            )
            assertEquals(1, env.coordinator.stopCalls)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(1, env.host.stopsAfterQueuedCommands)
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
        }

    @Test
    fun `startup prepares durable selector before resolving and starting runtime`() =
        runTest {
            var prepared = false
            val listener =
                object : SelectorRuntimeLifecycleListener {
                    override suspend fun prepare() {
                        prepared = true
                    }

                    override fun start(owner: Mode) = Unit

                    override fun stop(owner: Mode) = Unit
                }
            val env = newEnv(selectorListeners = setOf(listener))
            env.coordinator.beforeResolve = { assertTrue(prepared) }
            env.coordinator.start()
            assertEquals(1, env.coordinator.startCalls)
        }

    @Test
    fun duplicateStartIsIgnoredUntilStopCompletes() =
        runTest {
            val env = newEnv()

            env.coordinator.start()
            env.coordinator.start()
            runCurrent()

            assertEquals(1, env.coordinator.startCalls)
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `start publishes runtime evidence before connected status`() =
        runTest {
            val env = newEnv()
            env.coordinator.readySnapshot =
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    health = "healthy",
                    listenerAddress = "127.0.0.1:18083",
                    autolearnEnabled = true,
                    capturedAt = 1787231291791410L,
                )

            env.coordinator.start()
            runCurrent()

            val runtimeId = checkNotNull(env.coordinator.publishedRuntimeId)
            assertEquals(
                listOf(
                    "runtime_start",
                    "publish_evidence:$runtimeId",
                    "status:Connected",
                ),
                env.coordinator.startLifecycleEvents,
            )
            val evidence = env.coordinator.publishedEvidence as RuntimeStartEvidence.ProxySnapshot
            assertSame(env.coordinator.readySnapshot, evidence.snapshot)
        }

    @Test
    fun failedStartReturnsLifecycleToStoppedAndAllowsRetry() =
        runTest {
            val env = newEnv().also { it.coordinator.failOnStart = true }

            env.coordinator.start()
            runCurrent()

            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(listOf(ServiceStatus.Failed, ServiceStatus.Disconnected), env.coordinator.statusTransitions)

            env.coordinator.failOnStart = false
            env.coordinator.start()
            runCurrent()

            assertEquals(2, env.coordinator.startCalls)
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun failedStartStopsOnlyItsOriginatingServiceStart() =
        runTest {
            val env = newEnv().also { it.coordinator.failOnStart = true }

            env.coordinator.start(stopSelfStartId = 41)
            runCurrent()

            assertEquals(listOf(41), env.host.stopRequests)
        }

    @Test
    fun cancelledStartStopsRuntimeBeforeReleasingService() =
        runTest {
            val env = newEnv()
            env.coordinator.publishEvidenceGate = CompletableDeferred()
            val start = backgroundScope.launch { env.coordinator.start(stopSelfStartId = 42) }
            runCurrent()

            assertEquals(1, env.coordinator.startCalls)
            start.cancel()
            runCurrent()

            assertEquals(1, env.coordinator.stopCalls)
            assertEquals(listOf(42), env.host.stopRequests)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(ServiceStatus.Failed in env.coordinator.statusTransitions)
        }

    @Test
    fun policyFailureRecordingErrorDoesNotSkipStartupCleanup() =
        runTest {
            val env = newEnv()
            env.coordinator.failOnStart = true
            env.coordinator.rememberedPolicy = sampleRememberedPolicyEntity()
            env.rememberedStore.recordFailureError = IllegalStateException("storage unavailable")

            env.coordinator.start(stopSelfStartId = 43)

            assertEquals(1, env.coordinator.stopCalls)
            assertEquals(listOf(43), env.host.stopRequests)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun stopFinalizationUnregistersRuntimeAndRequestsStopSelfOnce() =
        runTest {
            val env = newEnv()
            val stopGate = CompletableDeferred<Unit>()
            env.coordinator.stopGate = stopGate

            env.coordinator.start()
            runCurrent()
            backgroundScope.launch { env.coordinator.stop(stopSelfStartId = 7) }
            runCurrent()
            backgroundScope.launch { env.coordinator.stop(stopSelfStartId = 8) }
            runCurrent()
            stopGate.complete(Unit)
            runCurrent()

            assertEquals(1, env.coordinator.stopCalls)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(listOf(7), env.host.stopRequests)
        }

    @Test
    fun `unconfirmed runtime stop retains owner until successful retry releases it`() =
        runTest {
            val env = newEnv().also { it.coordinator.failOnStop = true }
            env.coordinator.start()
            runCurrent()
            val retained = env.runtimeRegistry.current(Mode.Proxy)
            assertNotNull(retained)

            assertEquals(RuntimeStopOutcome.CleanupPending, env.coordinator.stop(stopSelfStartId = 7))
            assertSame(retained, env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(env.host.stopRequests.isEmpty())
            assertEquals(listOf(ServiceStatus.Connected, ServiceStatus.Failed), env.coordinator.statusTransitions)

            env.coordinator.failOnStop = false
            assertEquals(RuntimeStopOutcome.FullyReleased, env.coordinator.stop(stopSelfStartId = 7))
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(listOf(7), env.host.stopRequests)
            assertEquals(ServiceStatus.Disconnected, env.coordinator.statusTransitions.last())
        }

    @Test
    fun finalTelemetryIsCapturedBeforeRuntimeStop() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()

            env.coordinator.stop()

            assertEquals(listOf("final_telemetry", "runtime_stop"), env.coordinator.stopLifecycleEvents)
        }

    @Test
    fun `production stop retries final telemetry before runtime teardown`() =
        runTest {
            val env = newEnv().also { it.coordinator.finalTelemetryFailuresRemaining = 1 }
            env.coordinator.start()
            runCurrent()

            backgroundScope.launch { env.coordinator.stop() }
            runCurrent()
            assertEquals(1, env.coordinator.finalTelemetryCalls)
            assertEquals(listOf("final_telemetry"), env.coordinator.stopLifecycleEvents)

            advanceTimeBy(TerminalTelemetryRetryDelayMillis)
            runCurrent()

            assertEquals(2, env.coordinator.finalTelemetryCalls)
            assertEquals(
                listOf("final_telemetry", "final_telemetry", "runtime_stop"),
                env.coordinator.stopLifecycleEvents,
            )
        }

    @Test
    fun `production stop rethrows final telemetry cancellation after mandatory teardown`() =
        runTest {
            val env = newEnv().also { it.coordinator.cancelFinalTelemetry = true }
            env.coordinator.start()
            runCurrent()

            val failure = runCatching { env.coordinator.stop() }.exceptionOrNull()

            assertTrue(failure is CancellationException)
            assertEquals(1, env.coordinator.finalTelemetryCalls)
            assertEquals(1, env.coordinator.stopCalls)
            assertEquals(listOf("final_telemetry", "runtime_stop"), env.coordinator.stopLifecycleEvents)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(listOf(null), env.host.stopRequests)
        }

    @Test
    fun `failure callback exception still finalizes guarded stop before rethrow`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()

            val failure =
                runCatching {
                    env.coordinator.failAndStopWithBeforeFinalizationFailure(
                        IllegalStateException("failure callback crashed"),
                    )
                }.exceptionOrNull()

            assertEquals("failure callback crashed", failure?.message)
            assertEquals(1, env.coordinator.stopCalls)
            assertEquals(listOf("final_telemetry", "runtime_stop"), env.coordinator.stopLifecycleEvents)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(1, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun `failure callback cancellation still finalizes guarded stop before rethrow`() =
        runTest {
            val env = newEnv()
            val cancellation = CancellationException("failure callback cancelled")
            env.coordinator.start()
            runCurrent()

            val failure =
                runCatching {
                    env.coordinator.failAndStopWithBeforeFinalizationFailure(cancellation)
                }.exceptionOrNull()

            assertSame(cancellation, failure)
            assertEquals(1, env.coordinator.stopCalls)
            assertEquals(listOf("final_telemetry", "runtime_stop"), env.coordinator.stopLifecycleEvents)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(1, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun `cleanup pending during failure callback exception keeps retained runtime`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()
            val retained = env.runtimeRegistry.current(Mode.Proxy)
            env.coordinator.cleanupPending = true

            val accepted =
                env.coordinator.failAndStopWithBeforeFinalizationFailure(
                    IllegalStateException("failure callback crashed"),
                )

            assertEquals(RuntimeStopOutcome.CleanupPending, accepted)
            assertEquals(1, env.coordinator.stopCalls)
            assertEquals(listOf("final_telemetry", "runtime_stop"), env.coordinator.stopLifecycleEvents)
            assertSame(retained, env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertTrue(env.host.stopRequests.isEmpty())
        }

    @Test
    fun `out-of-lock failure callback leaves a newer session running`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()
            val staleCallback = env.coordinator.installedFailureCallbacks.single()
            env.coordinator.stop()
            env.coordinator.start()
            runCurrent()

            staleCallback(FailureReason.NativeError("relay exited"))
            runCurrent()

            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `out-of-lock failure callback after its session ended does not stop the service`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()
            val staleCallback = env.coordinator.installedFailureCallbacks.single()
            env.coordinator.stop()
            runCurrent()
            val stopRequestsAfterStop = env.host.stopRequests.toList()

            staleCallback(FailureReason.NativeError("relay exited"))
            runCurrent()

            assertEquals(ServiceStatus.Disconnected, env.coordinator.statusTransitions.last())
            assertEquals(stopRequestsAfterStop, env.host.stopRequests)
        }

    @Test
    fun `out-of-lock failure is reported while a reload holds the lifecycle mutex`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            val gate = CompletableDeferred<Unit>()
            env.coordinator.handoverRestartGate = gate
            backgroundScope.launch { handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true } }
            runCurrent()
            val failure = FailureReason.NativeError("relay exited")

            env.coordinator.installedFailureCallbacks.single()(failure)
            runCurrent()

            assertEquals(listOf(failure), env.coordinator.reportedCallbackFailures)
            assertSame(handle, env.runtimeRegistry.current(Mode.Proxy))
            gate.complete(Unit)
            runCurrent()
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertEquals(
                listOf("callback_barrier", "final_telemetry", "runtime_stop"),
                env.coordinator.stopLifecycleEvents,
            )
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `out-of-lock failure callback fails and stops the session it was installed for`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()

            env.coordinator.installedFailureCallbacks.single()(FailureReason.NativeError("relay exited"))
            runCurrent()

            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `failure stop defers the service stop behind the queued commands`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()

            env.coordinator.installedFailureCallbacks.single()(FailureReason.NativeError("relay exited"))
            runCurrent()

            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(1, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun `explicit stop requests the service stop with its own start id`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()

            env.coordinator.stop(stopSelfStartId = 7)

            assertEquals(listOf<Int?>(7), env.host.stopRequests)
            assertEquals(0, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun `start queued behind a failure stop proceeds and keeps the service`() =
        runTest {
            val env = newEnv()
            val android = StartedServiceModel()
            android.deliverAndHandle(1)
            env.coordinator.start(stopSelfStartId = 1)
            runCurrent()
            val stopGate = CompletableDeferred<Unit>()
            env.coordinator.stopGate = stopGate
            env.coordinator.installedFailureCallbacks.single()(FailureReason.NativeError("relay exited"))
            runCurrent()

            // The user taps Connect while the failure stop is still tearing the runtime down.
            android.deliverAndHandle(2)
            backgroundScope.launch { env.coordinator.start(stopSelfStartId = 2) }
            runCurrent()
            stopGate.complete(Unit)
            runCurrent()
            android.forwardStopRequests(env.host)
            android.settle { env.coordinator.hasRuntimeSession() }

            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertFalse(android.stopped)
        }

    @Test
    fun `start delivered before the failure but still queued keeps the service`() =
        runTest {
            val env = newEnv()
            val android = StartedServiceModel()
            android.deliverAndHandle(1)
            env.coordinator.start(stopSelfStartId = 1)
            runCurrent()

            // The Start is delivered and queued on the shell before the failure is reported; it runs after the stop.
            android.deliverAndHandle(2)
            env.coordinator.installedFailureCallbacks.single()(FailureReason.NativeError("relay exited"))
            runCurrent()
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            env.coordinator.start(stopSelfStartId = 2)
            runCurrent()
            android.forwardStopRequests(env.host)
            android.settle { env.coordinator.hasRuntimeSession() }

            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(android.stopped)
        }

    @Test
    fun `start delivered while an engine failure waits to retain the barrier keeps the service`() =
        runTest {
            val env = newEnv()
            val android = StartedServiceModel()
            android.deliverAndHandle(1)
            env.coordinator.start(stopSelfStartId = 1)
            runCurrent()
            env.coordinator.retainsBarrierOnEngineFailure = true
            val retainGate = CompletableDeferred<Unit>()
            env.coordinator.handoverRetainGate = retainGate
            env.coordinator.installedEngineFailureCallbacks.single()(FailureReason.NativeError("relay exited"))
            runCurrent()
            assertEquals(1, env.coordinator.handoverRetainCalls)

            // Connect is delivered while the retain step holds the lifecycle mutex; the barrier cannot be kept.
            android.deliverAndHandle(2)
            retainGate.complete(Unit)
            backgroundScope.launch { env.coordinator.start(stopSelfStartId = 2) }
            runCurrent()
            android.forwardStopRequests(env.host)
            android.settle { env.coordinator.hasRuntimeSession() }

            assertEquals(1, env.host.stopsAfterQueuedCommands)
            assertEquals(2, env.coordinator.startCalls)
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(android.stopped)
        }

    @Test
    fun `command discarded behind a failure stop still stops the service`() =
        runTest {
            val env = newEnv()
            val android = StartedServiceModel()
            android.deliverAndHandle(1)
            env.coordinator.start(stopSelfStartId = 1)
            runCurrent()
            val stopGate = CompletableDeferred<Unit>()
            env.coordinator.stopGate = stopGate
            env.coordinator.installedFailureCallbacks.single()(FailureReason.NativeError("relay exited"))
            runCurrent()

            // A stale command arrives and is discarded while the failure stop still holds the old session.
            android.deliverAndHandle(2)
            assertNull(android.requests.settleStartId())
            stopGate.complete(Unit)
            runCurrent()
            android.forwardStopRequests(env.host)
            android.settle { env.coordinator.hasRuntimeSession() }

            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(android.stopped)
        }
}

/** Android's start-id bookkeeping behind a [ServiceStopRequests], driven the way the services drive it. */
internal class StartedServiceModel {
    private var lastStartId = 0
    var stopped = false
        private set
    val requests =
        ServiceStopRequests(
            stopSelfResult = { startId -> (startId == lastStartId).also { if (it) stopped = true } },
            stopSelf = { stopped = true },
            isPaused = { false },
        )

    /** Delivers a command; its service stage ends at once, after it queued any shell command. */
    fun deliverAndHandle(startId: Int) {
        lastStartId = startId
        requests.commandDelivered(startId)
        requests.serviceStageEnded()
    }

    /** Hands the coordinator's recorded stop requests to Android, as the services' overrides do. */
    fun forwardStopRequests(host: TestProxyServiceHost) {
        host.stopRequests.forEach { requests.request(it) }
        repeat(host.stopsAfterQueuedCommands) { requests.requestAfterQueuedCommands() }
    }

    fun forwardStopRequests(host: TestVpnServiceHost) {
        host.stopRequests.forEach { requests.request(it) }
        repeat(host.stopsAfterQueuedCommands) { requests.requestAfterQueuedCommands() }
    }

    suspend fun settle(hasRuntimeSession: suspend () -> Boolean) {
        requests.settle(checkNotNull(requests.settleStartId()), hasRuntimeSession)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ServiceRuntimeHandoverTest {
    @Test
    fun nonActionableAndCooldownHandoverEventsAreIgnored() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint =
                sampleFingerprint(dnsServers = listOf("8.8.8.8")).copy(
                    networkValidated = false,
                    captivePortalDetected = false,
                )
            val env = newEnv(fingerprint = initialFingerprint)

            env.coordinator.start()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = null,
                    classification = "connectivity_loss",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            assertEquals(0, env.coordinator.restartCalls)

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            assertEquals(1, env.coordinator.restartCalls)
            assertEquals(1, env.handoverEvents.published.size)
            assertEquals(
                false,
                env.handoverEvents.published
                    .single()
                    .currentNetworkValidated,
            )
            assertEquals(
                false,
                env.handoverEvents.published
                    .single()
                    .currentCaptivePortalDetected,
            )

            env.clock.now += 1_000L
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()

            assertEquals(1, env.coordinator.restartCalls)
            assertEquals(1, env.handoverEvents.published.size)
        }

    @Test
    fun `distinct physical changes within cooldown apply while repeated applied signature is skipped`() =
        runTest {
            val initial = sampleFingerprint().copy(physicalNetworkSignature = "mtu-1500")
            val firstChange = initial.copy(physicalNetworkSignature = "mtu-1400")
            val secondChange = initial.copy(physicalNetworkSignature = "mtu-1300")
            val env = newEnv(fingerprint = initial)
            env.coordinator.start()
            runCurrent()
            var previous = initial
            for ((current, expectedRestarts) in listOf(firstChange to 1, secondChange to 2, secondChange to 2)) {
                assertEquals(initial.scopeKey(), current.scopeKey())
                env.clock.now += 1_000L
                env.handoverMonitor.emit(
                    NetworkHandoverEvent(previous, current, "link_refresh", env.clock.nowMillis()),
                )
                runCurrent()
                assertEquals(expectedRestarts, env.coordinator.restartCalls)
                previous = current
            }
            assertEquals(2, env.handoverEvents.published.size)
            assertEquals(
                secondChange.physicalNetworkSignature,
                (
                    env.runtimeRegistry.current(
                        Mode.Proxy,
                    ) as ProxyRuntimeSession
                ).lastSuccessfulHandoverPhysicalSignature,
            )
        }

    @Test
    fun returnWithinCooldownRestartsAfterFailedOrSupersededHandover() =
        runTest {
            val initial = sampleFingerprint(transport = "ethernet")
            val wifi = sampleFingerprint()
            val cellular = sampleFingerprint(transport = "cellular")
            val env = newEnv(fingerprint = initial)
            env.coordinator.start()
            runCurrent()

            suspend fun move(
                from: NetworkFingerprint,
                to: NetworkFingerprint,
            ) {
                env.clock.now += 1L
                env.handoverMonitor.emit(NetworkHandoverEvent(from, to, "transport_switch", env.clock.nowMillis()))
                runCurrent()
            }

            move(initial, wifi)
            env.coordinator.handoverFailuresRemaining = 1
            move(wifi, cellular)
            move(cellular, wifi)

            val restartGate = CompletableDeferred<Unit>()
            env.coordinator.handoverRestartGate = restartGate
            move(wifi, cellular)
            move(cellular, wifi)
            restartGate.complete(Unit)
            runCurrent()

            assertEquals(
                listOf(wifi.scopeKey(), wifi.scopeKey(), wifi.scopeKey()),
                env.handoverEvents.published.map { it.currentFingerprintHash },
            )
        }

    @Test
    fun captivePortalHandoverIsDeferredWithoutRestart() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val captivePortalFingerprint =
                sampleFingerprint(dnsServers = listOf("8.8.8.8")).copy(captivePortalDetected = true)
            val env = newEnv(fingerprint = initialFingerprint)

            env.coordinator.start()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = captivePortalFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()

            assertEquals(0, env.coordinator.restartCalls)
            assertTrue(env.handoverEvents.published.isEmpty())
        }

    @Test
    fun `connectivity restore rebinds runtime and replays policy`() =
        runTest {
            val restoredFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val env = newEnv(fingerprint = null)

            env.coordinator.start()
            runCurrent()

            (env.runtimeRegistry.current(Mode.Proxy) as ProxyRuntimeSession).apply {
                lastSuccessfulHandoverFingerprintHash = restoredFingerprint.scopeKey()
                lastSuccessfulHandoverAt = env.clock.nowMillis()
            }

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = null,
                    currentFingerprint = restoredFingerprint,
                    classification = "connectivity_restore",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()

            assertEquals(1, env.coordinator.restartCalls)
            assertEquals(
                "handover",
                env.runtimeRegistry
                    .current(Mode.Proxy)
                    ?.activeConnectionPolicy
                    ?.value
                    ?.restartReason,
            )
            assertEquals(
                "connectivity_restore",
                env.handoverEvents.published
                    .single()
                    .classification,
            )
            assertEquals(
                restoredFingerprint.scopeKey(),
                env.handoverEvents.published
                    .single()
                    .currentFingerprintHash,
            )
        }
}

class ServiceRuntimeHandoverRetryTest {
    @Test
    fun `late engine failure preserves a barrier retained after handover exhaustion`() =
        runTest {
            val initial = sampleFingerprint()
            val env = newEnv(fingerprint = initial)
            env.coordinator.handoverFailuresRemaining = 5
            env.coordinator.handoverRetainResult = true
            env.coordinator.retainsBarrierOnEngineFailure = true
            env.coordinator.start()
            runCurrent()

            val current = initial.copy(dnsServers = listOf("192.0.2.53"))
            env.handoverMonitor.emit(NetworkHandoverEvent(initial, current, "link_refresh", env.clock.nowMillis()))
            advanceTimeBy(31_000L)
            runCurrent()
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())

            env.coordinator.installedEngineFailureCallbacks.single()(FailureReason.NativeError("proxy exited"))
            runCurrent()

            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(0, env.coordinator.stopCalls)
        }

    @Test
    fun handoverRetryExhaustionTransitionsToFailedAndStops() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverFailuresRemaining = 5
                }

            env.coordinator.start()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }

            assertEquals(5, env.coordinator.restartCalls)
            assertEquals(1, env.coordinator.stopCalls)
            assertEquals(
                listOf(
                    ServiceStatus.Connected,
                    ServiceStatus.Failed,
                    ServiceStatus.Disconnected,
                ),
                env.coordinator.statusTransitions,
            )
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `internal handover timeout is retried instead of treated as external cancellation`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverTimeoutsRemaining = 1
                }

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            advanceTimeBy(2_001L)
            runCurrent()

            assertEquals(2, env.coordinator.restartCalls)
            assertEquals(
                newFingerprint.scopeKey(),
                env.handoverEvents.published
                    .single()
                    .currentFingerprintHash,
            )
        }

    @Test
    fun `handover event write failure does not restart the runtime again`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val env = newEnv(fingerprint = initialFingerprint)
            env.handoverEvents.publishFailure = IllegalStateException("database is full")

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            advanceTimeBy(60_000L)
            runCurrent()

            assertEquals(1, env.coordinator.restartCalls)
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
        }

    @Test
    fun stopCancelsScheduledHandoverRetry() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverFailuresRemaining = 1
                }

            env.coordinator.start()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            assertEquals(1, env.coordinator.restartCalls)

            env.coordinator.stop()
            runCurrent()
            env.clock.advanceBy(31_000L)
            advanceTimeBy(31_000L)
            repeat(4) { runCurrent() }

            assertEquals(1, env.coordinator.restartCalls)
            assertEquals(1, env.coordinator.stopCalls)
            assertTrue(env.handoverEvents.published.isEmpty())
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `stop invalidates active retry and completes suspending runtime shutdown`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val retryGate = CompletableDeferred<Unit>()
            val runtimeStopGate = CompletableDeferred<Unit>()
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverFailuresRemaining = 1
                    it.coordinator.handoverRestartGate = retryGate
                    it.coordinator.stopGate = runtimeStopGate
                }

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            advanceTimeBy(2_000L)
            runCurrent()
            assertEquals(2, env.coordinator.restartCalls)

            backgroundScope.launch { env.coordinator.stop() }
            runCurrent()
            retryGate.complete(Unit)
            runCurrent()

            assertEquals(1, env.coordinator.stopCalls)
            assertTrue(env.handoverEvents.published.isEmpty())
            runtimeStopGate.complete(Unit)
            runCurrent()

            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(
                listOf(ServiceStatus.Connected, ServiceStatus.Disconnected),
                env.coordinator.statusTransitions,
            )
        }

    @Test
    fun `stop cancels handover while policy resolution is pending`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val resolutionGate = CompletableDeferred<Unit>()
            val env = newEnv(fingerprint = initialFingerprint)
            env.coordinator.handoverResolutionGates[newFingerprint.scopeKey()] = resolutionGate

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()

            backgroundScope.launch { env.coordinator.stop() }
            runCurrent()

            assertTrue(!resolutionGate.isCompleted)
            assertEquals(0, env.coordinator.restartCalls)
            assertEquals(1, env.coordinator.stopCalls)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `new handover invalidates paused exhausted failure from older event`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val fingerprintA = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val fingerprintB = sampleFingerprint(dnsServers = listOf("9.9.9.9"))
            val retainGate = CompletableDeferred<Unit>()
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverFailuresRemaining = 5
                    it.coordinator.handoverRetainGate = retainGate
                }

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = fingerprintA,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }
            assertEquals(1, env.coordinator.handoverRetainCalls)
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = fingerprintA,
                    currentFingerprint = fingerprintB,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            retainGate.complete(Unit)
            repeat(8) { runCurrent() }

            assertTrue(env.coordinator.statusTransitions.none { it == ServiceStatus.Failed })
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertEquals(
                fingerprintB.scopeKey(),
                env.handoverEvents.published
                    .single()
                    .currentFingerprintHash,
            )
        }

    @Test
    fun `stop invalidates paused exhausted failure from older handover`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val fingerprintA = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val retainGate = CompletableDeferred<Unit>()
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverFailuresRemaining = 5
                    it.coordinator.handoverRetainGate = retainGate
                }

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = fingerprintA,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }
            assertEquals(1, env.coordinator.handoverRetainCalls)
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())

            val stopJob = launch { env.coordinator.stop() }
            runCurrent()
            assertFalse(stopJob.isCompleted)

            retainGate.complete(Unit)
            repeat(8) { runCurrent() }
            stopJob.join()

            assertTrue(env.coordinator.statusTransitions.none { it == ServiceStatus.Failed })
            assertEquals(ServiceStatus.Disconnected, env.coordinator.statusTransitions.last())
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `exhausted handover stop does not tear down a session started while it waited`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val fingerprintA = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val retainGate = CompletableDeferred<Unit>()
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverFailuresRemaining = 5
                    it.coordinator.handoverRetainGate = retainGate
                }

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = fingerprintA,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }
            assertEquals(1, env.coordinator.handoverRetainCalls)

            // A Start queues on the lifecycle mutex while the exhausted failure holds it.
            val restartJob = launch { env.coordinator.start() }
            runCurrent()
            retainGate.complete(Unit)
            repeat(8) { runCurrent() }
            restartJob.join()
            repeat(8) { runCurrent() }

            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `new handover suppresses stale retry from older event`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val fingerprintA =
                sampleFingerprint(
                    dnsServers = listOf("8.8.8.8"),
                ).copy(physicalNetworkSignature = "physical-a")
            val fingerprintB =
                sampleFingerprint(
                    dnsServers = listOf("9.9.9.9"),
                ).copy(physicalNetworkSignature = "physical-b")
            val env =
                newEnv(fingerprint = initialFingerprint).also {
                    it.coordinator.handoverFailuresRemaining = 1
                }

            env.coordinator.start()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = fingerprintA,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            assertEquals(1, env.coordinator.restartCalls)
            val failedSession = env.runtimeRegistry.current(Mode.Proxy) as ProxyRuntimeSession
            assertNull(failedSession.lastSuccessfulHandoverPhysicalSignature)

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = fingerprintA,
                    currentFingerprint = fingerprintB,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            assertEquals(2, env.coordinator.restartCalls)
            assertEquals(
                fingerprintB.scopeKey(),
                env.handoverEvents.published
                    .single()
                    .currentFingerprintHash,
            )

            assertEquals(
                "physical-b",
                (
                    env.runtimeRegistry.current(
                        Mode.Proxy,
                    ) as ProxyRuntimeSession
                ).lastSuccessfulHandoverPhysicalSignature,
            )

            advanceTimeBy(31_000L)
            repeat(4) { runCurrent() }

            assertEquals(2, env.coordinator.restartCalls)
            assertEquals(
                fingerprintB.scopeKey(),
                env.handoverEvents.published
                    .single()
                    .currentFingerprintHash,
            )
        }

    @Test
    fun `new handover invalidates older event while policy resolution is pending`() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val fingerprintA = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val fingerprintB = sampleFingerprint(dnsServers = listOf("9.9.9.9"))
            val resolutionGate = CompletableDeferred<Unit>()
            val env = newEnv(fingerprint = initialFingerprint)
            env.coordinator.handoverResolutionGates[fingerprintA.scopeKey()] = resolutionGate

            env.coordinator.start()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = fingerprintA,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = fingerprintA,
                    currentFingerprint = fingerprintB,
                    classification = "link_refresh",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()

            assertTrue(!resolutionGate.isCompleted)
            assertEquals(1, env.coordinator.restartCalls)
            assertEquals(
                fingerprintB.scopeKey(),
                env.handoverEvents.published
                    .single()
                    .currentFingerprintHash,
            )
        }

    @Test
    fun lateHandoverEventsAreIgnoredAfterCoordinatorStops() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val env = newEnv(fingerprint = initialFingerprint)

            env.coordinator.start()
            runCurrent()
            env.coordinator.stop()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = env.clock.nowMillis(),
                ),
            )
            runCurrent()

            assertEquals(0, env.coordinator.restartCalls)
            assertTrue(env.handoverEvents.published.isEmpty())
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class RetainedRuntimeCleanupTest {
    @Test
    fun `a superseded reload claim leaves the running session available to the newer command`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            env.coordinator.revisionReceipt = { _, _ -> throw RuntimeCommandSupersededException() }

            assertFalse(handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true })
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertEquals(0, env.coordinator.handoverRetainCalls)
            assertEquals(0, env.coordinator.stopCalls)
            assertSame(handle, env.runtimeRegistry.current(Mode.Proxy))

            env.coordinator.revisionReceipt = null
            assertTrue(handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true })
        }

    @Test
    fun `a rejected claim after replacement began retains the fail closed barrier`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            env.coordinator.handoverRetainResult = true
            env.coordinator.revisionReceipt = { session, resolution ->
                session.configurationAttempt =
                    RuntimeConfigurationAttempt(
                        session.runtimeId,
                        session.nextConfigurationRevision(),
                        session.mode,
                        resolution.requestedConfiguration.selection,
                        RuntimeConfigurationApplyReason.SelectorReload,
                        session.nextAppliedIntent(),
                        resolution.catalogGeneration,
                    )
                throw RuntimeCommandSupersededException()
            }
            val handle = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))

            val result = runCatching { handle.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true } }

            assertTrue(result.exceptionOrNull() is RuntimeCommandSupersededException)
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertEquals(1, env.coordinator.handoverRetainCalls)
            assertSame(handle, env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `pending native cleanup retains service registration and blocks replacement until retry`() =
        runTest {
            val env = newEnv()
            env.coordinator.cleanupPending = true
            env.coordinator.start()
            runCurrent()
            val original = env.runtimeRegistry.current(Mode.Proxy)
            env.coordinator.stop(stopSelfStartId = 7)
            assertSame(original, env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(env.host.stopRequests.isEmpty())
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            env.coordinator.start()
            assertEquals(1, env.coordinator.startCalls)
            env.coordinator.cleanupPending = false
            env.coordinator.stop(stopSelfStartId = 8)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(listOf(8), env.host.stopRequests)
        }

    @Test
    fun `stale native exit cannot stop a replacement session`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()
            val first = env.runtimeRegistry.current(Mode.Proxy)
            val guard =
                RuntimeStopGuard(
                    isCurrent = { env.runtimeRegistry.current(Mode.Proxy) === first },
                    failureReason = FailureReason.NativeError("Xray exited"),
                )
            env.coordinator.stop()
            env.coordinator.start()
            runCurrent()
            val replacement = env.runtimeRegistry.current(Mode.Proxy)
            env.coordinator.stop(guard = guard)
            assertSame(replacement, env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(1, env.coordinator.stopCalls)
            env.coordinator.stop(guard = RuntimeStopGuard({ true }, FailureReason.NativeError("Xray exited")))
            assertEquals(ServiceStatus.Failed, env.coordinator.statusTransitions.last())
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `start retries retained cleanup before creating replacement`() =
        runTest {
            val env = newEnv()
            env.coordinator.start()
            runCurrent()
            env.coordinator.cleanupPending = true
            env.coordinator.stop()
            assertEquals(1, env.coordinator.startCalls)
            env.coordinator.cleanupPending = false
            env.coordinator.start()
            runCurrent()
            assertEquals(2, env.coordinator.startCalls)
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(env.host.stopRequests.isEmpty())
        }

    @Test
    fun `matching pause receipt completes real coordinator without cancelling its own success`() =
        runTest {
            val env = newEnv()
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val intent = authority.begin(Mode.Proxy, 300_000, authority.snapshotAuthority())
            authority.transition(intent, com.poyka.ripdpi.data.runtime.state.PausePhase.Paused, null)
            val resumeReceipt = checkNotNull(authority.claimResume(intent, true))
            val store = AppliedRuntimeConfigurationStore(testRuntimeAppliedReceiptConsumer(authority))
            var attempt: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationAttempt? = null
            var applied: com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration? = null
            env.coordinator.readyReceipt = { session ->
                val next =
                    com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationAttempt(
                        session.runtimeId,
                        1,
                        Mode.Proxy,
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                        com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason.InitialStart,
                        originalIntent =
                            com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                                .Resume(intent, resumeReceipt),
                        catalogGeneration = 0,
                    )
                val receipt =
                    com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration(
                        next.runtimeId,
                        next.revision,
                        1_000,
                        Mode.Proxy,
                        next.requestedSelection,
                        next.requestedSelection,
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationDns("plain", "system"),
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationStrategy(false),
                        next.reason,
                    )
                check(
                    store.begin(
                        next,
                        RuntimeConfigurationIdentityFactory().capture(listOf("transport"), listOf("dns")),
                    ),
                )
                check(store.acknowledge(next, receipt, null))
                attempt = next
                applied = receipt
            }
            kotlinx.coroutines.withContext(
                PauseResumeAuthority(authority, intent) +
                    RuntimeCommandStartAuthority(
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                            .Resume(intent, resumeReceipt),
                    ),
            ) { env.coordinator.start() }
            assertNull(authority.snapshot())
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(0, env.coordinator.stopCalls)
            assertNull(authority.claimResume(intent, false))
            assertTrue(store.acknowledge(checkNotNull(attempt), checkNotNull(applied), null))
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertEquals(1, env.coordinator.startCalls)
            env.coordinator.stop()
        }

    @Test
    fun `resumed coordinator acknowledges a second configuration and rejects a newer stop`() =
        runTest {
            val env = newEnv()
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val intent = authority.begin(Mode.Proxy, 300_000, authority.snapshotAuthority())
            check(authority.transition(intent, com.poyka.ripdpi.data.runtime.state.PausePhase.Paused, null))
            val resumeReceipt = checkNotNull(authority.claimResume(intent, true))
            val store = AppliedRuntimeConfigurationStore(testRuntimeAppliedReceiptConsumer(authority))
            val lifecycle = RuntimeConfigurationLifecycle(store, RuntimeConfigurationIdentityFactory())
            val evidence =
                RuntimeStartEvidence.ProxySnapshot(
                    NativeRuntimeSnapshot("proxy", state = "running"),
                    com.poyka.ripdpi.core
                        .RipDpiProxyUIPreferences(),
                    emptyList(),
                    null,
                )
            env.coordinator.readyReceipt = { session ->
                val resolution = sampleResolution(Mode.Proxy)
                lifecycle.begin(session, resolution, "initial")
                lifecycle.ready(session, resolution, evidence, 1_000, null)
            }
            kotlinx.coroutines.withContext(
                PauseResumeAuthority(authority, intent) +
                    RuntimeCommandStartAuthority(
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                            .Resume(intent, resumeReceipt),
                    ),
            ) { env.coordinator.start() }
            val session = checkNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertNull(authority.snapshot())
            env.coordinator.revisionReceipt = { current, resolution ->
                lifecycle.begin(current, resolution, "network_handover")
                lifecycle.ready(current, resolution, evidence, 2_000, null)
            }
            assertTrue(session.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true })
            assertSame(session, env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(2L, store.lastConfirmed(Mode.Proxy)?.revision)
            assertEquals(ServiceStatus.Connected, env.coordinator.statusTransitions.last())
            assertEquals(0, env.coordinator.stopCalls)
            env.coordinator.revisionReceipt = { current, resolution ->
                lifecycle.begin(current, resolution, "network_handover")
                authority.reserveStop()
                lifecycle.ready(current, resolution, evidence, 3_000, null)
            }
            assertTrue(
                runCatching { session.reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) { true } }.isFailure,
            )
            assertEquals(2L, store.lastConfirmed(Mode.Proxy)?.revision)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(1, env.coordinator.stopCalls)
        }

    @Test
    fun `new stop after positive resume ACK wins before running publication`() =
        runTest {
            val env = newEnv()
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val intent = authority.begin(Mode.Proxy, 300_000, authority.snapshotAuthority())
            authority.transition(intent, com.poyka.ripdpi.data.runtime.state.PausePhase.Paused, null)
            val resumeReceipt = checkNotNull(authority.claimResume(intent, true))
            env.coordinator.readyReceipt = {
                check(
                    authority.claimActivation(
                        resumeReceipt,
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedUseIdentity(
                            "test-actual-resume",
                            1,
                            Mode.Proxy.preferenceValue,
                        ),
                    ),
                )
                check(
                    authority.acknowledgeApplied(
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                            .Resume(intent, resumeReceipt),
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedUseReceipt(
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeAppliedUseIdentity("test-actual-resume", 1, Mode.Proxy.preferenceValue),
                            emptyList(),
                            1,
                            checkNotNull(authority.states.value).profileUtility.catalogGeneration,
                            false,
                            "0".repeat(64),
                        ),
                    ),
                )
                authority.reserveStop()
            }
            kotlinx.coroutines.withContext(
                PauseResumeAuthority(authority, intent) +
                    RuntimeCommandStartAuthority(
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                            .Resume(intent, resumeReceipt),
                    ),
            ) { env.coordinator.start() }
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(env.coordinator.statusTransitions.contains(ServiceStatus.Connected))
            assertEquals(1, env.coordinator.stopCalls)
        }

    @Test
    fun `old resolved policy cannot adopt a newer committed catalog at acknowledgment`() =
        runTest {
            val env = newEnv()
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val original =
                com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                    .Activation(authority.reserveStart(Mode.Proxy))
            env.coordinator.captureIntent = { original }
            env.coordinator.catalogGeneration =
                { checkNotNull(authority.states.value).profileUtility.catalogGeneration }
            env.coordinator.beforeResolve = {
                authority.profileUtility.invalidateCatalog()
                authority.profileUtility.replaceCatalog(emptySet())
            }
            val store = AppliedRuntimeConfigurationStore(testRuntimeAppliedReceiptConsumer(authority))
            val lifecycle = RuntimeConfigurationLifecycle(store, RuntimeConfigurationIdentityFactory())
            env.coordinator.publicationGuard = lifecycle::publishIfCurrent
            env.coordinator.readySnapshot = NativeRuntimeSnapshot("proxy", state = "running")
            env.coordinator.readyReceipt =
                { session -> lifecycle.begin(session, sampleResolution(Mode.Proxy), "initial") }
            env.coordinator.completionReceipt = { session, resolution, evidence ->
                lifecycle.ready(session, resolution, evidence, 1_000, null)
            }
            env.coordinator.start()
            assertNull(store.lastConfirmed(Mode.Proxy))
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(env.coordinator.statusTransitions.contains(ServiceStatus.Connected))
            assertEquals(1, env.coordinator.stopCalls)
            assertTrue(checkNotNull(authority.states.value).profileUtility.acknowledged.isEmpty())
        }

    @Test
    fun `context free acknowledged startup publishes captured running intent once`() =
        runTest {
            val env = newEnv()
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val original =
                com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                    .Activation(authority.reserveStart(Mode.Proxy))
            env.coordinator.captureIntent = { original }
            val store = AppliedRuntimeConfigurationStore(testRuntimeAppliedReceiptConsumer(authority))
            val lifecycle = RuntimeConfigurationLifecycle(store, RuntimeConfigurationIdentityFactory())
            env.coordinator.publicationGuard = lifecycle::publishIfCurrent
            env.coordinator.readySnapshot = NativeRuntimeSnapshot("proxy", state = "running")
            env.coordinator.readyReceipt =
                { session -> lifecycle.begin(session, sampleResolution(Mode.Proxy), "initial") }
            env.coordinator.completionReceipt = { session, resolution, evidence ->
                lifecycle.ready(session, resolution, evidence, 1_000, null)
            }
            env.coordinator.start()
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(1, env.coordinator.statusTransitions.count { it == ServiceStatus.Connected })
            assertEquals(0, env.coordinator.stopCalls)
            assertEquals(1, checkNotNull(authority.states.value).profileUtility.acknowledged.size)
            env.coordinator.stop()
        }

    @Test
    fun `context free startup rejects newer stop after durable ACK`() =
        runTest {
            val env = newEnv()
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val original =
                com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                    .Activation(authority.reserveStart(Mode.Proxy))
            env.coordinator.captureIntent = { original }
            val store = AppliedRuntimeConfigurationStore(testRuntimeAppliedReceiptConsumer(authority))
            val lifecycle = RuntimeConfigurationLifecycle(store, RuntimeConfigurationIdentityFactory())
            env.coordinator.publicationGuard = lifecycle::publishIfCurrent
            env.coordinator.readySnapshot = NativeRuntimeSnapshot("proxy", state = "running")
            env.coordinator.readyReceipt =
                { session -> lifecycle.begin(session, sampleResolution(Mode.Proxy), "initial") }
            env.coordinator.completionReceipt = { session, resolution, evidence ->
                lifecycle.ready(session, resolution, evidence, 1_000, null)
                assertNotNull(store.lastConfirmed(Mode.Proxy))
                authority.reserveStop()
            }
            env.coordinator.start()
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(env.coordinator.statusTransitions.contains(ServiceStatus.Connected))
            assertEquals(1, env.coordinator.stopCalls)
        }

    @Test
    fun `new stop after real durable ACK rejects final registry and running publication`() =
        runTest {
            val env = newEnv()
            val authority =
                com.poyka.ripdpi.data
                    .testPauseAuthority()
            val intent = authority.begin(Mode.Proxy, 300_000, authority.snapshotAuthority())
            check(authority.transition(intent, com.poyka.ripdpi.data.runtime.state.PausePhase.Paused, null))
            val resumeReceipt = checkNotNull(authority.claimResume(intent, true))
            val store = AppliedRuntimeConfigurationStore(testRuntimeAppliedReceiptConsumer(authority))
            val lifecycle = RuntimeConfigurationLifecycle(store, RuntimeConfigurationIdentityFactory())
            env.coordinator.publicationGuard = lifecycle::publishIfCurrent
            env.coordinator.readySnapshot = NativeRuntimeSnapshot("proxy", state = "running")
            env.coordinator.readyReceipt =
                { session -> lifecycle.begin(session, sampleResolution(Mode.Proxy), "initial") }
            env.coordinator.completionReceipt = { session, resolution, evidence ->
                lifecycle.ready(session, resolution, evidence, 1_000, null)
                assertNotNull(store.lastConfirmed(Mode.Proxy))
                assertNull(authority.snapshot())
                authority.reserveStop()
            }
            kotlinx.coroutines.withContext(
                PauseResumeAuthority(authority, intent) +
                    RuntimeCommandStartAuthority(
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                            .Resume(intent, resumeReceipt),
                    ),
            ) { env.coordinator.start() }
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(env.coordinator.statusTransitions.contains(ServiceStatus.Connected))
            assertEquals(1, env.coordinator.stopCalls)
        }

    @Test
    fun `failed durable resume acknowledgment retains intent and cleans native startup`() =
        runTest {
            val env = newEnv()
            var diskState: com.poyka.ripdpi.data.runtime.state.PauseAuthorityState? = null
            var fail = false
            val authority =
                com.poyka.ripdpi.data.runtime
                    .PauseIntentAuthority(
                        object : com.poyka.ripdpi.data.runtime.PauseAuthorityPersistence {
                            override fun read() = diskState

                            override fun commit(state: com.poyka.ripdpi.data.runtime.state.PauseAuthorityState) {
                                check(!fail)
                                diskState = state
                            }
                        },
                        object : com.poyka.ripdpi.data.runtime.PauseClock {
                            override fun read() =
                                com.poyka.ripdpi.data.runtime.state
                                    .PauseClockReading(1_800_000_000_000, 10_000, 7)
                        },
                        com.poyka.ripdpi.data.runtime
                            .RuntimeIntentLinearizer(),
                    ).apply { initializeAfterMigration() }
            val intent = authority.begin(Mode.Proxy, 300_000, authority.snapshotAuthority())
            authority.transition(intent, com.poyka.ripdpi.data.runtime.state.PausePhase.Paused, null)
            val resumeReceipt = checkNotNull(authority.claimResume(intent, true))
            val consumer = testRuntimeAppliedReceiptConsumer(authority)
            env.coordinator.readyReceipt = { session ->
                val attempt =
                    com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationAttempt(
                        session.runtimeId,
                        1,
                        Mode.Proxy,
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                        com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason.InitialStart,
                        originalIntent =
                            com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                                .Resume(intent, resumeReceipt),
                        catalogGeneration = 0,
                    )
                consumer.bind(
                    attempt,
                    RuntimeConfigurationIdentityFactory().capture(listOf("transport"), listOf("dns")),
                )
                fail = true
                consumer.acknowledge(
                    attempt,
                    com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration(
                        attempt.runtimeId,
                        attempt.revision,
                        1_000,
                        attempt.mode,
                        attempt.requestedSelection,
                        attempt.requestedSelection,
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationDns("plain", "system"),
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationStrategy(false),
                        attempt.reason,
                    ),
                    null,
                )
            }
            kotlinx.coroutines.withContext(
                PauseResumeAuthority(authority, intent) +
                    RuntimeCommandStartAuthority(
                        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                            .Resume(intent, resumeReceipt),
                    ),
            ) { env.coordinator.start() }
            assertEquals(
                intent.copy(phase = com.poyka.ripdpi.data.runtime.state.PausePhase.Resuming),
                authority.snapshot(),
            )
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertFalse(env.coordinator.statusTransitions.contains(ServiceStatus.Connected))
            assertEquals(1, env.coordinator.stopCalls)
        }
}

@Suppress("UnusedParameter")
private fun TestScope.newEnv(
    fingerprint: NetworkFingerprint? = sampleFingerprint(),
    selectorListeners: Set<SelectorRuntimeLifecycleListener> = emptySet(),
    observationMonitor: NetworkHandoverMonitor? = null,
): Env {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val host = TestProxyServiceHost(backgroundScope)
    val resolver = TestConnectionPolicyResolver(sampleResolution(mode = Mode.Proxy))
    val runtimeRegistry = DefaultServiceRuntimeRegistry()
    val handoverMonitor = TestNetworkHandoverMonitor()
    val handoverEvents = TestPolicyHandoverEventStore()
    val rememberedStore = TestRememberedNetworkPolicyStore()
    val clock = TestServiceClock(now = 1_000L)
    val coordinator =
        TestCoordinator(
            host = host,
            resolver = resolver,
            runtimeRegistry = runtimeRegistry,
            rememberedStore = rememberedStore,
            handoverMonitor = observationMonitor ?: handoverMonitor,
            handoverEvents = handoverEvents,
            permissionWatchdog = TestPermissionWatchdog(),
            dispatcher = dispatcher,
            clock = clock,
            selectorListeners = selectorListeners,
        )
    return Env(
        coordinator = coordinator,
        host = host,
        runtimeRegistry = runtimeRegistry,
        handoverMonitor = handoverMonitor,
        handoverEvents = handoverEvents,
        rememberedStore = rememberedStore,
        clock = clock,
    )
}

private data class Env(
    val coordinator: TestCoordinator,
    val host: TestProxyServiceHost,
    val runtimeRegistry: ServiceRuntimeRegistry,
    val handoverMonitor: TestNetworkHandoverMonitor,
    val handoverEvents: TestPolicyHandoverEventStore,
    val rememberedStore: TestRememberedNetworkPolicyStore,
    val clock: TestServiceClock,
)

@OptIn(ExperimentalCoroutinesApi::class)
private class TestCoordinator(
    host: ServiceCoordinatorHost,
    resolver: ConnectionPolicyResolver,
    runtimeRegistry: ServiceRuntimeRegistry,
    rememberedStore: TestRememberedNetworkPolicyStore,
    handoverMonitor: NetworkHandoverMonitor,
    handoverEvents: TestPolicyHandoverEventStore,
    permissionWatchdog: PermissionWatchdog,
    dispatcher: kotlinx.coroutines.test.TestDispatcher,
    clock: TestServiceClock,
    selectorListeners: Set<SelectorRuntimeLifecycleListener> = emptySet(),
) : BaseServiceRuntimeCoordinator<ProxyRuntimeSession>(
        mode = Mode.Proxy,
        host = host,
        ioDispatcher = dispatcher,
        clock = clock,
        selectorListeners = selectorListeners,
        environment =
            ServiceRuntimeEnvironment(
                connectionPolicyResolver = resolver,
                serviceRuntimeRegistry = runtimeRegistry,
                rememberedNetworkPolicyStore = rememberedStore,
                networkHandoverMonitor = handoverMonitor,
                policyHandoverEventStore = handoverEvents,
                permissionWatchdog = permissionWatchdog,
            ),
    ) {
    /** Failure callbacks bound at runtime start, the way supervisor exit handlers are installed. */
    val installedFailureCallbacks = mutableListOf<(FailureReason?) -> Unit>()

    /** Engine-death callbacks bound at runtime start; they keep the barrier while [retainsBarrierOnEngineFailure]. */
    val installedEngineFailureCallbacks = mutableListOf<(FailureReason) -> Unit>()
    var retainsBarrierOnEngineFailure: Boolean = false

    override suspend fun shouldRetainBarrierOnEngineFailure(): Boolean = retainsBarrierOnEngineFailure

    val reportedCallbackFailures = mutableListOf<FailureReason>()

    override suspend fun beforeCallbackFailureStop() {
        stopLifecycleEvents += "callback_barrier"
    }

    private val fixtureAuthority =
        com.poyka.ripdpi.data
            .testPauseAuthority()
    var captureIntent: () -> com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent = {
        com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
            .Activation(fixtureAuthority.reserveStart(Mode.Proxy))
    }

    /** A fixture user command captures one checked receipt before the real coordinator suspends. */
    suspend fun start() {
        val original =
            kotlinx.coroutines.currentCoroutineContext()[RuntimeCommandStartAuthority]?.original ?: captureIntent()
        kotlinx.coroutines.withContext(RuntimeCommandStartAuthority(original)) { super.start(null) }
    }

    suspend fun start(stopSelfStartId: Int) {
        val original =
            kotlinx.coroutines.currentCoroutineContext()[RuntimeCommandStartAuthority]?.original ?: captureIntent()
        kotlinx.coroutines.withContext(RuntimeCommandStartAuthority(original)) { super.start(stopSelfStartId) }
    }

    var publicationGuard: (ProxyRuntimeSession, () -> Unit) -> Boolean = { _, publish ->
        publish()
        true
    }
    var catalogGeneration: () -> Long = { 0 }
    var initialProxyPreferences: RipDpiProxyPreferences =
        com.poyka.ripdpi.core
            .RipDpiProxyUIPreferences()
    var beforeResolve: () -> Unit = {}
    var failOnStart: Boolean = false
    var failOnStop: Boolean = false
    var cleanupPending: Boolean = false
    var stopGate: CompletableDeferred<Unit>? = null
    var startCalls: Int = 0
    var stopCalls: Int = 0
    var restartCalls: Int = 0
    var handoverFailuresRemaining: Int = 0
    var handoverTimeoutsRemaining: Int = 0
    var handoverRestartGate: CompletableDeferred<Unit>? = null
    var handoverRetainGate: CompletableDeferred<Unit>? = null
    var handoverRetainCalls: Int = 0
    var handoverRetainResult: Boolean = false
    var finalTelemetryFailuresRemaining: Int = 0
    var finalTelemetryCalls: Int = 0
    var cancelFinalTelemetry: Boolean = false
    var readySnapshot: NativeRuntimeSnapshot = NativeRuntimeSnapshot(source = "proxy")
    var rememberedPolicy: com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity? = null
    var publishEvidenceGate: CompletableDeferred<Unit>? = null
    var readyReceipt: (suspend (ProxyRuntimeSession) -> Unit)? = null
    var completionReceipt: (
        (
            ProxyRuntimeSession,
            ConnectionPolicyResolution,
            RuntimeStartEvidence,
        ) -> Unit
    )? = null
    var revisionReceipt: (suspend (ProxyRuntimeSession, ConnectionPolicyResolution) -> Unit)? = null
    var publishedEvidence: RuntimeStartEvidence? = null
    var publishedRuntimeId: String? = null
    val handoverResolutionGates = mutableMapOf<String, CompletableDeferred<Unit>>()
    val statusTransitions = mutableListOf<ServiceStatus>()
    val startLifecycleEvents = mutableListOf<String>()
    val stopLifecycleEvents = mutableListOf<String>()

    override suspend fun reloadResolvedRuntime(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        appliedAt: Long,
    ) = restartAfterHandover(session, resolution, appliedAt)

    override val runtimeHooks: ServiceRuntimeModeHooks<ProxyRuntimeSession> =
        ServiceRuntimeModeHooks(
            serviceLabel = "test",
            startHooks =
                ServiceRuntimeStartHooks(
                    createRuntimeSession = ::createRuntimeSession,
                    resolveInitialConnectionPolicy = ::resolveInitialConnectionPolicy,
                    applyActiveConnectionPolicy = ::applyActiveConnectionPolicy,
                    startResolvedRuntime = ::startResolvedRuntime,
                    evidencePublication =
                        com.poyka.ripdpi.service.runtime.coordinator.RuntimeStartEvidencePublication(
                            publish = ::publishRuntimeStartEvidence,
                            publishCaptured = { session, publish -> publicationGuard(session, publish) },
                            complete = {
                                session,
                                resolution,
                                evidence,
                                ->
                                completionReceipt?.invoke(session, resolution, evidence)
                            },
                        ),
                    startModeTelemetryUpdates = ::startModeTelemetryUpdates,
                ),
            stopHooks =
                ServiceRuntimeStopHooks(
                    captureFinalTelemetry = ::captureFinalTelemetry,
                    stopModeRuntime = ::stopModeRuntime,
                ),
            handoverHooks =
                ServiceRuntimeHandoverHooks(
                    resolveConnectionPolicy = ::resolveHandoverConnectionPolicy,
                    restartAfterHandover = ::restartAfterHandover,
                    classifyFailure = ::classifyHandoverFailure,
                    retainFailClosedAfterExhaustion = ::retainFailClosedAfterExhaustion,
                ),
            statusHooks =
                ServiceRuntimeStatusHooks(
                    publishConnected = { updateStatus(ServiceStatus.Connected, null) },
                    reportConnected = {},
                    updateStatus = ::updateStatus,
                    classifyStartupFailure = ::classifyStartupFailure,
                    reportCallbackFailure = { reportedCallbackFailures += it },
                ),
        )

    private fun createRuntimeSession(): ProxyRuntimeSession = ProxyRuntimeSession()

    private suspend fun resolveInitialConnectionPolicy(): ConnectionPolicyResolution {
        val capturedCatalog = catalogGeneration()
        beforeResolve()
        return sampleResolution(mode = Mode.Proxy, proxyPreferences = initialProxyPreferences).copy(
            matchedNetworkPolicy = rememberedPolicy,
            catalogGeneration = capturedCatalog,
        )
    }

    @Suppress("UnusedParameter")
    private suspend fun resolveHandoverConnectionPolicy(
        fingerprint: NetworkFingerprint,
        handoverClassification: String,
    ): ConnectionPolicyResolution {
        handoverResolutionGates[fingerprint.scopeKey()]?.await()
        return sampleResolution(mode = Mode.Proxy, policySignature = "handover")
    }

    private fun applyActiveConnectionPolicy(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        restartReason: String,
        appliedAt: Long,
    ) {
        val policy = resolution.appliedPolicy ?: return
        session.updateActiveConnectionPolicy(
            ActiveConnectionPolicy(
                mode = Mode.Proxy,
                policy = policy,
                matchedPolicy = resolution.matchedNetworkPolicy,
                usedRememberedPolicy = resolution.matchedNetworkPolicy != null,
                fingerprintHash = resolution.fingerprintHash,
                policySignature = resolution.policySignature,
                appliedAt = appliedAt,
                restartReason = restartReason,
                handoverClassification = resolution.handoverClassification,
            ),
        )
    }

    @Suppress("UnusedParameter")
    private suspend fun startResolvedRuntime(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
    ): RuntimeStartEvidence {
        startLifecycleEvents += "runtime_start"
        startCalls += 1
        installedFailureCallbacks += { reason -> failAndStopFromCallback(session.runtimeId, reason) }
        installedEngineFailureCallbacks += { reason ->
            failAndStopFromCallback(session.runtimeId, reason, engineFailure = true)
        }
        if (failOnStart) {
            error("boom")
        }
        return RuntimeStartEvidence.ProxySnapshot(
            readySnapshot,
            effectivePreferences =
                com.poyka.ripdpi.core
                    .RipDpiProxyUIPreferences(),
            consumedUpstreams = emptyList(),
            requestedWarpPatch = null,
        )
    }

    @Suppress("UnusedParameter")
    private suspend fun publishRuntimeStartEvidence(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        evidence: RuntimeStartEvidence,
    ) {
        publishEvidenceGate?.await()
        publishedRuntimeId = session.runtimeId
        publishedEvidence = evidence
        readyReceipt?.invoke(session)
        startLifecycleEvents += "publish_evidence:${session.runtimeId}"
    }

    @Suppress("UnusedParameter")
    private suspend fun stopModeRuntime(skipRuntimeShutdown: Boolean) {
        stopLifecycleEvents += "runtime_stop"
        stopCalls += 1
        if (cleanupPending) throw RuntimeCleanupPendingException()
        if (failOnStop) error("stop failed")
        stopGate?.await()
    }

    private suspend fun captureFinalTelemetry() {
        finalTelemetryCalls += 1
        stopLifecycleEvents += "final_telemetry"
        if (cancelFinalTelemetry) throw CancellationException("cancel final telemetry")
        if (finalTelemetryFailuresRemaining > 0) {
            finalTelemetryFailuresRemaining -= 1
            error("final telemetry failed")
        }
    }

    @Suppress("UnusedParameter")
    private fun startModeTelemetryUpdates(replaceTelemetryJob: TelemetryJobReplacer) = Unit

    private suspend fun restartAfterHandover(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        appliedAt: Long,
    ) {
        restartCalls += 1
        if (handoverFailuresRemaining > 0) {
            handoverFailuresRemaining -= 1
            error("handover boom")
        }
        if (handoverTimeoutsRemaining > 0) {
            handoverTimeoutsRemaining -= 1
            withTimeout(1L) { awaitCancellation() }
        }
        handoverRestartGate?.await()
        revisionReceipt?.invoke(session, resolution)
        applyActiveConnectionPolicy(
            session = session,
            resolution = resolution,
            restartReason = "handover",
            appliedAt = appliedAt,
        )
    }

    private suspend fun retainFailClosedAfterExhaustion(): Boolean {
        handoverRetainCalls += 1
        handoverRetainGate?.await()
        return handoverRetainResult
    }

    suspend fun failAndStopWithBeforeFinalizationFailure(failure: Throwable): RuntimeStopOutcome =
        failAndStopRuntime(
            failureReason = FailureReason.NativeError("terminal failure"),
            beforeStopFinalization = { throw failure },
        )

    @Suppress("UnusedParameter")
    private fun updateStatus(
        newStatus: ServiceStatus,
        failureReason: FailureReason?,
    ) {
        status = newStatus
        statusTransitions += newStatus
        startLifecycleEvents += "status:$newStatus"
    }

    private fun classifyStartupFailure(error: Exception): FailureReason = FailureReason.Unexpected(error)

    private fun classifyHandoverFailure(error: Exception): FailureReason = FailureReason.Unexpected(error)
}

private class StartupHandoverMonitor(
    scope: kotlinx.coroutines.CoroutineScope,
    initialFingerprint: NetworkFingerprint,
    clock: () -> Long,
) : NetworkHandoverMonitor {
    private var fingerprint = initialFingerprint
    private val changes = MutableStateFlow(0L)
    private val observation =
        observeNetworkHandoverEvents(
            signals = changes.map { Unit },
            captureFingerprint = { fingerprint },
            debounceMs = 0L,
            clock = clock,
        )
    override val events = observation.shareIn(scope, SharingStarted.WhileSubscribed(), replay = 0)

    override fun observe() = observation

    fun update(replacement: NetworkFingerprint) {
        fingerprint = replacement
        changes.value += 1L
    }
}
