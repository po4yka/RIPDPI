package com.poyka.ripdpi.service.relay.supervisor

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayFactory
import com.poyka.ripdpi.core.RipDpiRelayRuntime
import com.poyka.ripdpi.core.runtime.LocalSocksCredentialRegistry
import com.poyka.ripdpi.data.InitialTransportRaceSnapshot
import com.poyka.ripdpi.data.RelayCloudflareTunnelModePublishLocalOrigin
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayCredentialStore
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.status.InitialTransportSelectionException
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.service.platform.network.ConnectivityCheckProbeUrl
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.platform.supervision.SupervisorStartupFailureException
import com.poyka.ripdpi.service.platform.supervision.toSupervisorExitCause
import com.poyka.ripdpi.service.relay.config.LocalNetworkAwareRelayConfigResolution
import com.poyka.ripdpi.service.relay.config.LocalNetworkAwareRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.relay.config.LocalTorRuntimePathProvider
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassBuildStatus
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassProvider
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassReadiness
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassRuntimeConfig
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.relay.config.SelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.relay.config.TorPluggableTransportProvider
import com.poyka.ripdpi.service.relay.config.TorRuntimePathProvider
import com.poyka.ripdpi.service.relay.config.UnconfiguredTorPluggableTransportProvider
import com.poyka.ripdpi.service.relay.config.UpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.relay.config.withNetworkMode
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import com.poyka.ripdpi.service.relay.model.GoogleAppsScriptRelayRuntimeFactory
import com.poyka.ripdpi.service.relay.model.InitialRelayCandidate
import com.poyka.ripdpi.service.relay.model.RelayKindGoogleAppsScript
import com.poyka.ripdpi.service.relay.model.isPluggableTransportRelay
import com.poyka.ripdpi.service.relay.resolver.createDefaultUpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.relay.resolver.validateRelayEgressRequirements
import com.poyka.ripdpi.service.relay.runtime.CloudflarePublishRuntimeFactory
import com.poyka.ripdpi.service.relay.runtime.NaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.relay.runtime.PluggableTransportRuntimeFactory
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.session.config.ConsumedUpstreamConfiguration
import com.poyka.ripdpi.service.session.resolveLocalProxyEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

internal data class StartedRelayRuntime(
    val kind: String,
    val profileId: String,
    val udpEnabled: Boolean,
    val endpoint: LocalProxyEndpoint,
)

internal data class UpstreamRelayResolverDependencies(
    val masquePrivacyPassProvider: MasquePrivacyPassProvider = StaticMasquePrivacyPassProvider(),
    val torRuntimeProviders: TorRelayRuntimeProviders = TorRelayRuntimeProviders(),
)

