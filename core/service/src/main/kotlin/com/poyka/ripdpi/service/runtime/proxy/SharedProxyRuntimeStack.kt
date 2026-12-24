package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.core.awgConfigOrNull
import com.poyka.ripdpi.core.isUdpAssociateEnabled
import com.poyka.ripdpi.core.localSocksCredentialsOrNull
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.core.ruleUpstreamIds
import com.poyka.ripdpi.core.warpConfigOrNull
import com.poyka.ripdpi.core.withAwgEgressPort
import com.poyka.ripdpi.core.withRelayRuntimeSelection
import com.poyka.ripdpi.core.withRuleUpstreams
import com.poyka.ripdpi.core.withUdpAssociateEnabled
import com.poyka.ripdpi.core.withWarpSocksAuth
import com.poyka.ripdpi.core.withoutAwgDnsServers
import com.poyka.ripdpi.data.InitialTransportRaceSnapshot
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.provider.awg.AmneziaWgLocalSocksPort
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import com.poyka.ripdpi.service.relay.model.InitialRelayRaceResult
import com.poyka.ripdpi.service.relay.supervisor.InitialRelayRacePlan
import com.poyka.ripdpi.service.relay.supervisor.PromotedRelayRuntime
import com.poyka.ripdpi.service.relay.supervisor.RuleServerRelays
import com.poyka.ripdpi.service.relay.supervisor.StartedRelayRuntime
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.runtime.activation.AwgEgressReadinessVerifier
import com.poyka.ripdpi.service.session.ProxyRuntimeStartResult
import com.poyka.ripdpi.service.session.config.ConsumedUpstreamConfiguration

/**
 * Composes the upstream relay, WireGuard egress, and proxy into a running stack.
 *
 * The two WireGuard egress transports are mutually exclusive; when an AWG request
 * is present ([awgConfigOrNull]) it takes precedence and its egress port is wired
 * into the proxy upstream via [withAwgEgressPort]. Otherwise the existing path
 * applies unchanged. Precedence is enforced here so the runtime is safe even if
 * the UI layer permits a contradictory config.
 */
