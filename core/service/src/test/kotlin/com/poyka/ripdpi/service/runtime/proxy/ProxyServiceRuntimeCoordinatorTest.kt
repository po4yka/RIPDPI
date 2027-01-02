package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.core.ProxyRuntimeConfig
import com.poyka.ripdpi.core.RipDpiProtocolConfig
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyFactory
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.core.awgConfigOrNull
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.NetworkHandoverStates
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.warp.WarpRouteModeRules
import com.poyka.ripdpi.service.lifecycle.command.TestRuntimeCommandSource
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellDelegate
import com.poyka.ripdpi.service.platform.network.NetworkHandoverEvent
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.AppliedRuntimeConfigurationStore
import com.poyka.ripdpi.service.policy.applied.testRuntimeAppliedReceiptConsumer
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.supervisor.RelayActiveProbeResult
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationReceipt
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationRecorder
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.session.DefaultServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelection
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.testsupport.NoOpRipDpiAmneziaWgFactory
import com.poyka.ripdpi.service.testsupport.NoOpRipDpiAmneziaWgRuntime
import com.poyka.ripdpi.service.testsupport.TestAmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestConnectionPolicyResolver
import com.poyka.ripdpi.service.testsupport.TestNaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestNativeNetworkSnapshotProvider
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestNetworkHandoverMonitor
import com.poyka.ripdpi.service.testsupport.TestPermissionWatchdog
import com.poyka.ripdpi.service.testsupport.TestPolicyHandoverEventStore
import com.poyka.ripdpi.service.testsupport.TestProxyRuntime
import com.poyka.ripdpi.service.testsupport.TestProxyServiceHost
import com.poyka.ripdpi.service.testsupport.TestRelayCredentialStore
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestRelayRuntime
import com.poyka.ripdpi.service.testsupport.TestRememberedNetworkPolicyStore
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestScreenStateObserver
import com.poyka.ripdpi.service.testsupport.TestSelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.TestServiceStateStore
import com.poyka.ripdpi.service.testsupport.TestTelemetryFingerprintHasher
import com.poyka.ripdpi.service.testsupport.TestUpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestWarpRuntime
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleResolution
import com.poyka.ripdpi.service.testsupport.testAutolearnActivationReceiptPublisher
import com.poyka.ripdpi.service.testsupport.testShellIntentCallbacks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyServiceStartupCancellationTest {
    @Test
    fun `cancelled WARP readiness stops and joins owned runtime without patch or configuration ACK`() =
        runTest {
            val readiness = CompletableDeferred<Unit>()
            val entered = CompletableDeferred<Unit>()
            val settings =
                com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setWarpEnabled(true)
                    .build()
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.Proxy,
                                settings = settings,
                                proxyPreferences = RipDpiProxyUIPreferences(warp = RipDpiWarpConfig(enabled = true)),
                            ),
                        ),
                    warpRuntimeFactory = { events ->
                        TestWarpRuntime(events).apply {
                            beforeReady =
                                {
                                    entered.complete(Unit)
                                    readiness.await()
                                }
                        }
                    },
                )
            val acks = mutableListOf<com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                env.configurations.applications.collect { applications ->
                    val it = (applications[Mode.Proxy] as? RuntimeConfigurationApplication.Applied)?.configuration
                    if (it != null) {
                        acks += it
                    }
                }
            }
            val arbiter =
                ServiceIntentArbiter(
                    env.commands.authority,
                )
            val receipt = env.commands.authority.reserveStart(Mode.Proxy)
            val generation = checkNotNull(arbiter.dispatchExplicit(receipt)).processGeneration
            val shell =
                ServiceShellDelegate(
                    serviceScope = backgroundScope,
                    serviceIntentArbiter = arbiter,
                    serviceLabel = "proxy",
                    onStart = { env.startCaptured() },
                    onStop = { _, _ -> env.coordinator.stop() },
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                    intentCallbacks =
                        testShellIntentCallbacks {
                            arbiter.durableReference()
                        },
                )
            shell.onStartCommand(
                com.poyka.ripdpi.data.status.startAction,
                1,
                explicitUserIntentGeneration = generation,
                durableReference = receipt.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                        .Activation(receipt),
                stopSnapshot = null,
            )
            runCurrent()
            assertTrue(entered.isCompleted)
            assertTrue(arbiter.cancelIfCurrent(generation))
            runCurrent()
            readiness.complete(Unit)
            runCurrent()
            assertEquals(1, env.warpFactory.lastRuntime.stopCount)
            assertTrue(acks.isEmpty())
            assertTrue(env.factory.runtimes.isEmpty())
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun `post readiness cancellation during Room publication emits zero configuration ACKs and cleans owned startup`() =
        runTest {
            val enteredPublication = CompletableDeferred<Unit>()
            val finishPublication = CompletableDeferred<Unit>()
            val env =
                newEnv(
                    activationRecorder =
                        AutolearnActivationRecorder {
                            enteredPublication.complete(Unit)
                            finishPublication.await()
                        },
                )
            val acknowledgments = mutableListOf<com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                env.configurations.applications.collect { applications ->
                    val it = (applications[Mode.Proxy] as? RuntimeConfigurationApplication.Applied)?.configuration
                    if (it != null) {
                        acknowledgments += it
                    }
                }
            }
            val arbiter =
                ServiceIntentArbiter(
                    env.commands.authority,
                )
            val receipt = env.commands.authority.reserveStart(Mode.Proxy)
            val generation = checkNotNull(arbiter.dispatchExplicit(receipt)).processGeneration
            val shell =
                ServiceShellDelegate(
                    serviceScope = backgroundScope,
                    serviceIntentArbiter = arbiter,
                    serviceLabel = "proxy",
                    onStart = { env.startCaptured() },
                    onStop = { _, _ -> env.coordinator.stop() },
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                    intentCallbacks =
                        testShellIntentCallbacks {
                            arbiter.durableReference()
                        },
                )
            shell.onStartCommand(
                com.poyka.ripdpi.data.status.startAction,
                1,
                explicitUserIntentGeneration = generation,
                durableReference = receipt.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                        .Activation(receipt),
                stopSnapshot = null,
            )
            runCurrent()
            assertTrue(enteredPublication.isCompleted)
            assertTrue(acknowledgments.isEmpty())
            assertTrue(arbiter.cancelIfCurrent(generation))
            runCurrent()
            finishPublication.complete(Unit)
            runCurrent()
            assertTrue(env.factory.lastRuntime.stopCount > 0)
            assertTrue(acknowledgments.isEmpty())
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })
            assertTrue(
                env.configurations.applications.value[Mode.Proxy] !is RuntimeConfigurationApplication.Applied,
            )
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            val manual = arbiter.userStart({ arbiter.captureExplicitUserIntentGeneration() }, { true })
            assertTrue(!arbiter.cancelIfCurrent(generation))
            assertEquals(manual, arbiter.captureExplicitUserIntentGeneration())
        }

    @Test
    fun `expired explicit intent cancels suspended native readiness and cannot publish late applied or Connected`() =
        runTest {
            val readiness = CompletableDeferred<Unit>()
            val entered = CompletableDeferred<Unit>()
            val env =
                newEnv(runtimeFactory = { events ->
                    TestProxyRuntime(events).apply {
                        beforeReady = {
                            entered.complete(Unit)
                            readiness.await()
                        }
                    }
                })
            val arbiter =
                ServiceIntentArbiter(
                    env.commands.authority,
                )
            val receipt = env.commands.authority.reserveStart(Mode.Proxy)
            val generation = checkNotNull(arbiter.dispatchExplicit(receipt)).processGeneration
            val shell =
                ServiceShellDelegate(
                    serviceScope = backgroundScope,
                    serviceIntentArbiter = arbiter,
                    serviceLabel = "proxy",
                    onStart = { env.startCaptured() },
                    onStop = { _, _ -> env.coordinator.stop() },
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                    intentCallbacks =
                        testShellIntentCallbacks {
                            arbiter.durableReference()
                        },
                )
            shell.onStartCommand(
                com.poyka.ripdpi.data.status.startAction,
                1,
                explicitUserIntentGeneration = generation,
                durableReference = receipt.authority,
                activation =
                    com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
                        .Activation(receipt),
                stopSnapshot = null,
            )
            runCurrent()
            assertTrue(entered.isCompleted)
            assertTrue(arbiter.cancelIfCurrent(generation))
            runCurrent()
            readiness.complete(Unit)
            runCurrent()
            assertTrue(env.factory.lastRuntime.stopCount > 0)
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })
            assertTrue(
                env.configurations.applications.value[Mode.Proxy] !is RuntimeConfigurationApplication.Applied,
            )
            assertTrue(env.autolearnReceipts.isEmpty())
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyServiceRuntimeCoordinatorTest {
    @Test
    fun successfulStartPublishesRunningState() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Running to Mode.Proxy, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertTrue(env.configurations.applications.value[Mode.Proxy] is RuntimeConfigurationApplication.Applied)
            assertEquals(1, env.factory.runtimes.size)
            assertEquals("running", env.store.telemetry.value.proxyTelemetry.state)
            assertEquals(RuntimeTelemetryState.Snapshot, env.store.telemetry.value.proxyTelemetryStatus.state)
            assertEquals(1, env.autolearnReceipts.size)
        }

    @Test
    fun destinationRoutingResolutionFailureStopsFailedService() =
        runTest {
            val env = newEnv()
            env.startCaptured()
            runCurrent()
            env.resolver.enqueueFailure(IOException("routing policy unavailable"))

            advanceTimeBy(5_000L)
            repeat(3) { runCurrent() }

            assertEquals(1, env.factory.lastRuntime.stopCount)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(1, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun receiptPersistenceFailureDoesNotBlockConnectedState() =
        runTest {
            val env =
                newEnv(
                    activationRecorder = AutolearnActivationRecorder { error("database unavailable") },
                )

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Running to Mode.Proxy, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(RuntimeTelemetryState.Snapshot, env.store.telemetry.value.proxyTelemetryStatus.state)
        }

    @Test
    fun successfulStartRunsWarpBeforeProxyWhenWarpRoutingEnabled() =
        runTest {
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.Proxy,
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        warp =
                                            RipDpiWarpConfig(
                                                enabled = true,
                                                routeMode = WarpRouteModeRules,
                                                routeHosts = "example.com",
                                            ),
                                    ),
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()

            assertEquals(listOf("warp:start", "proxy:start"), env.events.take(2))
            assertEquals(1, env.warpFactory.runtimes.size)
            assertEquals(1, env.factory.runtimes.size)
            val listenerCredentials =
                requireNotNull(
                    env.warpFactory.lastRuntime.lastConfig
                        ?.localSocksAuth,
                )
            val effectivePreferences = env.factory.lastRuntime.lastPreferences as RipDpiProxyUIPreferences
            assertEquals(listenerCredentials, effectivePreferences.warp.localSocksAuth)
        }

    @Test
    fun commandLineStartIsRefusedWhileAServerIsEnabled() =
        runTest {
            val commandLine = RipDpiProxyCmdPreferences("--port 1081")
            val none =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setRelayEnabled(false)
                    .setWarpEnabled(false)
                    .build()
            val relay =
                none
                    .toBuilder()
                    .setRelayEnabled(true)
                    .setRelayKind("trojan")
                    .build()
            val warp = none.toBuilder().setWarpEnabled(true).build()

            for (settings in listOf(relay, warp)) {
                val env =
                    newEnv(resolutions = listOf(sampleResolution(settings = settings, proxyPreferences = commandLine)))

                env.startCaptured()
                runCurrent()

                assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
                val failure = env.store.eventHistory.single() as ServiceEvent.Failed
                assertTrue(failure.reason is FailureReason.RelayConfigRejected)
                assertTrue(env.factory.runtimes.isEmpty())
            }

            val env = newEnv(resolutions = listOf(sampleResolution(settings = none, proxyPreferences = commandLine)))
            env.startCaptured()
            runCurrent()
            assertEquals(1, env.factory.runtimes.size)
        }

    @Test
    fun awgEgressTakesPrecedenceOverRelayAndWarp() =
        runTest {
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.Proxy,
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        protocols = RipDpiProtocolConfig(udpAssociateEnabled = false),
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = RelayKindVlessReality,
                                                profileId = "relay-profile",
                                            ),
                                        warp =
                                            RipDpiWarpConfig(
                                                enabled = true,
                                                routeMode = WarpRouteModeRules,
                                                routeHosts = "example.com",
                                            ),
                                        awg = sampleAwgRequest(),
                                    ),
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()

            assertTrue(env.events.contains("awg:start"))
            assertTrue(env.events.contains("proxy:start"))
            assertEquals(0, env.relayFactory.runtimes.size)
            assertEquals(0, env.warpFactory.runtimes.size)
            assertEquals(1, env.awgFactory.runtimes.size)
            assertEquals(1, env.factory.runtimes.size)
            assertNull(
                env.factory.lastRuntime.lastPreferences
                    ?.relayConfigOrNull(),
            )
            assertNull(
                env.factory.lastRuntime.lastPreferences
                    ?.awgConfigOrNull(),
            )
            val effectivePreferences = env.factory.lastRuntime.lastPreferences as RipDpiProxyUIPreferences
            assertEquals(10808, effectivePreferences.warp.localSocksPort)
            val listenerCredentials =
                requireNotNull(
                    env.awgFactory.lastRuntime.lastConfig
                        ?.localSocksAuth,
                )
            assertEquals(listenerCredentials, effectivePreferences.warp.localSocksAuth)
        }

    @Test
    fun awgEgressExitFailsAndHaltsProxyService() =
        runTest {
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.Proxy,
                                proxyPreferences = RipDpiProxyUIPreferences(awg = sampleAwgRequest()),
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()
            env.awgFactory.runtimes
                .single()
                .complete(17)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun relayExitHaltsProxyService() =
        runTest {
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.Proxy,
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        protocols = RipDpiProtocolConfig(udpAssociateEnabled = false),
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = RelayKindVlessReality,
                                                profileId = "relay-profile",
                                            ),
                                    ),
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()
            env.relayFactory.lastRuntime.complete(17)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(
                FailureReason.NativeError("Relay exited with code 17"),
                env.store.eventHistory
                    .filterIsInstance<ServiceEvent.Failed>()
                    .last()
                    .reason,
            )
            assertEquals(1, env.factory.lastRuntime.stopCount)
        }

    @Test
    fun relayStartInProxyModeDoesNotProbeEgress() =
        runTest {
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.Proxy,
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        protocols = RipDpiProtocolConfig(udpAssociateEnabled = false),
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = RelayKindVlessReality,
                                                profileId = "relay-profile",
                                            ),
                                    ),
                            ),
                        ),
                )

            env.startCaptured()
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Running to Mode.Proxy, env.store.status.value)
            assertTrue(env.store.eventHistory.none { it is ServiceEvent.Failed })
            assertEquals(0, env.relayFactory.lastRuntime.stopCount)
        }

    @Test
    fun duplicateStartIsIgnored() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            env.startCaptured()
            runCurrent()

            assertEquals(1, env.factory.runtimes.size)
            assertEquals(1, env.resolver.calls.size)
        }

    @Test
    fun startupFailureBeforeReadyEmitsFailureAndHalts() =
        runTest {
            val env =
                newEnv(
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).apply { startFailure = IOException("proxy boom") }
                    },
                )

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
            assertTrue(env.store.eventHistory.single() is ServiceEvent.Failed)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
            assertEquals(0, env.factory.lastRuntime.stopCount)
        }

    @Test
    fun nonZeroProxyExitEmitsFailureThenStops() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()
            env.factory.lastRuntime.complete(17)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun explicitStopIsIdempotent() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()

            val runtime = env.factory.lastRuntime
            env.coordinator.stop()
            env.coordinator.stop()
            runCurrent()

            assertEquals(1, runtime.stopCount)
            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
        }

    @Test
    fun handoverRestartPublishesPolicyEvent() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint =
                sampleFingerprint(dnsServers = listOf("8.8.8.8")).copy(
                    networkValidated = false,
                    captivePortalDetected = false,
                )
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.Proxy, policySignature = "initial"),
                            sampleResolution(mode = Mode.Proxy, policySignature = "handover"),
                        ),
                )

            env.startCaptured()
            runCurrent()
            val firstRuntime = env.factory.lastRuntime

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "link_refresh",
                    occurredAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertEquals(2, env.factory.runtimes.size)
            assertEquals(1, firstRuntime.stopCount)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.RuntimeReady, env.store.telemetry.value.networkHandoverState)
            assertTrue(
                env.handoverEvents.published
                    .single()
                    .deliveryId
                    .startsWith("policy-handover:"),
            )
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
            assertEquals(listOf(1L, 2L), env.autolearnReceipts.map { it.generation })
        }

    @Test
    fun handoverFailureEmitsFailedStatusAndHalts() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            var callCount = 0
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.Proxy, policySignature = "initial"),
                            sampleResolution(mode = Mode.Proxy, policySignature = "handover"),
                        ),
                    runtimeFactory = { events ->
                        callCount += 1
                        if (callCount > 1) {
                            TestProxyRuntime(events).apply { startFailure = IOException("restart boom") }
                        } else {
                            TestProxyRuntime(events)
                        }
                    },
                )

            env.startCaptured()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "link_refresh",
                    occurredAt = 2_000L,
                ),
            )
            // Exhaust exponential backoff retries: 2s + 4s + 8s + 16s = 30s
            advanceTimeBy(31_000L)
            repeat(5) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
        }

    @Test
    fun incompleteProxyStopPreventsReplacementSession() =
        runTest {
            val env = buildStaleReplacementEnv()

            env.startCaptured()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = env.initialFingerprint,
                    currentFingerprint = env.newFingerprint,
                    classification = "link_refresh",
                    occurredAt = 2_000L,
                ),
            )
            advanceTimeBy(5_000L)
            repeat(4) { runCurrent() }

            env.oldRuntime.complete(17)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
            assertEquals(1, env.oldRuntime.stopCount)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun handoverRestartStopsSupersededWarpRuntimeExactlyOnce() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.Proxy,
                                policySignature = "initial",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        warp =
                                            RipDpiWarpConfig(
                                                enabled = true,
                                                routeMode = WarpRouteModeRules,
                                                routeHosts = "example.com",
                                            ),
                                    ),
                            ),
                            sampleResolution(
                                mode = Mode.Proxy,
                                policySignature = "handover",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        warp =
                                            RipDpiWarpConfig(
                                                enabled = true,
                                                routeMode = WarpRouteModeRules,
                                                routeHosts = "example.com",
                                            ),
                                    ),
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            repeat(4) { runCurrent() }

            assertEquals(2, env.warpFactory.runtimes.size)
            assertEquals(1, env.warpFactory.runtimes[0].stopCount)
            assertEquals(0, env.warpFactory.runtimes[1].stopCount)
            assertEquals(2, env.factory.runtimes.size)
            assertEquals(1, env.factory.runtimes[0].stopCount)
            assertEquals(0, env.factory.runtimes[1].stopCount)
            assertEquals(AppStatus.Running to Mode.Proxy, env.store.status.value)
        }
}