internal class UpstreamRelaySupervisor(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val relayFactory: RipDpiRelayFactory,
    private val naiveProxyRuntimeFactory: NaiveProxyRuntimeFactory,
    private val googleAppsScriptRelayRuntimeFactory: GoogleAppsScriptRelayRuntimeFactory =
        object : GoogleAppsScriptRelayRuntimeFactory {
            override fun create(): RipDpiRelayRuntime =
                error("Google Apps Script relay runtime factory is not configured")
        },
    private val cloudflarePublishRuntimeFactory: CloudflarePublishRuntimeFactory =
        object : CloudflarePublishRuntimeFactory {
            override fun create(): RipDpiRelayRuntime = error("Cloudflare publish runtime factory is not configured")
        },
    private val pluggableTransportRuntimeFactory: PluggableTransportRuntimeFactory =
        object : PluggableTransportRuntimeFactory {
            override fun create(): RipDpiRelayRuntime = error("Pluggable transport runtime factory is not configured")
        },
    private val runtimeConfigResolver: UpstreamRelayRuntimeConfigResolver,
    private val networkMode: RelayRuntimeNetworkMode = RelayRuntimeNetworkMode.Proxy,
    private val initialRelayRaceRunnerFactory: InitialRelayRaceRunnerFactory = InitialRelayRaceRunnerFactory(),
    private val relayActiveProbe: RelayActiveProbe = OkHttpRelayActiveProbe(),
    private val stopTimeoutMillis: Long = 5_000L,
) {
    constructor(
        scope: CoroutineScope,
        dispatcher: CoroutineDispatcher,
        relayFactory: RipDpiRelayFactory,
        naiveProxyRuntimeFactory: NaiveProxyRuntimeFactory,
        googleAppsScriptRelayRuntimeFactory: GoogleAppsScriptRelayRuntimeFactory =
            object : GoogleAppsScriptRelayRuntimeFactory {
                override fun create(): RipDpiRelayRuntime =
                    error("Google Apps Script relay runtime factory is not configured")
            },
        cloudflarePublishRuntimeFactory: CloudflarePublishRuntimeFactory =
            object : CloudflarePublishRuntimeFactory {
                override fun create(): RipDpiRelayRuntime =
                    error("Cloudflare publish runtime factory is not configured")
            },
        pluggableTransportRuntimeFactory: PluggableTransportRuntimeFactory =
            object : PluggableTransportRuntimeFactory {
                override fun create(): RipDpiRelayRuntime =
                    error("Pluggable transport runtime factory is not configured")
            },
        relayProfileStore: RelayProfileStore,
        relayCredentialStore: RelayCredentialStore,
        selectorRelayRuntimeProfileResolver: SelectorRelayRuntimeProfileResolver,
        resolverDependencies: UpstreamRelayResolverDependencies = UpstreamRelayResolverDependencies(),
        networkMode: RelayRuntimeNetworkMode = RelayRuntimeNetworkMode.Proxy,
    ) : this(
        scope = scope,
        dispatcher = dispatcher,
        relayFactory = relayFactory,
        naiveProxyRuntimeFactory = naiveProxyRuntimeFactory,
        googleAppsScriptRelayRuntimeFactory = googleAppsScriptRelayRuntimeFactory,
        cloudflarePublishRuntimeFactory = cloudflarePublishRuntimeFactory,
        pluggableTransportRuntimeFactory = pluggableTransportRuntimeFactory,
        runtimeConfigResolver =
            createDefaultUpstreamRelayRuntimeConfigResolver(
                relayProfileStore = relayProfileStore,
                relayCredentialStore = relayCredentialStore,
                selectorRelayRuntimeProfileResolver = selectorRelayRuntimeProfileResolver,
                masquePrivacyPassProvider = resolverDependencies.masquePrivacyPassProvider,
                torRuntimePathProvider = resolverDependencies.torRuntimeProviders.pathProvider,
                torPluggableTransportProvider = resolverDependencies.torRuntimeProviders.pluggableTransportProvider,
            ),
        networkMode = networkMode,
    )

    private var activeSlot: RelayRuntimeSlot? = null
    private val pendingSlots = ConcurrentHashMap.newKeySet<RelayRuntimeSlot>()

    val hasOwnedRuntime: Boolean
        get() = activeSlot != null || pendingSlots.isNotEmpty()

    val localNetworkDependent: Boolean
        get() = activeSlot?.localNetworkDependent == true

    fun requireConsumedConfiguration(): ConsumedUpstreamConfiguration = checkNotNull(activeSlot).consumedConfiguration

    suspend fun start(
        requirements: EgressRequirements,
        config: RipDpiRelayConfig,
        inputs: RelayResolutionInputs,
        expectedSelection: RuntimeConfigurationSelection?,
        onUnexpectedExit: suspend (SupervisorExitCause) -> Unit,
        verifyEgress: Boolean = false,
    ): StartedRelayRuntime {
        check(!hasOwnedRuntime) { "Relay runtime is already active" }
        val slot =
            startSlot(
                config = config,
                inputs = inputs,
                expectedSelection = expectedSelection,
                localPortOverride = EphemeralPort.takeIf { expectedSelection == null },
                requirements = requirements,
                onUnexpectedExit = onUnexpectedExit,
                verifyEgress = verifyEgress,
            )
        promoteSlot(slot)
        return StartedRelayRuntime(
            kind = checkNotNull(slot.consumedConfiguration.selection.relayKind),
            profileId = checkNotNull(slot.consumedConfiguration.selection.profileId),
            udpEnabled = slot.udpEnabled,
            endpoint = checkNotNull(slot.endpoint),
        )
    }

    suspend fun startRace(
        plan: InitialRelayRacePlan,
        inputs: RelayResolutionInputs,
        expectedSelection: RuntimeConfigurationSelection,
        onUnexpectedExit: suspend (SupervisorExitCause) -> Unit,
        onState: (InitialTransportRaceSnapshot) -> Unit = {},
    ): PromotedRelayRuntime {
        check(!hasOwnedRuntime) { "Relay runtime is already active" }
        return initialRelayRaceRunnerFactory
            .create(
                startCandidate = { candidate ->
                    startSlot(
                        config =
                            RipDpiRelayConfig(
                                enabled = true,
                                kind = candidate.relayKind,
                                profileId = candidate.profileId,
                            ),
                        inputs = inputs,
                        expectedSelection = expectedSelection,
                        localPortOverride = EphemeralPort,
                        requirements = plan.requirements,
                        onUnexpectedExit = onUnexpectedExit,
                        expectedCandidate = candidate,
                    )
                },
                promoteCandidate = ::promoteSlot,
                stopDiscardedCandidates = ::stopDiscardedSlots,
            ).run(plan, onState)
    }

    private suspend fun startSlot(
        config: RipDpiRelayConfig,
        inputs: RelayResolutionInputs,
        expectedSelection: RuntimeConfigurationSelection?,
        localPortOverride: Int?,
        requirements: EgressRequirements,
        onUnexpectedExit: suspend (SupervisorExitCause) -> Unit,
        expectedCandidate: InitialRelayCandidate? = null,
        verifyEgress: Boolean = false,
    ): RelayRuntimeSlot {
        val configResolution =
            if (runtimeConfigResolver is LocalNetworkAwareRelayRuntimeConfigResolver) {
                runtimeConfigResolver.resolveWithLocalNetworkDependency(config, inputs, expectedSelection)
            } else {
                LocalNetworkAwareRelayConfigResolution(
                    config = runtimeConfigResolver.resolve(config, inputs, expectedSelection),
                    localNetworkDependent = false,
                )
            }
        validateInitialCandidateIdentity(configResolution.config, expectedCandidate)
        // Loopback is reachable by every installed app, including helper and wrapper listeners.
        val listenerCredentials = LocalSocksCredentials.generate()
        val resolvedConfig =
            configResolution.config
                .let { resolved ->
                    if (localPortOverride == null) resolved else resolved.copy(localSocksPort = localPortOverride)
                }.withNetworkMode(networkMode)
                .copy(
                    localSocksUsername = listenerCredentials.username,
                    localSocksPassword = listenerCredentials.password,
                )
        validateRelayEgressRequirements(resolvedConfig, requirements)
        val slot =
            launchSlot(resolvedConfig, listenerCredentials, configResolution.localNetworkDependent, onUnexpectedExit)
        val runtime = slot.runtime
        @Suppress("TooGenericExceptionCaught")
        try {
            runtime.awaitReady()
            val endpoint = resolveLocalProxyEndpoint(runtime.pollTelemetry(), authToken = null)
            LocalSocksCredentialRegistry.register(endpoint.host, endpoint.port, listenerCredentials)
            slot.endpoint =
                endpoint.copy(username = listenerCredentials.username, password = listenerCredentials.password)
            // The completion handler may have run before the endpoint existed.
            if (slot.job.isCompleted) slot.releaseListenerCredentials()
            // The native relay reports ready once its listener binds; only traffic proves the server answers.
            if (verifyEgress && helperRuntimeFactory(resolvedConfig) == null) {
                requireRelayEgress(checkNotNull(slot.endpoint))
            }
            return slot
        } catch (readinessError: CancellationException) {
            cleanupFailedStart(slot)
            throw readinessError
        } catch (unreachable: InitialTransportSelectionException) {
            cleanupFailedStart(slot)
            throw unreachable
        } catch (
            @Suppress("TooGenericExceptionCaught") readinessError: Exception,
        ) {
            failStartup(slot, readinessError)
        }
    }

    private fun launchSlot(
        resolvedConfig: ResolvedRipDpiRelayConfig,
        listenerCredentials: LocalSocksCredentials,
        localNetworkDependent: Boolean,
        onUnexpectedExit: suspend (SupervisorExitCause) -> Unit,
    ): RelayRuntimeSlot {
        val runtime = createRuntime(resolvedConfig)
        val stopRequested = AtomicBoolean(false)
        val shouldReportExit = AtomicBoolean(false)

        val exitCause = CompletableDeferred<SupervisorExitCause>()
        val job =
            scope.launch(dispatcher, start = CoroutineStart.UNDISPATCHED) {
                try {
                    val result = runCatching { runtime.start(resolvedConfig) }
                    val stopping = stopRequested.get()
                    // A helper killed by signal exits with 128+signal; a requested stop is never a crash.
                    exitCause.complete(
                        if (stopping && result.isSuccess) {
                            SupervisorExitCause.ExpectedStop
                        } else {
                            result.toSupervisorExitCause(stopRequested = stopping)
                        },
                    )
                } finally {
                    if (!exitCause.isCompleted) {
                        exitCause.complete(
                            Result
                                .failure<Int>(CancellationException("Relay job cancelled"))
                                .toSupervisorExitCause(stopRequested = stopRequested.get()),
                        )
                    }
                }
            }
        val slot =
            RelayRuntimeSlot(
                runtime = runtime,
                job = job,
                exitCause = exitCause,
                stopRequested = stopRequested,
                shouldReportExit = shouldReportExit,
                exitReported = AtomicBoolean(false),
                onUnexpectedExit = onUnexpectedExit,
                udpEnabled = resolvedConfig.udpEnabled,
                localNetworkDependent = localNetworkDependent,
                consumedConfiguration = ConsumedUpstreamConfiguration.relay(resolvedConfig),
                listenerCredentials = listenerCredentials,
            )

        job.invokeOnCompletion {
            // A listener that exited on its own no longer owns its port; drop its credentials now.
            slot.releaseListenerCredentials()
            scope.launch(dispatcher) {
                if (activeSlot !== slot) {
                    return@launch
                }
                if (!shouldReportExit.get()) {
                    return@launch
                }
                reportExitIfNeeded(slot)
            }
        }

        return slot
    }

    private suspend fun failStartup(
        slot: RelayRuntimeSlot,
        readinessError: Exception,
    ): Nothing {
        cleanupFailedStart(slot)
        val startupCause =
            (slot.exitCause.await() as? SupervisorExitCause.StartupFailure)
                ?: SupervisorExitCause.StartupFailure(readinessError)
        throw SupervisorStartupFailureException(startupCause)
    }

    /** cancel-safe: the probe is bounded by its own call timeout and closes its socket on cancellation. */
    private suspend fun requireRelayEgress(endpoint: LocalProxyEndpoint) {
        val result =
            relayActiveProbe.probe(
                endpoint = endpoint,
                url = ConnectivityCheckProbeUrl,
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
            )
        if (!result.succeeded) {
            throw InitialTransportSelectionException("Relay server could not be reached")
        }
    }

    private suspend fun cleanupFailedStart(slot: RelayRuntimeSlot) {
        slot.shouldReportExit.set(false)
        val cleanupFailure = runCatching { withContext(NonCancellable) { stopSlot(slot) } }.exceptionOrNull()
        if (cleanupFailure is RuntimeCleanupPendingException) throw cleanupFailure
    }

    suspend fun stop() {
        val slots =
            buildList {
                activeSlot?.let(::add)
                addAll(pendingSlots)
            }.distinct()
        var stopFailure: Throwable? = null
        for (slot in slots) {
            runCatching { stopSlot(slot) }
                .onFailure { failure ->
                    val previous = stopFailure
                    if (failure is RuntimeCleanupPendingException && previous !is RuntimeCleanupPendingException) {
                        previous?.let(failure::addSuppressed)
                        stopFailure = failure
                    } else if (previous == null) {
                        stopFailure = failure
                    } else {
                        previous.addSuppressed(failure)
                    }
                }
        }
        stopFailure?.let { throw it }
    }

    private suspend fun stopSlot(slot: RelayRuntimeSlot) {
        val outcome =
            runCatching {
                slot.stopRequested.set(true)
                slot.runtime.stop()
                val stopped =
                    withTimeoutOrNull(stopTimeoutMillis) {
                        slot.job.join()
                        true
                    } == true
                if (!stopped && !slot.job.isCompleted) throw RuntimeCleanupPendingException()
                reportExitIfNeeded(slot)
            }
        val failure = outcome.exceptionOrNull()
        if (failure is Exception && !slot.job.isCompleted) {
            pendingSlots.add(slot)
            throw failure as? RuntimeCleanupPendingException ?: RuntimeCleanupPendingException(failure)
        }
        if (activeSlot === slot) activeSlot = null
        pendingSlots.remove(slot)
        slot.releaseListenerCredentials()
        outcome.getOrThrow()
    }

    fun detachCompleted() {
        if (activeSlot?.job?.isCompleted == true) detach()
    }

    fun detach() {
        activeSlot?.shouldReportExit?.set(false)
        activeSlot?.releaseListenerCredentials()
        activeSlot = null
    }

    suspend fun pollTelemetry(): RuntimeTelemetryOutcome {
        val runtime = activeSlot?.runtime ?: return RuntimeTelemetryOutcome.NoData
        return runCatching { runtime.pollTelemetry() }
            .fold(
                onSuccess = { RuntimeTelemetryOutcome.Snapshot(it) },
                onFailure = { error ->
                    RuntimeTelemetryOutcome.EngineError(
                        message = error.message ?: "Relay telemetry polling failed",
                        causeClass = error.javaClass.name,
                    )
                },
            )
    }

    private fun createRuntime(config: ResolvedRipDpiRelayConfig): RipDpiRelayRuntime =
        helperRuntimeFactory(config)?.invoke() ?: relayFactory.create()

    /** The non-native runtime for [config], or `null` when the native relay serves it. */
    private fun helperRuntimeFactory(config: ResolvedRipDpiRelayConfig): (() -> RipDpiRelayRuntime)? =
        when {
            config.kind == RelayKindNaiveProxy -> {
                naiveProxyRuntimeFactory::create
            }

            config.kind == RelayKindGoogleAppsScript -> {
                googleAppsScriptRelayRuntimeFactory::create
            }

            config.kind == RelayKindCloudflareTunnel &&
                config.cloudflareTunnelMode == RelayCloudflareTunnelModePublishLocalOrigin -> {
                cloudflarePublishRuntimeFactory::create
            }

            isPluggableTransportRelay(config.kind) -> {
                pluggableTransportRuntimeFactory::create
            }

            else -> {
                null
            }
        }

    private fun RelayRuntimeSlot.releaseListenerCredentials() {
        val endpoint = endpoint ?: return
        val credentials = listenerCredentials ?: return
        LocalSocksCredentialRegistry.unregister(endpoint.host, endpoint.port, credentials)
    }

    private suspend fun promoteSlot(slot: RelayRuntimeSlot) {
        slot.shouldReportExit.set(true)
        activeSlot = slot
        if (!slot.job.isActive) {
            reportExitIfNeeded(slot)
        }
    }

    private suspend fun reportExitIfNeeded(slot: RelayRuntimeSlot) {
        if (
            activeSlot === slot &&
            slot.shouldReportExit.get() &&
            slot.exitReported.compareAndSet(false, true)
        ) {
            slot.onUnexpectedExit(slot.exitCause.await())
        }
    }

    private suspend fun stopDiscardedSlots(
        slots: Collection<RelayRuntimeSlot>,
        winner: RelayRuntimeSlot?,
    ) {
        var cleanupFailure: Throwable? = null
        (slots + pendingSlots).distinct().filter { it !== winner }.forEach { slot ->
            slot.shouldReportExit.set(false)
            runCatching { stopSlot(slot) }
                .onFailure { failure ->
                    val previous = cleanupFailure
                    if (previous == null) {
                        cleanupFailure = failure
                    } else if (previous !== failure) {
                        previous.addSuppressed(failure)
                    }
                }
        }
        cleanupFailure?.let { throw it }
    }

    private companion object {
        const val EphemeralPort = 0
    }
}

