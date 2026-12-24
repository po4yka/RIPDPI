package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.policy.applied.toRuntimeStartEvidence
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.supervisor.RuleServerRelays
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.runtime.coordinator.buildLogContext
import com.poyka.ripdpi.service.runtime.coordinator.withLogContext
import com.poyka.ripdpi.service.runtime.policy.rejectCommandLineWithServer
import com.poyka.ripdpi.service.runtime.session.ProxyRuntimeSession
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import javax.inject.Inject

internal class ProxyRuntimeSupervisorBundle
    @Inject
    constructor(
        val upstreamRelaySupervisor: UpstreamRelaySupervisor,
        val warpRuntimeSupervisor: WarpRuntimeSupervisor,
        val amneziaWgRuntimeSupervisor: AmneziaWgRuntimeSupervisor,
        val proxyRuntimeSupervisor: ProxyRuntimeSupervisor,
        private val ruleServerRelays: RuleServerRelays?,
    ) {
        val localNetworkDependent: Boolean
            get() =
                upstreamRelaySupervisor.localNetworkDependent || ruleServerRelays?.localNetworkDependent == true

        fun createStack(statusReporter: ServiceStatusReporter) =
            SharedProxyRuntimeStack(
                upstreamRelaySupervisor = upstreamRelaySupervisor,
                warpRuntimeSupervisor = warpRuntimeSupervisor,
                amneziaWgRuntimeSupervisor = amneziaWgRuntimeSupervisor,
                proxyRuntimeSupervisor = proxyRuntimeSupervisor,
                ruleServerRelays = ruleServerRelays,
                clearForeignRelayFailed = statusReporter::clearForeignRelayFailed,
            )

        suspend fun startProxy(
            stack: SharedProxyRuntimeStack,
            statusReporter: ServiceStatusReporter,
            session: ProxyRuntimeSession,
            resolution: ConnectionPolicyResolution,
            failAndStop: (FailureReason?) -> Unit,
        ): RuntimeStartEvidence {
            resolution.rejectCommandLineWithServer()
            val exits =
                ProxySupervisorExitHandler(
                    upstreamRelaySupervisor = upstreamRelaySupervisor,
                    warpRuntimeSupervisor = warpRuntimeSupervisor,
                    amneziaWgRuntimeSupervisor = amneziaWgRuntimeSupervisor,
                    proxyRuntimeSupervisor = proxyRuntimeSupervisor,
                    markForeignRelayFailed = statusReporter::markForeignRelayFailed,
                    failAndStop = failAndStop,
                )
            val startResult =
                stack.start(
                    requestedWarpReference = resolution.requestedConfiguration.warpReference,
                    networkScopeKey = resolution.networkScopeKey,
                    relayInputs = resolution.requestedConfiguration.relayInputs,
                    requestedSelection = resolution.requestedConfiguration.selection,
                    proxyPreferences =
                        resolution.proxyPreferences.withLogContext(
                            session.buildLogContext(session.currentActiveConnectionPolicy),
                        ),
                    onRelayExit = exits::handleRelayExit,
                    onWarpExit = exits::handleWarpExit,
                    onAwgExit = exits::handleAwgExit,
                    onProxyExit = exits::handleProxyExit,
                    onRuleServerPortLost = exits::handleRuleServerPortLost,
                )
            return startResult.toRuntimeStartEvidence()
        }
    }