private fun TestScope.buildProxySupervisorBundle(
    dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    factory: TestRipDpiProxyFactory,
    relayFactory: TestRipDpiRelayFactory = TestRipDpiRelayFactory(),
    warpFactory: TestRipDpiWarpFactory,
    awgFactory: NoOpRipDpiAmneziaWgFactory = NoOpRipDpiAmneziaWgFactory(),
): ProxyRuntimeSupervisorBundle =
    ProxyRuntimeSupervisorBundle(
        upstreamRelaySupervisor =
            UpstreamRelaySupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                relayFactory = relayFactory,
                naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                // Proxy mode never probes egress, so an unreachable answer must not affect any start.
                relayActiveProbe = { _, _, _ -> RelayActiveProbeResult(succeeded = false, latencyMs = 1) },
            ),
        warpRuntimeSupervisor =
            WarpRuntimeSupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                warpFactory = warpFactory,
                runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
            ),
        amneziaWgRuntimeSupervisor =
            AmneziaWgRuntimeSupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                amneziaWgFactory = awgFactory,
                runtimeConfigResolver = TestAmneziaWgRuntimeConfigResolver(),
                activeRegistry = ActiveAwgRuntimeRegistry(),
            ),
        proxyRuntimeSupervisor =
            ProxyRuntimeSupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                ripDpiProxyFactory = factory,
                networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
            ),
        ruleServerRelays = null,
    )

