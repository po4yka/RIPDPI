package com.poyka.ripdpi.service.runtime.vpn.telemetry

import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.runtime.policy.DirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryStatuses
import com.poyka.ripdpi.service.telemetry.snapshot.VpnTelemetrySnapshot

internal class VpnRuntimeTelemetryReporter(
    private val host: VpnCoordinatorHost,
    private val statusReporter: ServiceStatusReporter,
    private val screenStateObserver: ScreenStateObserver,
    private val directPathPolicyTelemetryConsumer: DirectPathPolicyTelemetryConsumer,
    private val vpnTunnelRuntime: VpnTunnelRuntime,
    /**
     * Optional Xray provider seam. When the active session runs the Xray
     * provider, its derived (secret-free) snapshot is folded into the telemetry
     * on the EXISTING loop — no new timer. Null / native path leaves it out.
     */
    private val xrayController: XrayProviderSessionController? = null,
) {
    suspend fun report(
        telemetry: VpnTelemetrySnapshot,
        state: VpnTelemetryStateAccess,
        failureReason: FailureReason? = null,
    ) {
        directPathPolicyTelemetryConsumer.consume(telemetry.proxyTelemetry, telemetry.directPathLearningOrigin)
        statusReporter.reportTelemetry(
            activePolicy = state.runtimeSession()?.currentActiveConnectionPolicy,
            consumePendingNetworkHandoverClass = { null },
            currentNetworkHandoverState = { state.currentNetworkHandoverState() },
            proxyTelemetry = telemetry.proxyTelemetry,
            relayTelemetry = telemetry.relayTelemetry,
            warpTelemetry = telemetry.warpTelemetry,
            awgTelemetry = telemetry.awgTelemetry,
            tunnelTelemetry = telemetry.tunnelTelemetry,
            telemetryStatuses =
                RuntimeTelemetryStatuses(
                    proxy = telemetry.proxyTelemetryStatus,
                    relay = telemetry.relayTelemetryStatus,
                    warp = telemetry.warpTelemetryStatus,
                    awg = telemetry.awgTelemetryStatus,
                    tunnel = telemetry.tunnelTelemetryStatus,
                ),
            tunnelRecoveryRetryCount = vpnTunnelRuntime.tunnelRecoveryRetryCount,
            failureReason = failureReason,
            xrayProviderSnapshot = xrayController?.currentSnapshotOrNull(),
        )
        host.updateNotification(
            tunnelStats = telemetry.tunnelTelemetry.tunnelStats,
            interactive = screenStateObserver.isInteractive.value,
        )
    }
}
