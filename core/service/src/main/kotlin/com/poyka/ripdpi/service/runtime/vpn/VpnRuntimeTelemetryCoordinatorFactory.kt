package com.poyka.ripdpi.service.runtime.vpn

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.protect.VpnProtectFailureMonitor
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.runtime.policy.DirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnRuntimeTelemetryReporter
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnTelemetryCoordinator
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnTelemetryFailureCallbacks
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnTelemetryRuntimeDependencies
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnTelemetryStateAccess
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex

internal data class VpnRuntimeTelemetryRuntimePorts(
    val host: VpnCoordinatorHost,
    val ioDispatcher: CoroutineDispatcher,
    val mutex: Mutex,
    val protectFailureMonitor: VpnProtectFailureMonitor,
    val tunnelRuntime: VpnTunnelRuntime,
    val xrayController: XrayProviderSessionController?,
)

internal data class VpnRuntimeTelemetrySupervisors(
    val upstreamRelay: UpstreamRelaySupervisor,
    val warp: WarpRuntimeSupervisor,
    val amneziaWg: AmneziaWgRuntimeSupervisor,
    val proxy: ProxyRuntimeSupervisor,
)

internal data class VpnRuntimeTelemetryReporterPorts(
    val statusReporter: ServiceStatusReporter,
    val screenStateObserver: ScreenStateObserver,
    val directPathPolicyTelemetryConsumer: DirectPathPolicyTelemetryConsumer,
)

internal data class VpnRuntimeTelemetryStateBindings(
    val currentStatus: () -> ServiceStatus,
    val isStopping: () -> Boolean,
    val currentSession: () -> VpnRuntimeSession?,
    val currentLocalProxyEndpoint: () -> LocalProxyEndpoint?,
    val currentNetworkHandoverState: () -> String?,
    val applyPendingNetworkHandoverClass: (NativeRuntimeSnapshot) -> NativeRuntimeSnapshot,
)

internal data class VpnRuntimeTelemetryActions(
    val updateStatus: suspend (ServiceStatus, FailureReason?) -> Unit,
    val retainBarrierAfterEngineFailure: suspend (FailureReason, RuntimeStopGuard, suspend () -> Unit) -> Boolean,
    val failAndStopService: suspend (FailureReason, RuntimeStopGuard?, suspend () -> Unit) -> Boolean,
    val stopService: suspend (RuntimeStopGuard?) -> Boolean,
)

internal fun createVpnRuntimeTelemetryCoordinator(
    runtimePorts: VpnRuntimeTelemetryRuntimePorts,
    supervisors: VpnRuntimeTelemetrySupervisors,
    reporterPorts: VpnRuntimeTelemetryReporterPorts,
    state: VpnTelemetryStateAccess,
    actions: VpnRuntimeTelemetryActions,
): VpnTelemetryCoordinator =
    VpnTelemetryCoordinator(
        dependencies =
            VpnRuntimeTelemetryDependencies(
                runtimePorts = runtimePorts,
                supervisors = supervisors,
                reporterPorts = reporterPorts,
            ),
        state = state,
        callbacks = VpnRuntimeTelemetryCallbacks(actions),
    )

private class VpnRuntimeTelemetryDependencies(
    private val runtimePorts: VpnRuntimeTelemetryRuntimePorts,
    private val supervisors: VpnRuntimeTelemetrySupervisors,
    reporterPorts: VpnRuntimeTelemetryReporterPorts,
) : VpnTelemetryRuntimeDependencies {
    override val host: VpnCoordinatorHost = runtimePorts.host
    override val ioDispatcher: CoroutineDispatcher = runtimePorts.ioDispatcher
    override val mutex: Mutex = runtimePorts.mutex
    override val vpnProtectFailureMonitor: VpnProtectFailureMonitor = runtimePorts.protectFailureMonitor
    override val vpnTunnelRuntime: VpnTunnelRuntime = runtimePorts.tunnelRuntime
    override val upstreamRelaySupervisor: UpstreamRelaySupervisor = supervisors.upstreamRelay
    override val warpRuntimeSupervisor: WarpRuntimeSupervisor = supervisors.warp
    override val amneziaWgRuntimeSupervisor: AmneziaWgRuntimeSupervisor = supervisors.amneziaWg
    override val proxyRuntimeSupervisor: ProxyRuntimeSupervisor = supervisors.proxy
    override val screenStateObserver: ScreenStateObserver = reporterPorts.screenStateObserver
    override val xrayController: XrayProviderSessionController? = runtimePorts.xrayController
    override val telemetryReporter =
        VpnRuntimeTelemetryReporter(
            host = runtimePorts.host,
            statusReporter = reporterPorts.statusReporter,
            screenStateObserver = reporterPorts.screenStateObserver,
            directPathPolicyTelemetryConsumer = reporterPorts.directPathPolicyTelemetryConsumer,
            vpnTunnelRuntime = runtimePorts.tunnelRuntime,
            xrayController = runtimePorts.xrayController,
        )
}

internal class VpnRuntimeTelemetryState(
    private val bindings: VpnRuntimeTelemetryStateBindings,
) : VpnTelemetryStateAccess {
    override fun status(): ServiceStatus = bindings.currentStatus()

    override fun stopping(): Boolean = bindings.isStopping()

    override fun runtimeSession(): VpnRuntimeSession? = bindings.currentSession()

    override fun currentLocalProxyEndpoint(): LocalProxyEndpoint? = bindings.currentLocalProxyEndpoint()

    override fun currentNetworkHandoverState(): String? = bindings.currentNetworkHandoverState()

    override fun applyPendingNetworkHandoverClass(snapshot: NativeRuntimeSnapshot): NativeRuntimeSnapshot =
        bindings.applyPendingNetworkHandoverClass(snapshot)
}

private class VpnRuntimeTelemetryCallbacks(
    private val actions: VpnRuntimeTelemetryActions,
) : VpnTelemetryFailureCallbacks {
    override suspend fun updateStatus(
        status: ServiceStatus,
        failureReason: FailureReason?,
    ) = actions.updateStatus(status, failureReason)

    override suspend fun retainBarrierAfterEngineFailure(
        failureReason: FailureReason,
        guard: RuntimeStopGuard,
        beforeFailureStatus: suspend () -> Unit,
    ): Boolean = actions.retainBarrierAfterEngineFailure(failureReason, guard, beforeFailureStatus)

    override suspend fun failAndStopService(
        failureReason: FailureReason,
        guard: RuntimeStopGuard?,
        beforeFailureStatus: suspend () -> Unit,
    ): Boolean = actions.failAndStopService(failureReason, guard, beforeFailureStatus)

    override suspend fun stopService(guard: RuntimeStopGuard?): Boolean = actions.stopService(guard)
}