private class DelayedStopProxyRuntime(
    private val events: MutableList<String>,
) : com.poyka.ripdpi.core.RipDpiProxyRuntime {
    private val exitCode = CompletableDeferred<Int>()

    var stopCount: Int = 0
        private set
    private val telemetry =
        com.poyka.ripdpi.data.NativeRuntimeSnapshot(
            source = "proxy",
            state = "running",
            health = "healthy",
            listenerAddress = "127.0.0.1:1080",
        )

    override suspend fun startProxy(preferences: ProxyRuntimeConfig): Int {
        events += "proxy:start"
        return exitCode.await()
    }

    override suspend fun awaitReady(timeoutMillis: Long) = Unit

    override suspend fun stopProxy() {
        stopCount += 1
        events += "proxy:stop"
    }

    override suspend fun pollTelemetry() = telemetry

    override suspend fun updateNetworkSnapshot(snapshot: NativeNetworkSnapshot) = Unit

    fun complete(code: Int) {
        if (!exitCode.isCompleted) {
            exitCode.complete(code)
        }
    }
}

private data class ProxyRuntimeCoordinatorEnv(
    val commands: TestRuntimeCommandSource,
    val coordinator: ProxyServiceRuntimeCoordinator,
    val store: TestServiceStateStore,
    val host: TestProxyServiceHost,
    val factory: TestRipDpiProxyFactory,
    val relayFactory: TestRipDpiRelayFactory,
    val warpFactory: TestRipDpiWarpFactory,
    val awgFactory: NoOpRipDpiAmneziaWgFactory,
    val events: MutableList<String>,
    val runtimeRegistry: ServiceRuntimeRegistry,
    val handoverMonitor: TestNetworkHandoverMonitor,
    val handoverEvents: TestPolicyHandoverEventStore,
    val resolver: TestConnectionPolicyResolver,
    val autolearnReceipts: List<AutolearnActivationReceipt>,
    val configurations: AppliedRuntimeConfigurationStore,
) {
    suspend fun startCaptured() = commands.start(runtimeRegistry.current(Mode.Proxy) != null) { coordinator.start() }
}