internal data class TorRelayRuntimeProviders(
    val pathProvider: TorRuntimePathProvider = LocalTorRuntimePathProvider(),
    val pluggableTransportProvider: TorPluggableTransportProvider = UnconfiguredTorPluggableTransportProvider(),
)

internal open class UpstreamRelaySupervisorFactory
    @Inject
    constructor(
        private val relayFactory: RipDpiRelayFactory,
        private val naiveProxyRuntimeFactory: NaiveProxyRuntimeFactory,
        private val googleAppsScriptRelayRuntimeFactory: GoogleAppsScriptRelayRuntimeFactory,
        private val cloudflarePublishRuntimeFactory: CloudflarePublishRuntimeFactory,
        private val pluggableTransportRuntimeFactory: PluggableTransportRuntimeFactory,
        private val runtimeConfigResolver: UpstreamRelayRuntimeConfigResolver,
    ) {
        constructor(
            relayFactory: RipDpiRelayFactory,
            relayProfileStore: RelayProfileStore,
            relayCredentialStore: RelayCredentialStore,
            selectorRelayRuntimeProfileResolver: SelectorRelayRuntimeProfileResolver,
        ) : this(
            relayFactory,
            object : NaiveProxyRuntimeFactory {
                override fun create(): RipDpiRelayRuntime =
                    error("NaiveProxy runtime factory is not configured in this test harness")
            },
            object : GoogleAppsScriptRelayRuntimeFactory {
                override fun create(): RipDpiRelayRuntime =
                    error("Google Apps Script relay runtime factory is not configured in this test harness")
            },
            object : CloudflarePublishRuntimeFactory {
                override fun create(): RipDpiRelayRuntime =
                    error("Cloudflare publish runtime factory is not configured in this test harness")
            },
            object : PluggableTransportRuntimeFactory {
                override fun create(): RipDpiRelayRuntime =
                    error("Pluggable transport runtime factory is not configured in this test harness")
            },
            createDefaultUpstreamRelayRuntimeConfigResolver(
                relayProfileStore = relayProfileStore,
                relayCredentialStore = relayCredentialStore,
                selectorRelayRuntimeProfileResolver = selectorRelayRuntimeProfileResolver,
                masquePrivacyPassProvider = StaticMasquePrivacyPassProvider(),
                torRuntimePathProvider = LocalTorRuntimePathProvider(),
                torPluggableTransportProvider = UnconfiguredTorPluggableTransportProvider(),
            ),
        )

        open fun create(
            scope: CoroutineScope,
            dispatcher: CoroutineDispatcher,
            networkMode: RelayRuntimeNetworkMode = RelayRuntimeNetworkMode.Proxy,
        ): UpstreamRelaySupervisor =
            UpstreamRelaySupervisor(
                scope = scope,
                dispatcher = dispatcher,
                relayFactory = relayFactory,
                naiveProxyRuntimeFactory = naiveProxyRuntimeFactory,
                googleAppsScriptRelayRuntimeFactory = googleAppsScriptRelayRuntimeFactory,
                cloudflarePublishRuntimeFactory = cloudflarePublishRuntimeFactory,
                pluggableTransportRuntimeFactory = pluggableTransportRuntimeFactory,
                runtimeConfigResolver = runtimeConfigResolver,
                networkMode = networkMode,
            )
    }

