package com.poyka.ripdpi.service.telemetry.snapshot

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RuntimeFieldTelemetry
import com.poyka.ripdpi.data.status.RuntimeTelemetryStatus
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.data.status.deriveRuntimeFieldTelemetry
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider

internal class RuntimeTelemetryProjection(
    private val mode: Mode,
    private val networkFingerprintProvider: NetworkFingerprintProvider,
    private val telemetryFingerprintHasher: TelemetryFingerprintHasher,
    private val runtimeExperimentSelectionProvider: RuntimeExperimentSelectionProvider,
    private val clock: ServiceClock,
) {
    private companion object {
        private const val TerminalNativeEventCap = 16
    }

    fun statusTelemetry(
        newStatus: ServiceStatus,
        currentTelemetry: ServiceTelemetrySnapshot,
        activePolicy: ActiveConnectionPolicy?,
        consumePendingNetworkHandoverClass: () -> String?,
        currentNetworkHandoverState: () -> String?,
        tunnelRecoveryRetryCount: Long,
        relayTelemetry: NativeRuntimeSnapshot?,
        warpTelemetry: NativeRuntimeSnapshot?,
        awgTelemetry: NativeRuntimeSnapshot?,
        telemetryStatuses: RuntimeTelemetryStatuses = RuntimeTelemetryStatuses(),
        failureReason: FailureReason?,
        xrayProviderSnapshot: com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot?,
    ): ServiceTelemetrySnapshot {
        val proxyTelemetry = statusSnapshot(newStatus, source = "proxy", currentTelemetry.proxyTelemetry)
        val tunnelTelemetry =
            applyPendingNetworkHandoverClass(
                statusSnapshot(newStatus, source = "tunnel", currentTelemetry.tunnelTelemetry),
                consumePendingNetworkHandoverClass,
            )
        val effectiveRelayTelemetry =
            relayTelemetry
                ?: statusSnapshot(newStatus, source = "relay", currentTelemetry.relayTelemetry)
        val effectiveWarpTelemetry =
            warpTelemetry
                ?: statusSnapshot(newStatus, source = "warp", currentTelemetry.warpTelemetry)
        val effectiveAwgTelemetry =
            awgTelemetry
                ?: statusSnapshot(newStatus, source = "awg", currentTelemetry.awgTelemetry)

        val selection = runtimeExperimentSelectionProvider.current()
        val proxySnapshot = selection.enrich(proxyTelemetry)
        val relaySnapshot = selection.enrich(effectiveRelayTelemetry)
        val warpSnapshot = selection.enrich(effectiveWarpTelemetry)
        val tunnelSnapshot = selection.enrich(tunnelTelemetry)
        return ServiceTelemetrySnapshot(
            mode = mode,
            status = currentTelemetry.status,
            tunnelStats = tunnelStatsFor(proxyTelemetry, tunnelTelemetry),
            proxyTelemetry = proxySnapshot,
            proxyTelemetryStatus = proxyTelemetryStatusFor(newStatus, currentTelemetry, telemetryStatuses.proxy),
            relayTelemetry = relaySnapshot,
            relayTelemetryStatus =
                telemetryStatusFor(
                    newStatus,
                    currentTelemetry.relayTelemetryStatus,
                    telemetryStatuses.relay,
                ),
            warpTelemetry = warpSnapshot,
            warpTelemetryStatus =
                telemetryStatusFor(
                    newStatus,
                    currentTelemetry.warpTelemetryStatus,
                    telemetryStatuses.warp,
                ),
            awgTelemetry = selection.enrich(effectiveAwgTelemetry),
            awgTelemetryStatus =
                telemetryStatusFor(
                    newStatus,
                    currentTelemetry.awgTelemetryStatus,
                    telemetryStatuses.awg,
                ),
            tunnelTelemetry = tunnelSnapshot,
            tunnelTelemetryStatus =
                telemetryStatusFor(
                    newStatus,
                    currentTelemetry.tunnelTelemetryStatus,
                    telemetryStatuses.tunnel,
                ),
            networkHandoverState = currentNetworkHandoverState(),
            runtimeFieldTelemetry =
                deriveRuntimeFieldTelemetry(
                    telemetryNetworkFingerprintHash =
                        currentTelemetryFingerprintHash(currentTelemetry.runtimeFieldTelemetry),
                    winningFamilies = activePolicy.winningFamilies(currentTelemetry.runtimeFieldTelemetry),
                    proxyTelemetry = proxySnapshot,
                    relayTelemetry = relaySnapshot,
                    warpTelemetry = warpSnapshot,
                    tunnelTelemetry = tunnelSnapshot,
                    tunnelRecoveryRetryCount = tunnelRecoveryRetryCount,
                    failureReason = failureReason,
                    failureAtMillis = currentTelemetry.lastFailureAt,
                ),
            initialTransportRaceSnapshot = currentTelemetry.initialTransportRaceSnapshot,
            xrayProviderSnapshot = xrayProviderSnapshot ?: currentTelemetry.xrayProviderSnapshot,
            updatedAt = clock.nowMillis(),
        )
    }

    @Suppress("LongParameterList")
    fun liveTelemetry(
        currentTelemetry: ServiceTelemetrySnapshot,
        activePolicy: ActiveConnectionPolicy?,
        consumePendingNetworkHandoverClass: () -> String?,
        currentNetworkHandoverState: () -> String?,
        proxyTelemetry: NativeRuntimeSnapshot,
        relayTelemetry: NativeRuntimeSnapshot,
        warpTelemetry: NativeRuntimeSnapshot,
        awgTelemetry: NativeRuntimeSnapshot,
        tunnelTelemetry: NativeRuntimeSnapshot,
        proxyTelemetryStatus: RuntimeTelemetryStatus,
        relayTelemetryStatus: RuntimeTelemetryStatus,
        warpTelemetryStatus: RuntimeTelemetryStatus,
        awgTelemetryStatus: RuntimeTelemetryStatus,
        tunnelTelemetryStatus: RuntimeTelemetryStatus,
        tunnelRecoveryRetryCount: Long,
        failureReason: FailureReason?,
        xrayProviderSnapshot: XrayProviderSnapshot?,
    ): ServiceTelemetrySnapshot {
        val enrichedTunnelTelemetry =
            applyPendingNetworkHandoverClass(
                tunnelTelemetry,
                consumePendingNetworkHandoverClass,
            )

        val selection = runtimeExperimentSelectionProvider.current()
        val proxySnapshot = selection.enrich(proxyTelemetry)
        val relaySnapshot = selection.enrich(relayTelemetry)
        val warpSnapshot = selection.enrich(warpTelemetry)
        val tunnelSnapshot = selection.enrich(enrichedTunnelTelemetry)
        return ServiceTelemetrySnapshot(
            mode = mode,
            status = AppStatus.Running,
            tunnelStats = tunnelStatsFor(proxyTelemetry, enrichedTunnelTelemetry),
            proxyTelemetry = proxySnapshot,
            proxyTelemetryStatus = proxyTelemetryStatus,
            relayTelemetry = relaySnapshot,
            relayTelemetryStatus = relayTelemetryStatus,
            warpTelemetry = warpSnapshot,
            warpTelemetryStatus = warpTelemetryStatus,
            awgTelemetry = selection.enrich(awgTelemetry),
            awgTelemetryStatus = awgTelemetryStatus,
            tunnelTelemetry = tunnelSnapshot,
            tunnelTelemetryStatus = tunnelTelemetryStatus,
            networkHandoverState = currentNetworkHandoverState(),
            runtimeFieldTelemetry =
                deriveRuntimeFieldTelemetry(
                    telemetryNetworkFingerprintHash =
                        currentTelemetryFingerprintHash(currentTelemetry.runtimeFieldTelemetry),
                    winningFamilies = activePolicy.winningFamilies(currentTelemetry.runtimeFieldTelemetry),
                    proxyTelemetry = proxySnapshot,
                    relayTelemetry = relaySnapshot,
                    warpTelemetry = warpSnapshot,
                    tunnelTelemetry = tunnelSnapshot,
                    tunnelRecoveryRetryCount = tunnelRecoveryRetryCount,
                    failureReason = failureReason,
                    failureAtMillis = currentTelemetry.lastFailureAt,
                ),
            initialTransportRaceSnapshot = currentTelemetry.initialTransportRaceSnapshot,
            xrayProviderSnapshot = xrayProviderSnapshot ?: currentTelemetry.xrayProviderSnapshot,
            updatedAt =
                maxOf(
                    clock.nowMillis(),
                    proxyTelemetry.capturedAt,
                    enrichedTunnelTelemetry.capturedAt,
                ),
        )
    }

    private fun statusSnapshot(
        newStatus: ServiceStatus,
        source: String,
        current: NativeRuntimeSnapshot,
    ): NativeRuntimeSnapshot =
        when (newStatus) {
            ServiceStatus.Connected -> {
                current
            }

            ServiceStatus.Disconnected -> {
                NativeRuntimeSnapshot.idle(source = source).copy(
                    nativeEvents =
                        current.nativeEvents
                            .filter { it.subsystem == "data_plane" }
                            .takeLast(TerminalNativeEventCap),
                )
            }

            ServiceStatus.Failed -> {
                current
            }
        }

    private fun currentTelemetryFingerprintHash(previous: RuntimeFieldTelemetry): String? =
        telemetryFingerprintHasher.hash(networkFingerprintProvider.capture())
            ?: previous.telemetryNetworkFingerprintHash

    private fun proxyTelemetryStatusFor(
        newStatus: ServiceStatus,
        currentTelemetry: ServiceTelemetrySnapshot,
        reportedStatus: RuntimeTelemetryStatus?,
    ): RuntimeTelemetryStatus = telemetryStatusFor(newStatus, currentTelemetry.proxyTelemetryStatus, reportedStatus)

    private fun telemetryStatusFor(
        newStatus: ServiceStatus,
        currentStatus: RuntimeTelemetryStatus,
        reportedStatus: RuntimeTelemetryStatus?,
    ): RuntimeTelemetryStatus =
        when (newStatus) {
            ServiceStatus.Failed -> reportedStatus ?: currentStatus
            ServiceStatus.Connected -> reportedStatus ?: currentStatus
            ServiceStatus.Disconnected -> reportedStatus ?: RuntimeTelemetryStatus.NoData
        }

    private fun applyPendingNetworkHandoverClass(
        snapshot: NativeRuntimeSnapshot,
        consumePendingNetworkHandoverClass: () -> String?,
    ): NativeRuntimeSnapshot {
        val classification = consumePendingNetworkHandoverClass() ?: return snapshot
        return snapshot.copy(networkHandoverClass = classification)
    }

    private fun tunnelStatsFor(
        proxyTelemetry: NativeRuntimeSnapshot,
        tunnelTelemetry: NativeRuntimeSnapshot,
    ): TunnelStats =
        if (mode == Mode.Proxy) {
            proxyTelemetry.tunnelStats
        } else {
            tunnelTelemetry.tunnelStats
        }
}