private data class StaleReplacementEnv(
    val commands: TestRuntimeCommandSource,
    val coordinator: ProxyServiceRuntimeCoordinator,
    val store: TestServiceStateStore,
    val handoverMonitor: TestNetworkHandoverMonitor,
    val runtimeRegistry: DefaultServiceRuntimeRegistry,
    val oldRuntime: DelayedStopProxyRuntime,
    val initialFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint,
    val newFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint,
) {
    suspend fun startCaptured() = commands.start(runtimeRegistry.current(Mode.Proxy) != null) { coordinator.start() }
}

private fun proxyStatusReporter(
    store: TestServiceStateStore,
    fingerprintProvider: TestNetworkFingerprintProvider,
): ServiceStatusReporter =
    ServiceStatusReporter(
        mode = Mode.Proxy,
        sender = com.poyka.ripdpi.data.status.Sender.Proxy,
        serviceStateStore = store,
        networkFingerprintProvider = fingerprintProvider,
        telemetryFingerprintHasher = TestTelemetryFingerprintHasher(),
        runtimeExperimentSelectionProvider =
            object : RuntimeExperimentSelectionProvider {
                override fun current(): RuntimeExperimentSelection = RuntimeExperimentSelection()
            },
        clock = TestServiceClock(now = 1_000L),
    )