internal class StaticMasquePrivacyPassProvider(
    private val available: Boolean = false,
    private val providerUrl: String = "",
    private val providerAuthToken: String? = null,
) : MasquePrivacyPassProvider {
    override fun isAvailable(): Boolean = available

    override fun buildStatus(): MasquePrivacyPassBuildStatus =
        if (available) {
            MasquePrivacyPassBuildStatus.Available
        } else {
            MasquePrivacyPassBuildStatus.MissingProviderUrl
        }

    override fun readinessFor(
        config: RipDpiRelayConfig,
        credentials: RelayCredentialRecord?,
    ): MasquePrivacyPassReadiness =
        if (available) {
            MasquePrivacyPassReadiness.Ready
        } else {
            MasquePrivacyPassReadiness.MissingProviderUrl
        }

    override suspend fun resolve(
        profileId: String,
        config: RipDpiRelayConfig,
        credentials: RelayCredentialRecord?,
    ): MasquePrivacyPassRuntimeConfig? =
        if (available) {
            MasquePrivacyPassRuntimeConfig(
                providerUrl = providerUrl,
                providerAuthToken = providerAuthToken,
            )
        } else {
            null
        }
}

private fun validateInitialCandidateIdentity(
    resolved: ResolvedRipDpiRelayConfig,
    expected: InitialRelayCandidate?,
) {
    if (expected != null && (resolved.kind != expected.relayKind || resolved.profileId != expected.profileId)) {
        throw InitialTransportSelectionException("Initial relay candidate changed during configuration resolution")
    }
}