internal class SharedProxyRuntimeStack(
    private val upstreamRelaySupervisor: UpstreamRelaySupervisor,
    private val warpRuntimeSupervisor: WarpRuntimeSupervisor,
    private val amneziaWgRuntimeSupervisor: AmneziaWgRuntimeSupervisor,
    private val proxyRuntimeSupervisor: ProxyRuntimeSupervisor,
    private val ruleServerRelays: RuleServerRelays? = null,
    private val awgEgressReadinessVerifier: AwgEgressReadinessVerifier =
        AwgEgressReadinessVerifier(amneziaWgRuntimeSupervisor),
    // Clears the sticky "foreign relay failed" signal. Invoked on every relay (re)start
    // and on stop so a clean session never inherits a previous session's Degraded state.
    private val clearForeignRelayFailed: () -> Unit = {},
    private val relayRuntimeSelectionRenderer:
        (RipDpiProxyPreferences, RipDpiRelayConfig, String, Int) -> RipDpiProxyPreferences =
        { preferences, selection, host, port ->
            preferences.withRelayRuntimeSelection(selection, host, port)
        },
) {
    val hasLiveProxy: Boolean
        get() = proxyRuntimeSupervisor.hasLiveProxy

    val hasOwnedRuntime: Boolean
        get() =
            proxyRuntimeSupervisor.runtime != null ||
                upstreamRelaySupervisor.hasOwnedRuntime ||
                ruleServerRelays?.hasOwnedRuntime == true ||
                warpRuntimeSupervisor.runtime != null ||
                amneziaWgRuntimeSupervisor.runtime != null

    suspend fun start(
        relayInputs: RelayResolutionInputs,
        requestedSelection: RuntimeConfigurationSelection,
        proxyPreferences: RipDpiProxyPreferences,
        requestedWarpReference: com.poyka.ripdpi.service.provider.warp.RequestedWarpRuntimeReference?,
        onRelayExit: suspend (SupervisorExitCause) -> Unit,
        onWarpExit: suspend (SupervisorExitCause) -> Unit,
        onAwgExit: suspend (SupervisorExitCause) -> Unit,
        onProxyExit: suspend (SupervisorExitCause) -> Unit,
        onRuleServerPortLost: () -> Unit,
        initialRelayRacePlan: InitialRelayRacePlan? = null,
        onInitialRelayRaceState: (InitialTransportRaceSnapshot) -> Unit = {},
        onInitialRelaySelected: (InitialRelayRaceResult) -> Unit = {},
        networkScopeKey: String? = null,
        verifyRelayEgress: Boolean = false,
    ): ProxyRuntimeStartResult {
        val selectedRelay = capturedSelectorRelay(requestedSelection)
        val awgRequest = proxyPreferences.awgConfigOrNull()?.let { it.copy(dnsServers = it.dnsServers.toList()) }
        check(selectedRelay == null || awgRequest == null) { "Selector selection conflicts with AWG" }
        val configuredEgressRequirements =
            EgressRequirements(
                tcpConnect = true,
                udpAssociate = proxyPreferences.isUdpAssociateEnabled(),
            )
        val relayRacePlan = initialRelayRacePlan.takeIf { selectedRelay == null }
        val egressRequirements = relayRacePlan?.requirements ?: configuredEgressRequirements
        check(egressRequirements.isSupportedSubsetOf(configuredEgressRequirements)) {
            "Initial relay plan requirements exceed the configured proxy capabilities"
        }
        var effectivePreferences =
            proxyPreferences.withoutAwgDnsServers().withEgressRequirements(
                egressRequirements,
                configuredEgressRequirements,
            )
        effectivePreferences = applyCapturedSelector(effectivePreferences, selectedRelay)
        if (awgRequest != null) {
            check(egressRequirements == configuredEgressRequirements) {
                "AWG readiness requirements must match the configured proxy capabilities"
            }
            // AWG is the egress: start the AWG supervisor and point the proxy
            // upstream at the AWG loopback port. WARP is not started — AWG wins.
            val awgCredentials = amneziaWgRuntimeSupervisor.start(awgRequest, onAwgExit)
            initialRelayRacePlan?.let { plan ->
                awgEgressReadinessVerifier.verify(
                    requestProfileId = awgRequest.profileId,
                    plan = plan,
                    onState = onInitialRelayRaceState,
                    onSelected = onInitialRelaySelected,
                )
            }
            effectivePreferences =
                effectivePreferences.withAwgEgressPort(AmneziaWgLocalSocksPort, awgRequest.dnsServers, awgCredentials)
        } else {
            effectivePreferences.relayConfigOrNull()?.let { relayConfig ->
                // A fresh relay start clears any stale foreign-relay-failed signal from a
                // previous session so this session does not begin in a Degraded state.
                clearForeignRelayFailed()
                if (relayRacePlan == null) {
                    val started =
                        upstreamRelaySupervisor.start(
                            config = relayConfig,
                            inputs = relayInputs,
                            expectedSelection = requestedSelection,
                            requirements = egressRequirements,
                            onUnexpectedExit = onRelayExit,
                            verifyEgress = verifyRelayEgress,
                        )
                    effectivePreferences = applyStartedRelay(effectivePreferences, started)
                } else {
                    val promoted =
                        upstreamRelaySupervisor.startRace(
                            plan = relayRacePlan,
                            inputs = relayInputs,
                            expectedSelection = requestedSelection,
                            onUnexpectedExit = onRelayExit,
                            onState = onInitialRelayRaceState,
                        )
                    effectivePreferences = applyStartedRelay(effectivePreferences, promoted.toStartedRelay())
                    onInitialRelaySelected(promoted.result)
                }
            }
            proxyPreferences.warpConfigOrNull()?.let { warpConfig ->
                val credentials = startWarp(warpConfig, requestedWarpReference, networkScopeKey, onWarpExit)
                effectivePreferences = effectivePreferences.withWarpSocksAuth(credentials)
            }
        }

        val consumed = consumedUpstreams(awgRequest != null, effectivePreferences, proxyPreferences)
        val finalPreferences = withRuleServers(effectivePreferences, relayInputs, onRuleServerPortLost)
        return proxyRuntimeSupervisor.start(finalPreferences, onProxyExit).copy(
            consumedUpstreams = consumed,
            requestedWarpPatch =
                if (awgRequest == null && proxyPreferences.warpConfigOrNull() != null) {
                    warpRuntimeSupervisor.requestedProvisioningPatch
                } else {
                    null
                },
        )
    }

    private suspend fun withRuleServers(
        preferences: RipDpiProxyPreferences,
        inputs: RelayResolutionInputs,
        onPortLost: () -> Unit,
    ): RipDpiProxyPreferences {
        val servers =
            ruleServerRelays?.start(preferences.ruleUpstreamIds(), inputs, onPortLost) ?: return preferences
        return preferences.withRuleUpstreams(servers)
    }

    private suspend fun startWarp(
        config: RipDpiWarpConfig,
        reference: com.poyka.ripdpi.service.provider.warp.RequestedWarpRuntimeReference?,
        networkScopeKey: String?,
        onExit: suspend (SupervisorExitCause) -> Unit,
    ): LocalSocksCredentials {
        val credentials = LocalSocksCredentials.generate()
        warpRuntimeSupervisor.start(config.copy(localSocksAuth = credentials), reference, networkScopeKey, onExit)
        return credentials
    }

    private fun capturedSelectorRelay(requestedSelection: RuntimeConfigurationSelection): RipDpiRelayConfig? =
        requestedSelection.selectorGroupId?.let {
            check(
                requestedSelection.selectorMemberId != null && requestedSelection.profileId != null &&
                    requestedSelection.relayKind != null,
            ) { "Incomplete captured selector selection" }
            RipDpiRelayConfig(
                enabled = true,
                kind = checkNotNull(requestedSelection.relayKind),
                profileId = checkNotNull(requestedSelection.profileId),
            )
        }

    private fun applyCapturedSelector(
        preferences: RipDpiProxyPreferences,
        selectedRelay: RipDpiRelayConfig?,
    ): RipDpiProxyPreferences {
        if (selectedRelay == null) return preferences
        val effectivePreferences =
            relayRuntimeSelectionRenderer(
                preferences,
                selectedRelay,
                selectedRelay.localSocksHost,
                selectedRelay.localSocksPort,
            )
        check(effectivePreferences.relayConfigOrNull()?.profileId == selectedRelay.profileId) {
            "Captured selector relay was not applied to proxy preferences"
        }
        return effectivePreferences
    }

    private fun consumedUpstreams(
        hasAwg: Boolean,
        effectivePreferences: RipDpiProxyPreferences,
        proxyPreferences: RipDpiProxyPreferences,
    ): List<ConsumedUpstreamConfiguration> =
        if (hasAwg) {
            listOf(amneziaWgRuntimeSupervisor.requireConsumedConfiguration())
        } else {
            buildList {
                if (effectivePreferences.relayConfigOrNull() !=
                    null
                ) {
                    add(upstreamRelaySupervisor.requireConsumedConfiguration())
                }
                if (proxyPreferences.warpConfigOrNull() !=
                    null
                ) {
                    add(warpRuntimeSupervisor.requireConsumedConfiguration())
                }
            }
        }

    private fun PromotedRelayRuntime.toStartedRelay(): StartedRelayRuntime =
        StartedRelayRuntime(
            kind = result.selectedCandidate.relayKind,
            profileId = result.selectedCandidate.profileId,
            udpEnabled = udpEnabled,
            endpoint = endpoint,
        )

    private fun applyStartedRelay(
        preferences: RipDpiProxyPreferences,
        started: StartedRelayRuntime,
    ): RipDpiProxyPreferences {
        val effectivePreferences =
            relayRuntimeSelectionRenderer(
                preferences,
                RipDpiRelayConfig(
                    enabled = true,
                    kind = started.kind,
                    profileId = started.profileId,
                    udpEnabled = started.udpEnabled,
                    localSocksCredentials =
                        localSocksCredentialsOrNull(started.endpoint.username, started.endpoint.password),
                ),
                started.endpoint.host,
                started.endpoint.port,
            )
        val renderedRelay = effectivePreferences.relayConfigOrNull()
        check(
            renderedRelay != null &&
                renderedRelay.enabled &&
                renderedRelay.kind == started.kind &&
                renderedRelay.profileId == started.profileId &&
                renderedRelay.udpEnabled == started.udpEnabled &&
                renderedRelay.localSocksHost == started.endpoint.host &&
                renderedRelay.localSocksPort == started.endpoint.port &&
                renderedRelay.localSocksCredentials?.username == started.endpoint.username &&
                renderedRelay.localSocksCredentials?.password == started.endpoint.password,
        ) {
            "Started relay configuration was not applied to proxy preferences"
        }
        return effectivePreferences
    }

    private fun EgressRequirements.isSupportedSubsetOf(configured: EgressRequirements): Boolean =
        (!tcpConnect || configured.tcpConnect) &&
            (!udpAssociate || configured.udpAssociate) &&
            (udpAssociateTarget == null || udpAssociateTarget == configured.udpAssociateTarget)

    private fun RipDpiProxyPreferences.withEgressRequirements(
        effective: EgressRequirements,
        configured: EgressRequirements,
    ): RipDpiProxyPreferences =
        if (effective.udpAssociate == configured.udpAssociate) {
            this
        } else {
            withUdpAssociateEnabled(effective.udpAssociate)
        }

    suspend fun stop(skipRuntimeShutdown: Boolean) {
        if (skipRuntimeShutdown) {
            detachCompletedRuntimes()
        }

        clearForeignRelayFailed()
        var stopFailure: Throwable? = null
        val stopActions =
            listOf<suspend () -> Unit>(
                proxyRuntimeSupervisor::stop,
                warpRuntimeSupervisor::stop,
                amneziaWgRuntimeSupervisor::stop,
                upstreamRelaySupervisor::stop,
                { if (proxyRuntimeSupervisor.runtime == null) ruleServerRelays?.stop() },
            )
        for (stopAction in stopActions) {
            runCatching { stopAction() }
                .onFailure { error ->
                    val previousFailure = stopFailure
                    if (error is RuntimeCleanupPendingException && previousFailure !is RuntimeCleanupPendingException) {
                        previousFailure?.let(error::addSuppressed)
                        stopFailure = error
                    } else if (previousFailure == null) {
                        stopFailure = error
                    } else {
                        previousFailure.addSuppressed(error)
                    }
                }
        }
        stopFailure?.let { throw it }
    }

    /** Release exited workers only. Live siblings must still receive stop and join. */
    fun detachCompletedRuntimes() {
        clearForeignRelayFailed()
        upstreamRelaySupervisor.detachCompleted()
        ruleServerRelays?.detachCompleted()
        warpRuntimeSupervisor.detachCompleted()
        amneziaWgRuntimeSupervisor.detachCompleted()
        proxyRuntimeSupervisor.detachCompleted()
    }
}