private fun TestScope.buildStaleReplacementCoordinator(
    commands: TestRuntimeCommandSource,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    store: TestServiceStateStore,
    initialFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint,
    resolver: TestConnectionPolicyResolver,
    runtimeRegistry: DefaultServiceRuntimeRegistry,
    handoverMonitor: TestNetworkHandoverMonitor,
    proxyFactory: RipDpiProxyFactory,
): ProxyServiceRuntimeCoordinator =
    ProxyServiceRuntimeCoordinator(
        configurationLifecycle =
            RuntimeConfigurationLifecycle(
                AppliedRuntimeConfigurationStore(
                    testRuntimeAppliedReceiptConsumer(
                        commands.authority,
                    ),
                ),
                RuntimeConfigurationIdentityFactory(),
            ),
        host = TestProxyServiceHost(backgroundScope),
        supervisors =
            ProxyRuntimeSupervisorBundle(
                upstreamRelaySupervisor =
                    UpstreamRelaySupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        relayFactory = TestRipDpiRelayFactory(),
                        naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                        relayProfileStore = TestRelayProfileStore(),
                        selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                        relayCredentialStore = TestRelayCredentialStore(),
                    ),
                warpRuntimeSupervisor =
                    WarpRuntimeSupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        warpFactory = TestRipDpiWarpFactory(),
                        runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                    ),
                amneziaWgRuntimeSupervisor =
                    AmneziaWgRuntimeSupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        amneziaWgFactory = NoOpRipDpiAmneziaWgFactory(),
                        runtimeConfigResolver = TestAmneziaWgRuntimeConfigResolver(),
                        activeRegistry = ActiveAwgRuntimeRegistry(),
                    ),
                proxyRuntimeSupervisor =
                    ProxyRuntimeSupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        ripDpiProxyFactory = proxyFactory,
                        networkSnapshotProvider =
                            object : NativeNetworkSnapshotProvider {
                                override fun capture(): NativeNetworkSnapshot =
                                    NativeNetworkSnapshot(transport = "wifi")
                            },
                    ),
                ruleServerRelays = null,
            ),
        autolearnActivationReceiptPublisher = testAutolearnActivationReceiptPublisher(),
        statusReporter = proxyStatusReporter(store, TestNetworkFingerprintProvider(initialFingerprint)),
        screenStateObserver = TestScreenStateObserver(),
        ioDispatcher = dispatcher,
        clock = TestServiceClock(now = 1_000L),
        environment =
            ServiceRuntimeEnvironment(
                connectionPolicyResolver = resolver,
                serviceRuntimeRegistry = runtimeRegistry,
                rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                networkHandoverMonitor = handoverMonitor,
                policyHandoverEventStore = TestPolicyHandoverEventStore(),
                permissionWatchdog = TestPermissionWatchdog(),
            ),
    )

