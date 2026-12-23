package com.poyka.ripdpi.ui.screens.onboarding

import com.poyka.ripdpi.R
import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.activities.FakeAppliedRuntimeConfigurationSource
import com.poyka.ripdpi.activities.FakeServiceStateStore
import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.activities.runningOn
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.SelectorFailover
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.profile.quality.PayloadFailoverPolicy
import com.poyka.ripdpi.data.profile.quality.PayloadProbeControl
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.proxyimport.FakeProxyGroupRepository
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.platform.io.OwnedTlsClientFactory
import com.poyka.ripdpi.service.platform.io.OwnedTlsFingerprintSelection
import com.poyka.ripdpi.service.relay.health.RelayProbeEndpoint
import com.poyka.ripdpi.service.runtime.activation.CandidateHttpPayloadEvidence
import com.poyka.ripdpi.service.runtime.activation.RelayChainVolumeStop
import com.poyka.ripdpi.service.runtime.session.DefaultServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.RuntimePolicyReloadIntent
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeHandle
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.session.LocalSocksRoute
import com.poyka.ripdpi.service.session.localSocksUnixRoute
import com.poyka.ripdpi.service.session.withLogin
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.TlsVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import kotlin.concurrent.thread

private const val FixtureTunnelUsername = "tunnel-user"
private const val FixtureTunnelPassword = "tunnel-pass"
private const val AddressTypeDomain: Byte = 3
private const val Sha256HexLength = 64
private const val MinControlBytes = 32_768
private const val LargeControlBytes = 262_144
private const val StalledBytes = 20_480L

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OnboardingModeValidationRunnerTest {
    @Test
    fun `connectivity probe runs on injected io dispatcher`() =
        runTest {
            val ioExecutor =
                Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "onboarding-io-test")
                }
            val ioDispatcher = ioExecutor.asCoroutineDispatcher()
            val serviceStateStore = FakeServiceStateStore()
            val serviceController = RunningServiceController(serviceStateStore)
            val tlsClientFactory = RecordingOwnedTlsClientFactory()
            val socks = FakeSocksListener()
            val runner =
                DefaultOnboardingModeValidationRunner(
                    appSettingsRepository = FakeAppSettingsRepository(),
                    serviceController = serviceController,
                    serviceStateStore = serviceStateStore,
                    serviceRuntimeRegistry = registryWithTunnelRoute(socks.route()),
                    tlsClientFactory = tlsClientFactory,
                    stringResolver = FakeStringResolver(),
                    dispatchers =
                        AppCoroutineDispatchers(
                            default = UnconfinedTestDispatcher(testScheduler),
                            io = ioDispatcher,
                            main = UnconfinedTestDispatcher(testScheduler),
                        ),
                    volumeCheck =
                        OnboardingVolumeCheck(
                            FakeProxyGroupRepository(),
                            FakeAppliedRuntimeConfigurationSource(),
                            { _, _, _ -> error("volume probe not expected") },
                            { _, _, _ -> error("chain locator not expected") },
                        ),
                )

            try {
                val result = runner.validate(Mode.VPN) { }

                assertTrue(result is OnboardingValidationResult.Success)
                assertEquals(listOf(Mode.VPN), serviceController.startedModes)
                assertEquals("onboarding-io-test", tlsClientFactory.callThreadName)
            } finally {
                socks.close()
                ioDispatcher.close()
                ioExecutor.shutdownNow()
            }
        }

    @Test
    fun `vpn dns probe authenticates at the tunnel listener and asks it to resolve the name`() =
        runTest {
            FakeSocksListener().use { socks ->
                val store = FakeServiceStateStore()
                val result =
                    validationRunner(
                        serviceStateStore = store,
                        serviceController = RunningServiceController(store),
                        registry = registryWithTunnelRoute(socks.route()),
                    ).validate(Mode.VPN) { }

                assertTrue(result is OnboardingValidationResult.Success)
                assertEquals(FixtureTunnelUsername, socks.username)
                assertEquals("connectivitycheck.gstatic.com", socks.targetHost)
            }
        }

    @Test
    fun `vpn validation fails at the tunnel step when no tunnel route is published`() =
        runTest {
            val store = FakeServiceStateStore()
            val result =
                validationRunner(
                    serviceStateStore = store,
                    serviceController = RunningServiceController(store),
                ).validate(Mode.VPN) { } as OnboardingValidationResult.Failed

            assertEquals(OnboardingValidationStep.Tunnel, result.failedStep)
        }

    @Test
    fun `host unreachable reply fails the dns step and keeps the mode switch`() =
        runTest {
            FakeSocksListener(connectReply = 4).use { socks ->
                val store = FakeServiceStateStore()
                val result =
                    validationRunner(
                        serviceStateStore = store,
                        serviceController = RunningServiceController(store),
                        registry = registryWithTunnelRoute(socks.route()),
                    ).validate(Mode.VPN) { } as OnboardingValidationResult.Failed

                assertEquals(OnboardingValidationStep.Dns, result.failedStep)
                assertEquals(Mode.Proxy, result.suggestedMode)
            }
        }

    @Test
    fun `other connect rejection fails the connectivity step`() =
        runTest {
            FakeSocksListener(connectReply = 5).use { socks ->
                val store = FakeServiceStateStore()
                val result =
                    validationRunner(
                        serviceStateStore = store,
                        serviceController = RunningServiceController(store),
                        registry = registryWithTunnelRoute(socks.route()),
                    ).validate(Mode.VPN) { } as OnboardingValidationResult.Failed

                assertEquals(OnboardingValidationStep.Connectivity, result.failedStep)
                assertEquals(Mode.Proxy, result.suggestedMode)
                assertEquals(
                    FakeStringResolver().getString(R.string.onboarding_validation_failed_generic),
                    result.reason,
                )
            }
        }

    @Test
    fun `proxy probe presents the lan token when allow lan is on`() =
        runTest {
            FakeSocksListener().use { socks ->
                val store = FakeServiceStateStore()
                val result =
                    validationRunner(
                        serviceStateStore = store,
                        serviceController = RunningServiceController(store),
                        settings = FakeAppSettingsRepository().apply { useLanListener(socks) },
                    ).validate(Mode.Proxy) { }

                assertTrue(result is OnboardingValidationResult.Success)
                assertEquals("lan-token", socks.password)
            }
        }

    @Test
    fun `an out of range proxy port is rejected instead of probing the default port`() =
        runTest {
            val store = FakeServiceStateStore()

            val failure =
                runCatching {
                    validationRunner(
                        serviceStateStore = store,
                        serviceController = RunningServiceController(store),
                        settings = FakeAppSettingsRepository().apply { update { setProxyPort(OutOfRangePort) } },
                    ).validate(Mode.Proxy) { }
                }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
        }

    @Test
    fun `noDomain probe never asks the listener to resolve a name`() =
        runTest {
            FakeSocksListener().use { socks ->
                val store = FakeServiceStateStore()
                validationRunner(
                    serviceStateStore = store,
                    serviceController = RunningServiceController(store),
                    registry = registryWithTunnelRoute(socks.route()),
                    settings =
                        FakeAppSettingsRepository().apply {
                            update { setNoDomain(true) }
                        },
                ).validate(Mode.VPN) { }

                assertEquals(null, socks.targetHost)
            }
        }

    @Test
    fun `disconnect stops a runtime that was running before the validation`() =
        runTest {
            FakeSocksListener().use { socks ->
                val store = FakeServiceStateStore()
                store.setStatus(AppStatus.Running, Mode.VPN)
                val controller = RunningServiceController(store)
                val runner =
                    validationRunner(
                        serviceStateStore = store,
                        serviceController = controller,
                        registry = registryWithTunnelRoute(socks.route()),
                    )

                assertTrue(runner.validate(Mode.VPN) { } is OnboardingValidationResult.Success)
                assertEquals(emptyList<Mode>(), controller.startedModes)

                runner.stopActiveValidation()
                assertEquals(AppStatus.Running, store.status.value.first)

                runner.disconnect()
                assertEquals(AppStatus.Halted, store.status.value.first)
            }
        }

    @Test
    fun `captive portal redirect fails the connectivity step`() =
        runTest {
            FakeSocksListener().use { socks ->
                val store = FakeServiceStateStore()
                val result =
                    validationRunner(
                        serviceStateStore = store,
                        serviceController = RunningServiceController(store),
                        registry = registryWithTunnelRoute(socks.route()),
                        tlsClientFactory = RecordingOwnedTlsClientFactory(responseCode = 302),
                    ).validate(Mode.VPN) { } as OnboardingValidationResult.Failed

                assertEquals(OnboardingValidationStep.Connectivity, result.failedStep)
            }
        }

    @Test
    fun `rejected vpn start returns permission failure without waiting for running status`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore()
            val serviceController =
                RejectingServiceController(ServiceStartRejectionReason.VpnConsentMissing)
            val runner =
                validationRunner(
                    serviceStateStore = serviceStateStore,
                    serviceController = serviceController,
                )

            val result = runner.validate(Mode.VPN) { }

            assertEquals(1, serviceController.startedModes.size)
            val failure = result as OnboardingValidationResult.Failed
            assertEquals(
                com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind.REQUEST_VPN_PERMISSION,
                failure.recoveryKind,
            )
            assertEquals(Mode.Proxy, failure.suggestedMode)
        }

    @Test
    fun `rejected notification start returns notification recovery without alternate mode`() =
        runTest {
            val runner =
                validationRunner(
                    serviceStateStore = FakeServiceStateStore(),
                    serviceController =
                        RejectingServiceController(
                            ServiceStartRejectionReason.NotificationsPermissionMissing,
                        ),
                )

            val result = runner.validate(Mode.VPN) { }

            val failure = result as OnboardingValidationResult.Failed
            assertEquals(
                com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind.REQUEST_NOTIFICATIONS,
                failure.recoveryKind,
            )
            assertEquals(null, failure.suggestedMode)
        }

    @Test
    fun `accepted start still times out when running status never arrives`() =
        runTest {
            val runner =
                validationRunner(
                    serviceStateStore = FakeServiceStateStore(),
                    serviceController = AcceptedButIdleServiceController(),
                )

            val result = runner.validate(Mode.VPN) { }

            val failure = result as OnboardingValidationResult.Failed
            assertEquals(
                com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind.RETRY,
                failure.recoveryKind,
            )
            assertEquals(Mode.Proxy, failure.suggestedMode)
        }

    @Test
    fun `failed start shows a translated reason instead of the technical text`() =
        runTest {
            val store = FakeServiceStateStore()
            val runner = validationRunner(store, AcceptedButIdleServiceController())
            val result = async { runner.validate(Mode.VPN) { } }
            runCurrent()

            store.emitFailed(Sender.VPN, FailureReason.RelayConfigRejected("raw detail"))

            val failure = result.await() as OnboardingValidationResult.Failed
            assertEquals(OnboardingValidationStep.Tunnel, failure.failedStep)
            assertEquals(
                FakeStringResolver().getString(R.string.failure_server_settings_rejected),
                failure.reason,
            )
        }

    @Test
    fun `a canceled run that ends late leaves the runtime of the next run up`() =
        runTest {
            val (groups, applied) =
                volumeSources(
                    listOf(policyControl("a.example", MinControlBytes), policyControl("b.example", LargeControlBytes)),
                )
            val store = FakeServiceStateStore()
            val controller = RunningServiceController(store)
            val late = CompletableDeferred<Unit>()
            val next = CompletableDeferred<Unit>()
            var transfers = 0
            FakeSocksListener().use { first ->
                FakeSocksListener().use { second ->
                    var route = first.route()
                    val runner =
                        validationRunner(
                            serviceStateStore = store,
                            serviceController = controller,
                            registry = registryWithTunnelRoute { route },
                            groups = groups,
                            applied = applied,
                            volumeTransfer = { _, control, _ ->
                                if (transfers++ == 0) {
                                    withContext(NonCancellable) { late.await() }
                                    throw IOException("socket closed")
                                }
                                next.await()
                                CandidateHttpPayloadEvidence(true, 1L, receivedBytes = control.expectedBytes.toLong())
                            },
                        )
                    val canceled = launch { runner.validate(Mode.VPN) { } }
                    runCurrent()
                    canceled.cancel()
                    runner.stopActiveValidation()
                    assertEquals(AppStatus.Halted, store.status.value.first)

                    route = second.route()
                    val result = async { runner.validate(Mode.VPN) { } }
                    runCurrent()
                    late.complete(Unit)
                    runCurrent()
                    assertEquals(AppStatus.Running, store.status.value.first)

                    next.complete(Unit)
                    assertTrue(result.await() is OnboardingValidationResult.Success)
                    assertEquals(listOf(Mode.VPN, Mode.VPN), controller.startedModes)
                }
            }
        }

    @Test
    fun `cancel while the service is starting stops that start`() =
        runTest {
            val controller = SlowServiceController()
            val runner = validationRunner(FakeServiceStateStore(), controller)
            val starting = launch { runner.validate(Mode.VPN) { } }
            runCurrent()

            starting.cancel()
            runner.stopActiveValidation()
            runCurrent()

            assertEquals(listOf("start", "stop"), controller.commands)
        }

    @Test
    fun `canceling a run that waits for the old runtime keeps the next run waiting`() =
        runTest {
            val store = FakeServiceStateStore()
            val controller = SlowServiceController()
            val runner = validationRunner(store, controller)
            val first = launch { runner.validate(Mode.VPN) { } }
            runCurrent()
            store.setStatus(AppStatus.Running, Mode.VPN)
            first.cancel()
            runner.stopActiveValidation()
            runCurrent()

            val second = launch { runner.validate(Mode.VPN) { } }
            runCurrent()
            second.cancel()
            runner.stopActiveValidation()
            runCurrent()

            val third = launch { runner.validate(Mode.VPN) { } }
            runCurrent()
            assertEquals(listOf("start", "stop"), controller.commands)

            store.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            assertEquals(listOf("start", "stop", "start"), controller.commands)
            third.cancel()
        }

    private fun validationRunner(
        serviceStateStore: FakeServiceStateStore,
        serviceController: ServiceController,
        registry: ServiceRuntimeRegistry = DefaultServiceRuntimeRegistry(),
        tlsClientFactory: OwnedTlsClientFactory = RecordingOwnedTlsClientFactory(),
        settings: FakeAppSettingsRepository = FakeAppSettingsRepository(),
        groups: FakeProxyGroupRepository = FakeProxyGroupRepository(),
        applied: FakeAppliedRuntimeConfigurationSource = FakeAppliedRuntimeConfigurationSource(),
        volumeTransfer: OnboardingVolumeTransfer =
            OnboardingVolumeTransfer { _, _, _ -> error("volume probe not expected") },
        chainLocator: OnboardingChainStallLocator =
            OnboardingChainStallLocator { _, _, _ -> error("chain locator not expected") },
    ): DefaultOnboardingModeValidationRunner =
        DefaultOnboardingModeValidationRunner(
            appSettingsRepository = settings,
            serviceController = serviceController,
            serviceStateStore = serviceStateStore,
            serviceRuntimeRegistry = registry,
            tlsClientFactory = tlsClientFactory,
            stringResolver = FakeStringResolver(),
            dispatchers =
                AppCoroutineDispatchers(
                    default = UnconfinedTestDispatcher(),
                    io = UnconfinedTestDispatcher(),
                    main = UnconfinedTestDispatcher(),
                ),
            volumeCheck = OnboardingVolumeCheck(groups, applied, volumeTransfer, chainLocator),
        )

    private fun policyControl(
        host: String,
        bytes: Int,
    ) = PayloadProbeControl("https://$host/payload.bin", bytes, "a".repeat(Sha256HexLength))

    private suspend fun volumeSources(
        probes: List<PayloadProbeControl>?,
        selection: RuntimeConfigurationSelection =
            RuntimeConfigurationSelection("relay", selectorGroupId = "g", selectorMemberId = "m"),
    ): Pair<FakeProxyGroupRepository, FakeAppliedRuntimeConfigurationSource> {
        val groups = FakeProxyGroupRepository()
        val failover =
            probes?.let {
                SelectorFailover(
                    probeUrl = "https://probe.example/204",
                    intervalSeconds = 60,
                    toleranceMs = 50,
                    payloadPolicy =
                        PayloadFailoverPolicy(
                            schemaVersion = 2,
                            selectorTag = "select",
                            probes = it,
                            intervalSeconds = 60,
                            timeoutSeconds = 10,
                            failureThreshold = 2,
                            recoveryThreshold = 2,
                            cooldownSeconds = 60,
                            maxBackoffSeconds = 120,
                        ),
                )
            }
        groups.add(ProxyGroup("g", "g", ProxyGroupType.SUBSCRIPTION, 0, true, failover = failover))
        val applied = FakeAppliedRuntimeConfigurationSource()
        applied.applications.value = runningOn(selection)
        return groups to applied
    }

    private suspend fun volumeFixture(
        probes: List<PayloadProbeControl>?,
        transfer: OnboardingVolumeTransfer,
        socks: FakeSocksListener,
        settings: FakeAppSettingsRepository = FakeAppSettingsRepository(),
        selection: RuntimeConfigurationSelection =
            RuntimeConfigurationSelection("relay", selectorGroupId = "g", selectorMemberId = "m"),
        chainLocator: OnboardingChainStallLocator =
            OnboardingChainStallLocator { _, _, _ -> error("chain locator not expected") },
    ): OnboardingValidationResult {
        val (groups, applied) = volumeSources(probes, selection)
        val store = FakeServiceStateStore()
        return validationRunner(
            serviceStateStore = store,
            serviceController = RunningServiceController(store),
            registry = registryWithTunnelRoute(socks.route()),
            settings = settings,
            groups = groups,
            applied = applied,
            volumeTransfer = transfer,
            chainLocator = chainLocator,
        ).validate(Mode.VPN) { }
    }

    @Test
    fun `a stalled user-built chain names the first hop where the volume stops`() =
        runTest {
            val small = policyControl("a.example", MinControlBytes)
            val large = policyControl("b.example", LargeControlBytes)
            val located = mutableListOf<Pair<String, PayloadProbeControl>>()
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(
                        listOf(small, large),
                        { _, _, _ -> CandidateHttpPayloadEvidence(false, 1L, timedOut = true, receivedBytes = 0L) },
                        socks,
                        selection =
                            RuntimeConfigurationSelection(
                                "native",
                                relayKind = RelayKindChainRelay,
                                profileId = "chain",
                            ),
                        chainLocator = { chainId, control, _ ->
                            located += chainId to control
                            RelayChainVolumeStop.Stopped(hop = 3, hopCount = 4, receivedBytes = StalledBytes)
                        },
                    )
                val failure = result as OnboardingValidationResult.Failed
                assertEquals(OnboardingValidationStep.Volume, failure.failedStep)
                assertEquals(StalledBytes, failure.transferredBytes)
                assertEquals(
                    FakeStringResolver().getString(R.string.onboarding_validation_failed_volume_hop, 3, StalledBytes),
                    failure.reason,
                )
                assertEquals(listOf("chain" to large), located)
            }
        }

    @Test
    fun `a stalled single endpoint keeps one verdict without per-hop claims`() =
        runTest {
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(
                        listOf(
                            policyControl("a.example", MinControlBytes),
                            policyControl("b.example", LargeControlBytes),
                        ),
                        { _, _, _ ->
                            CandidateHttpPayloadEvidence(false, 1L, timedOut = true, receivedBytes = StalledBytes)
                        },
                        socks,
                        selection =
                            RuntimeConfigurationSelection(
                                "native",
                                relayKind = RelayKindTrojan,
                                profileId = "cascade",
                                selectorGroupId = "g",
                            ),
                    )
                val failure = result as OnboardingValidationResult.Failed
                assertEquals(
                    FakeStringResolver().getString(R.string.onboarding_validation_failed_volume, StalledBytes),
                    failure.reason,
                )
            }
        }

    @Test
    fun `a verified transfer of the largest control passes with volume tested`() =
        runTest {
            val contacted = mutableListOf<String>()
            val small = policyControl("a.example", MinControlBytes)
            val large = policyControl("b.example", LargeControlBytes)
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(listOf(small, large), { _, control, _ ->
                        contacted += control.url
                        CandidateHttpPayloadEvidence(true, 1L, receivedBytes = control.expectedBytes.toLong())
                    }, socks)
                assertEquals(true, (result as OnboardingValidationResult.Success).volumeTested)
                assertEquals(listOf(large.url), contacted)
            }
        }

    @Test
    fun `volume check hands a unix route to the transfer as a unix endpoint`() =
        runTest {
            val (groups, applied) =
                volumeSources(
                    listOf(policyControl("a.example", MinControlBytes), policyControl("b.example", LargeControlBytes)),
                )
            var endpoint: RelayProbeEndpoint? = null
            val route =
                localSocksUnixRoute("/data/px-0123", "user", "pass")

            val outcome =
                OnboardingVolumeCheck(
                    groups,
                    applied,
                    { probeEndpoint, control, _ ->
                        endpoint = probeEndpoint
                        CandidateHttpPayloadEvidence(true, 1L, receivedBytes = control.expectedBytes.toLong())
                    },
                    OnboardingChainStallLocator { _, _, _ -> error("chain locator not expected") },
                ).run(Mode.VPN, route)

            assertEquals(OnboardingVolumeOutcome.Verified, outcome)
            assertEquals("/data/px-0123", endpoint?.unixPath)
            assertEquals("pass", endpoint?.credentials?.password)
        }

    @Test
    fun `a stalled transfer fails the volume step and records the byte count`() =
        runTest {
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(
                        listOf(
                            policyControl("a.example", MinControlBytes),
                            policyControl("b.example", LargeControlBytes),
                        ),
                        { _, _, _ ->
                            CandidateHttpPayloadEvidence(false, 1L, timedOut = true, receivedBytes = StalledBytes)
                        },
                        socks,
                    )
                val failure = result as OnboardingValidationResult.Failed
                assertEquals(OnboardingValidationStep.Volume, failure.failedStep)
                assertEquals(StalledBytes, failure.transferredBytes)
            }
        }

    @Test
    fun `a full body that fails verification is rejected without a byte count`() =
        runTest {
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(
                        listOf(
                            policyControl("a.example", MinControlBytes),
                            policyControl("b.example", LargeControlBytes),
                        ),
                        { _, control, _ ->
                            CandidateHttpPayloadEvidence(false, 1L, receivedBytes = control.expectedBytes.toLong())
                        },
                        socks,
                    )
                val failure = result as OnboardingValidationResult.Failed
                assertEquals(OnboardingValidationStep.Volume, failure.failedStep)
                assertEquals(null, failure.transferredBytes)
                assertEquals(
                    FakeStringResolver().getString(R.string.onboarding_validation_failed_volume_rejected),
                    failure.reason,
                )
            }
        }

    @Test
    fun `a refused connection before any body is rejected rather than stalled`() =
        runTest {
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(
                        listOf(
                            policyControl("a.example", MinControlBytes),
                            policyControl("b.example", LargeControlBytes),
                        ),
                        { _, _, _ -> CandidateHttpPayloadEvidence(false, 1L, receivedBytes = 0L) },
                        socks,
                    )
                val failure = result as OnboardingValidationResult.Failed
                assertEquals(null, failure.transferredBytes)
            }
        }

    @Test
    fun `the second control verifies after the first fails`() =
        runTest {
            val contacted = mutableListOf<String>()
            val small = policyControl("a.example", MinControlBytes)
            val large = policyControl("b.example", LargeControlBytes)
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(listOf(small, large), { _, control, _ ->
                        contacted += control.url
                        if (control == large) {
                            CandidateHttpPayloadEvidence(false, 1L, timedOut = true, receivedBytes = StalledBytes)
                        } else {
                            CandidateHttpPayloadEvidence(true, 1L, receivedBytes = control.expectedBytes.toLong())
                        }
                    }, socks)
                assertEquals(true, (result as OnboardingValidationResult.Success).volumeTested)
                assertEquals(listOf(large.url, small.url), contacted)
            }
        }

    @Test
    fun `a stall on one control outranks a rejection on the other and keeps the larger byte count`() =
        runTest {
            val small = policyControl("a.example", MinControlBytes)
            val large = policyControl("b.example", LargeControlBytes)
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(listOf(small, large), { _, control, _ ->
                        if (control == large) {
                            CandidateHttpPayloadEvidence(false, 1L, receivedBytes = StalledBytes)
                        } else {
                            CandidateHttpPayloadEvidence(false, 1L, receivedBytes = control.expectedBytes.toLong())
                        }
                    }, socks)
                assertEquals(StalledBytes, (result as OnboardingValidationResult.Failed).transferredBytes)
            }
        }

    @Test
    fun `names resolved locally report volume not tested without contacting a control`() =
        runTest {
            FakeSocksListener().use { socks ->
                val result =
                    volumeFixture(
                        listOf(
                            policyControl("a.example", MinControlBytes),
                            policyControl("b.example", LargeControlBytes),
                        ),
                        { _, _, _ -> error("the control host cannot be resolved inside the tunnel") },
                        socks,
                        FakeAppSettingsRepository().apply { update { setNoDomain(true) } },
                    )
                assertEquals(false, (result as OnboardingValidationResult.Success).volumeTested)
            }
        }

    @Test
    fun `a group without a payload control reports volume not tested`() =
        runTest {
            FakeSocksListener().use { socks ->
                val result = volumeFixture(null, { _, _, _ -> error("no control published") }, socks)
                assertEquals(false, (result as OnboardingValidationResult.Success).volumeTested)
            }
        }

    private suspend fun FakeAppSettingsRepository.useLanListener(socks: FakeSocksListener) {
        val route = socks.route()
        update {
            setProxyIp(route.host)
            setProxyPort(route.port)
            setProxyAllowLan(true)
            setProxyLanAuthToken("lan-token")
        }
    }

    private fun registryWithTunnelRoute(route: LocalSocksRoute) = registryWithTunnelRoute { route }

    private fun registryWithTunnelRoute(route: () -> LocalSocksRoute): ServiceRuntimeRegistry =
        DefaultServiceRuntimeRegistry().apply {
            register(
                object : ServiceRuntimeHandle {
                    override val runtimeId = "test"
                    override val mode = Mode.VPN
                    override val activeConnectionPolicy = MutableStateFlow<ActiveConnectionPolicy?>(null)
                    override val tunnelSocksRoute get() = route()

                    override suspend fun reloadConnectionPolicy(
                        intent: RuntimePolicyReloadIntent,
                        isCurrent: suspend () -> Boolean,
                    ) = false
                },
            )
        }

    /** One-connection-at-a-time SOCKS5 listener: records the RFC 1929 username and the CONNECT domain. */
    private class FakeSocksListener(
        private val connectReply: Int = 0,
    ) : Closeable {
        private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())

        @Volatile
        var username: String? = null

        @Volatile
        var password: String? = null

        @Volatile
        var targetHost: String? = null

        init {
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        val input = DataInputStream(socket.getInputStream())
                        val output = socket.getOutputStream()
                        input.readByte()
                        input.readFully(ByteArray(input.readUnsignedByte()))
                        output.write(byteArrayOf(5, 2))
                        input.readByte()
                        username = String(ByteArray(input.readUnsignedByte()).also(input::readFully))
                        password = String(ByteArray(input.readUnsignedByte()).also(input::readFully))
                        output.write(byteArrayOf(1, 0))
                        input.readFully(ByteArray(3))
                        if (input.readByte() == AddressTypeDomain) {
                            targetHost = String(ByteArray(input.readUnsignedByte()).also(input::readFully))
                        } else {
                            input.readFully(ByteArray(4))
                        }
                        input.readFully(ByteArray(2))
                        output.write(byteArrayOf(5, connectReply.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
                        output.flush()
                        input.read()
                    }
                }
            }
        }

        fun route() =
            LocalSocksRoute(server.inetAddress.hostAddress.orEmpty(), server.localPort)
                .withLogin(FixtureTunnelUsername, FixtureTunnelPassword)

        override fun close() = server.close()
    }

    private class RunningServiceController(
        private val serviceStateStore: FakeServiceStateStore,
    ) : com.poyka.ripdpi.services.TestSynchronousServiceController() {
        val startedModes = mutableListOf<Mode>()

        override fun recordStart(
            mode: Mode,
            receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?,
        ): ServiceStartResult {
            startedModes += mode
            serviceStateStore.setStatus(AppStatus.Running, mode)
            return (receipt?.let(ServiceStartResult::Accepted) ?: ServiceStartResult.MaintenanceAccepted(mode))
        }

        override fun recordStop() {
            serviceStateStore.setStatus(AppStatus.Halted, serviceStateStore.status.value.second)
        }
    }

    private class SlowServiceController : com.poyka.ripdpi.services.TestSynchronousServiceController() {
        val commands = mutableListOf<String>()

        override fun recordStart(
            mode: Mode,
            receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?,
        ): ServiceStartResult {
            commands += "start"
            return ServiceStartResult.Accepted(checkNotNull(receipt))
        }

        override fun recordStop() {
            commands += "stop"
        }
    }

    private class RejectingServiceController(
        private val reason: ServiceStartRejectionReason,
    ) : com.poyka.ripdpi.services.TestSynchronousServiceController() {
        val startedModes = mutableListOf<Mode>()

        override fun recordStart(
            mode: Mode,
            receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?,
        ): ServiceStartResult {
            startedModes += mode
            return ServiceStartResult.Rejected(mode = mode, reason = reason)
        }

        override fun recordStop() = Unit
    }

    private class AcceptedButIdleServiceController :
        com.poyka.ripdpi.services.TestSynchronousServiceController() {
        override fun recordStart(
            mode: Mode,
            receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?,
        ): ServiceStartResult =
            (
                receipt?.let(ServiceStartResult::Accepted)
                    ?: ServiceStartResult.MaintenanceAccepted(mode)
            )

        override fun recordStop() = Unit
    }

    private class RecordingOwnedTlsClientFactory(
        private val responseCode: Int = 204,
    ) : OwnedTlsClientFactory {
        var callThreadName: String? = null

        override fun currentProfile(): String = "test"

        override fun selectionForAuthority(authority: String?): OwnedTlsFingerprintSelection =
            OwnedTlsFingerprintSelection(profileId = "test")

        override fun create(
            forcedTlsVersions: List<TlsVersion>?,
            configure: OkHttpClient.Builder.() -> Unit,
        ): OkHttpClient =
            OkHttpClient
                .Builder()
                .addInterceptor(RecordingInterceptor())
                .apply(configure)
                .build()

        override fun createForAuthority(
            authority: String?,
            forcedTlsVersions: List<TlsVersion>?,
            configure: OkHttpClient.Builder.() -> Unit,
        ): OkHttpClient = create(forcedTlsVersions, configure)

        private inner class RecordingInterceptor : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                callThreadName = Thread.currentThread().name
                return Response
                    .Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(responseCode)
                    .message("Test")
                    .body("".toResponseBody(null))
                    .build()
            }
        }
    }
}

private const val OutOfRangePort = 70_000
