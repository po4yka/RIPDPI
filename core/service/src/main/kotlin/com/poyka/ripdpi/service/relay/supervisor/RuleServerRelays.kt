package com.poyka.ripdpi.service.relay.supervisor

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.routing.DestinationRoutingUpstream
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.rules.canServeRules
import com.poyka.ripdpi.data.rules.ruleTargetId
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal class RuleServerRelays(
    private val profileStore: RelayProfileStore,
    private val createSupervisor: () -> UpstreamRelaySupervisor,
) {
    private var supervisors: List<UpstreamRelaySupervisor> = emptyList()

    private var ports = RuleServerPorts()

    val localNetworkDependent: Boolean
        get() = supervisors.any(UpstreamRelaySupervisor::localNetworkDependent)

    val hasOwnedRuntime: Boolean
        get() = supervisors.any(UpstreamRelaySupervisor::hasOwnedRuntime)

    suspend fun start(
        ids: Set<Long>,
        inputs: RelayResolutionInputs,
        onPortLost: () -> Unit,
    ): List<DestinationRoutingUpstream> {
        check(!hasOwnedRuntime) { "Rule servers are already active" }
        if (ids.isEmpty()) return emptyList()
        val servers = storedProfiles().filter { ruleTargetId(it.id) in ids && it.canServeRules() }
        val pairs = servers.map { it to createSupervisor() }
        supervisors = pairs.map { it.second }
        val sessionPorts = RuleServerPorts().also { ports = it }
        val started =
            coroutineScope {
                pairs
                    .map { (profile, supervisor) ->
                        async {
                            supervisor.startServer(profile, inputs) {
                                if (!sessionPorts.tryHoldAfterStop(ruleTargetId(profile.id))) onPortLost()
                            }
                        }
                    }.awaitAll()
            }
        return sessionPorts.handToProxy(started.filterNotNull())
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun storedProfiles(): List<RelayProfileRecord> =
        try {
            profileStore.list()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Logger.w { "Rule servers are not readable (${error.javaClass.simpleName}); their rules stay blocked" }
            emptyList()
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun UpstreamRelaySupervisor.startServer(
        profile: RelayProfileRecord,
        inputs: RelayResolutionInputs,
        onStopped: () -> Unit,
    ): DestinationRoutingUpstream? =
        try {
            val endpoint =
                start(
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                    config = RipDpiRelayConfig(enabled = true, kind = profile.kind, profileId = profile.id),
                    inputs = inputs,
                    expectedSelection = null,
                    onUnexpectedExit = { cause ->
                        if (cause !is SupervisorExitCause.ExpectedStop) {
                            Logger.w { "A rule server stopped; its rules stay blocked" }
                            onStopped()
                        }
                    },
                ).endpoint
            DestinationRoutingUpstream(
                id = ruleTargetId(profile.id),
                port = endpoint.port,
                credentials =
                    LocalSocksCredentials(checkNotNull(endpoint.username), checkNotNull(endpoint.password)),
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Logger.w { "A rule server did not start (${error.javaClass.simpleName}); its rules stay blocked" }
            null
        }

    suspend fun stop() {
        ports.release()
        val failures =
            coroutineScope {
                supervisors.map { async { runCatching { it.stop() }.exceptionOrNull() } }.awaitAll()
            }.filterNotNull()
        supervisors = supervisors.filter(UpstreamRelaySupervisor::hasOwnedRuntime)
        (failures.firstOrNull { it is RuntimeCleanupPendingException } ?: failures.firstOrNull())?.let { throw it }
    }

    fun detachCompleted() = supervisors.forEach(UpstreamRelaySupervisor::detachCompleted)
}