private fun TestScope.buildStaleReplacementEnv(): StaleReplacementEnv {
    val commands = TestRuntimeCommandSource(Mode.Proxy)
    val dispatcher = StandardTestDispatcher(testScheduler)
    val store = TestServiceStateStore()
    val events = mutableListOf<String>()
    val initialFingerprint = sampleFingerprint()
    val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
    val resolver =
        TestConnectionPolicyResolver(
            sampleResolution(mode = Mode.Proxy, policySignature = "initial"),
        ).also {
            it.enqueue(
                sampleResolution(mode = Mode.Proxy, policySignature = "initial"),
                sampleResolution(mode = Mode.Proxy, policySignature = "handover"),
            )
        }
    val runtimeRegistry = DefaultServiceRuntimeRegistry()
    val handoverMonitor = TestNetworkHandoverMonitor()
    val oldRuntime = DelayedStopProxyRuntime(events)
    val newRuntime = TestProxyRuntime(events)
    val proxyFactory =
        object : RipDpiProxyFactory {
            private var calls = 0

            override fun create() =
                when (calls++) {
                    0 -> oldRuntime
                    else -> newRuntime
                }
        }
    val coordinator =
        buildStaleReplacementCoordinator(
            commands = commands,
            dispatcher = dispatcher,
            store = store,
            initialFingerprint = initialFingerprint,
            resolver = resolver,
            runtimeRegistry = runtimeRegistry,
            handoverMonitor = handoverMonitor,
            proxyFactory = proxyFactory,
        )
    return StaleReplacementEnv(
        commands = commands,
        coordinator = coordinator,
        store = store,
        handoverMonitor = handoverMonitor,
        runtimeRegistry = runtimeRegistry,
        oldRuntime = oldRuntime,
        initialFingerprint = initialFingerprint,
        newFingerprint = newFingerprint,
    )
}

