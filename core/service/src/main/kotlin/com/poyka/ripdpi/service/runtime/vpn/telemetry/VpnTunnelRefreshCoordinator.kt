package com.poyka.ripdpi.service.runtime.vpn.telemetry

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.RuntimeCommandSupersededException
import com.poyka.ripdpi.service.runtime.coordinator.buildLogContext
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.runtime.vpn.dns.ResolverRefreshPlan
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnDnsPolicyCoordinator
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.tunnel.dnsOnlyConfigurationInput
import com.poyka.ripdpi.service.telemetry.snapshot.VpnTelemetrySnapshot
import com.poyka.ripdpi.service.vpn.dns.isSyntheticDnsPoolUsedUp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class VpnTunnelRefreshCoordinator(
    private val dependencies: VpnTunnelRefreshDependencies,
    private val state: VpnTelemetryStateAccess,
    private val callbacks: VpnTunnelRefreshCallbacks,
) {
    @Suppress("TooGenericExceptionCaught")
    suspend fun refreshIfNeeded(
        session: VpnRuntimeSession,
        interfacePolicyChangeObserved: Boolean = false,
        forceTunnelRebuild: Boolean = false,
        recovery: Boolean = false,
        expectedTunnelGeneration: Long? = null,
    ) {
        dependencies.mutex.withLock {
            val activeSession = state.runtimeSession()
            val canRefresh =
                state.status() == ServiceStatus.Connected &&
                    dependencies.vpnTunnelRuntime.isRunning &&
                    activeSession?.runtimeId == session.runtimeId &&
                    isCurrentTunnelGeneration(expectedTunnelGeneration)
            if (!canRefresh) return@withLock
            val refreshSession = checkNotNull(activeSession)
            val latestRefreshPlan = planRefreshOrFail(refreshSession) ?: return@withLock
            val latestConnectionPolicy = checkNotNull(latestRefreshPlan.connectionPolicy)
            if (latestRefreshPlan.requiresRuntimeRecompose) {
                try {
                    val policy =
                        latestRefreshPlan.packetBackend?.prepare?.invoke(latestConnectionPolicy)
                            ?: latestConnectionPolicy
                    callbacks.recomposeRuntimeForPolicyChange(refreshSession, policy)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeCommandSupersededException) {
                    Logger.i(tag = LogTags.SERVICE) { "VPN policy refresh yielded to a newer runtime command" }
                } catch (error: Exception) {
                    failCurrentGeneration(refreshSession, error)
                }
                return@withLock
            }
            if (!forceTunnelRebuild && !latestRefreshPlan.requiresTunnelRebuild) {
                val interfacePolicyRebuildRequired =
                    interfacePolicyChangeObserved && dependencies.vpnTunnelRuntime.requiresInterfacePolicyRebuild()
                if (!interfacePolicyRebuildRequired) return@withLock
            }
            try {
                callbacks.beginDnsRefresh(refreshSession, latestConnectionPolicy)
                refreshSession.suspendInPathLease()
                val endpoint =
                    checkNotNull(state.currentLocalProxyEndpoint()) {
                        "VPN tunnel refresh requires an active local proxy endpoint"
                    }
                dependencies.vpnTunnelRuntime.rebuild(
                    configurationInput =
                        dependencies.vpnTunnelRuntime.dnsOnlyConfigurationInput(
                            latestConnectionPolicy.requestedConfiguration.tunnelInput,
                        ),
                    activeDns = latestConnectionPolicy.activeDns,
                    overrideReason = latestConnectionPolicy.resolverFallbackReason,
                    logContext = refreshSession.buildLogContext(refreshSession.currentActiveConnectionPolicy),
                    localProxyEndpoint = endpoint,
                    splitStrictDnsPolicy = latestConnectionPolicy.splitStrictDnsPolicy,
                    profileInterface = dependencies.vpnTunnelRuntime.consumedProfileInterface,
                    forceTunnelDns = dependencies.vpnTunnelRuntime.consumedForceTunnelDns,
                    sharedProxyPath = dependencies.vpnTunnelRuntime.requireReadyEvidence().sharedProxyPath,
                    recovery = recovery,
                )
                dependencies.vpnTunnelRuntime.publishInPathLease(refreshSession, endpoint)
                callbacks.updateRuntimeDnsState(refreshSession, latestConnectionPolicy)
                callbacks.confirmDnsRefresh(refreshSession, latestConnectionPolicy)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeCommandSupersededException) {
                // The claim in beginDnsRefresh runs before any tunnel or session change. The telemetry poll calls
                // this refresh again, so the saved policy still applies if the newer command ends without it.
                Logger.i(tag = LogTags.SERVICE) { "VPN tunnel refresh yielded to a newer runtime command" }
            } catch (error: Exception) {
                failCurrentGeneration(refreshSession, error)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun planRefreshOrFail(session: VpnRuntimeSession): ResolverRefreshPlan? =
        try {
            dependencies.dnsPolicyCoordinator
                .planRefresh(
                    currentSignature = dependencies.vpnTunnelRuntime.currentDnsSignature,
                    currentDestinationRoutingDigest = session.currentDestinationRoutingDigest,
                    tunnelRunning = dependencies.vpnTunnelRuntime.isRunning,
                ).also { checkNotNull(it.connectionPolicy) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failCurrentGeneration(session, error)
            null
        }

    private suspend fun failCurrentGeneration(
        session: VpnRuntimeSession,
        error: Exception,
    ) {
        val isCurrentRuntimeGeneration =
            state.runtimeSession()?.runtimeId == session.runtimeId &&
                state.status() == ServiceStatus.Connected
        if (isCurrentRuntimeGeneration) callbacks.failTunnelRefresh(session, error)
    }

    /** Runs DNS recovery for [telemetry]; returns true when it refreshed the tunnel. */
    suspend fun recoverAndRefresh(
        session: VpnRuntimeSession,
        telemetry: VpnTelemetrySnapshot,
    ): Boolean {
        val recoverDns = recoverIfNeeded(session, telemetry)
        // The synthetic address pool belongs to one tunnel session and never reuses an address,
        // so only a new tunnel session restores DNS once the pool is used up.
        val poolUsedUp =
            isCurrentTunnelGeneration(telemetry.tunnelGeneration) &&
                isSyntheticDnsPoolUsedUp(telemetry.tunnelTelemetry.lastDnsError.orEmpty())
        if (recoverDns || poolUsedUp) {
            refreshIfNeeded(
                session,
                forceTunnelRebuild = poolUsedUp,
                recovery = true,
                expectedTunnelGeneration = telemetry.tunnelGeneration,
            )
        }
        return recoverDns || poolUsedUp
    }

    suspend fun recoverIfNeeded(
        session: VpnRuntimeSession,
        telemetry: VpnTelemetrySnapshot,
    ): Boolean =
        dependencies.mutex.withLock {
            val activeSession = state.runtimeSession()
            val currentSnapshot =
                telemetry.tunnelTelemetryStatus.state == RuntimeTelemetryState.Snapshot &&
                    isCurrentTunnelGeneration(telemetry.tunnelGeneration)
            val connectedSession =
                state.status() == ServiceStatus.Connected && activeSession?.runtimeId == session.runtimeId
            if (!currentSnapshot || !connectedSession || !dependencies.vpnTunnelRuntime.isForwarding) {
                return@withLock false
            }
            val recoverySession = checkNotNull(activeSession)
            dependencies.dnsPolicyCoordinator.maybeRecoverEncryptedDns(
                session = recoverySession,
                currentDnsSignature =
                    dependencies.vpnTunnelRuntime.currentDnsSignature ?: recoverySession.currentDnsSignature,
                telemetry = telemetry.tunnelTelemetry,
                dnsUsesSharedProxy = dependencies.vpnTunnelRuntime.requireReadyEvidence().encryptedDnsUsesSharedProxy,
                nativeGeneration = telemetry.tunnelGeneration,
            )
        }

    private fun isCurrentTunnelGeneration(generation: Long?): Boolean =
        generation == null || generation == dependencies.vpnTunnelRuntime.routeForwardingEvidenceSink?.generation
}

internal interface VpnTunnelRefreshDependencies {
    val mutex: Mutex
    val vpnTunnelRuntime: VpnTunnelRuntime
    val dnsPolicyCoordinator: VpnDnsPolicyCoordinator
}

internal interface VpnTunnelRefreshCallbacks {
    fun beginDnsRefresh(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
    )

    fun confirmDnsRefresh(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
    )

    suspend fun recomposeRuntimeForPolicyChange(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
    )

    fun updateRuntimeDnsState(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
    )

    suspend fun failTunnelRefresh(
        session: VpnRuntimeSession,
        error: Exception,
    )
}