private fun seedNativeCatalog(
    commands: TestRuntimeCommandSource,
    resolutions: List<ConnectionPolicyResolution>,
): Long {
    val references =
        resolutions
            .mapNotNull { resolution ->
                resolution.proxyPreferences
                    .relayConfigOrNull()
                    ?.takeIf { it.enabled }
                    ?.profileId
                    ?.takeIf(String::isNotBlank)
                    ?.let(com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference::NativeRelay)
            }.toSet()
    if (references.isNotEmpty()) {
        commands.authority.profileUtility.replaceCatalog(
            references +
                com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference
                    .NativeRelay("edge"),
        )
    }
    return checkNotNull(commands.authority.states.value).profileUtility.catalogGeneration
}

private fun TestScope.newEnv(
    fingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint? = sampleFingerprint(),
    resolutions: List<com.poyka.ripdpi.service.policy.ConnectionPolicyResolution> =
        listOf(sampleResolution(mode = Mode.Proxy)),
    runtimeFactory: (MutableList<String>) -> TestProxyRuntime = { events -> TestProxyRuntime(events) },
    activationRecorder: AutolearnActivationRecorder? = null,
    warpRuntimeFactory: (MutableList<String>) -> TestWarpRuntime = { TestWarpRuntime(it) },
): ProxyRuntimeCoordinatorEnv {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val events = mutableListOf<String>()
    val store = TestServiceStateStore()
    val host = TestProxyServiceHost(backgroundScope)
    val commands = TestRuntimeCommandSource(Mode.Proxy)
    val generation = seedNativeCatalog(commands, resolutions)
    val capturedResolutions = resolutions.map { it.copy(catalogGeneration = generation) }
    val resolver = TestConnectionPolicyResolver(capturedResolutions.first())
    resolver.enqueue(*capturedResolutions.toTypedArray())
    val fingerprintProvider = TestNetworkFingerprintProvider(fingerprint)
    val factory = TestRipDpiProxyFactory { runtimeFactory(events) }
    val relayFactory = TestRipDpiRelayFactory { TestRelayRuntime(events) }
    val warpFactory = TestRipDpiWarpFactory { warpRuntimeFactory(events) }
    val awgFactory = NoOpRipDpiAmneziaWgFactory { NoOpRipDpiAmneziaWgRuntime(events) }
    val runtimeRegistry = DefaultServiceRuntimeRegistry()
    val handoverMonitor = TestNetworkHandoverMonitor()
    val handoverEvents = TestPolicyHandoverEventStore()
    val autolearnReceipts = mutableListOf<AutolearnActivationReceipt>()
    val supervisors = buildProxySupervisorBundle(dispatcher, factory, relayFactory, warpFactory, awgFactory)
    val configurations =
        AppliedRuntimeConfigurationStore(
            testRuntimeAppliedReceiptConsumer(
                commands.authority,
            ),
        )
    val coordinator =
        ProxyServiceRuntimeCoordinator(
            configurationLifecycle =
                RuntimeConfigurationLifecycle(
                    configurations,
                    RuntimeConfigurationIdentityFactory(),
                ),
            host = host,
            supervisors = supervisors,
            autolearnActivationReceiptPublisher =
                testAutolearnActivationReceiptPublisher(
                    activationRecorder ?: AutolearnActivationRecorder { autolearnReceipts += it },
                ),
            statusReporter = proxyStatusReporter(store, fingerprintProvider),
            screenStateObserver = TestScreenStateObserver(),
            ioDispatcher = dispatcher,
            clock = TestServiceClock(now = 1_000L),
            environment =
                ServiceRuntimeEnvironment(
                    connectionPolicyResolver = resolver,
                    serviceRuntimeRegistry = runtimeRegistry,
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    networkHandoverMonitor = handoverMonitor,
                    policyHandoverEventStore = handoverEvents,
                    permissionWatchdog = TestPermissionWatchdog(),
                ),
        )
    return ProxyRuntimeCoordinatorEnv(
        commands = commands,
        coordinator = coordinator,
        store = store,
        host = host,
        factory = factory,
        relayFactory = relayFactory,
        warpFactory = warpFactory,
        awgFactory = awgFactory,
        events = events,
        runtimeRegistry = runtimeRegistry,
        handoverMonitor = handoverMonitor,
        handoverEvents = handoverEvents,
        resolver = resolver,
        autolearnReceipts = autolearnReceipts,
        configurations = configurations,
    )
}

private fun sampleAwgRequest(): AwgActivationRequest =
    AwgActivationRequest(
        profileId = "awg-profile",
        privateKey = "private",
        peerPublicKey = "peer",
        endpointHost = "198.51.100.10",
        endpointPort = 51820,
        interfaceAddressV4 = "10.8.0.2/32",
    )
