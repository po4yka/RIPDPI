package com.poyka.ripdpi.service.runtime.status

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.runtime.evidence.NoopStartupJournal
import com.poyka.ripdpi.data.runtime.evidence.StartupJournal
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.status.RuntimeTelemetryStatus
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.platform.device.SystemServiceClock
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryProjection
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryStatuses
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryFingerprintHasher
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal class ServiceStatusReporter(
    private val mode: Mode,
    private val sender: Sender,
    private val serviceStateStore: ServiceStateStore,
    private val networkFingerprintProvider: NetworkFingerprintProvider,
    private val telemetryFingerprintHasher: TelemetryFingerprintHasher,
    private val runtimeExperimentSelectionProvider: RuntimeExperimentSelectionProvider,
    private val startupJournal: StartupJournal = NoopStartupJournal,
    private val clock: ServiceClock = SystemServiceClock,
    private val onFailed: (FailureReason?) -> Unit = {},
) {
    // Sticky "foreign relay failed after connecting" signal. Set by the relay exit
    // handlers (via markForeignRelayFailed), cleared on the next relay start and on
    // service stop (via clearForeignRelayFailed). Read on every telemetry update so the
    // signal survives the per-poll snapshot rebuild without being silently dropped.
    private val foreignRelayFailed = AtomicBoolean(false)
    private val journalStatus = AtomicReference<ServiceStatus?>(null)

    fun markForeignRelayFailed() {
        foreignRelayFailed.set(true)
    }

    fun clearForeignRelayFailed() {
        foreignRelayFailed.set(false)
    }

    private val statusPersistence =
        ServiceStatusPersistence(
            mode = mode,
            sender = sender,
            serviceStateStore = serviceStateStore,
        )
    private val telemetryProjection =
        RuntimeTelemetryProjection(
            mode = mode,
            networkFingerprintProvider = networkFingerprintProvider,
            telemetryFingerprintHasher = telemetryFingerprintHasher,
            runtimeExperimentSelectionProvider = runtimeExperimentSelectionProvider,
            clock = clock,
        )

    val startedAt: Long?
        get() = serviceStateStore.telemetry.value.serviceStartedAt

    fun publishConnectedState() = statusPersistence.applyStatus(ServiceStatus.Connected, null)

    fun reportStatus(
        publication: ServiceStatusPublication,
        newStatus: ServiceStatus,
        activePolicy: ActiveConnectionPolicy?,
        consumePendingNetworkHandoverClass: () -> String?,
        currentNetworkHandoverState: () -> String?,
        tunnelRecoveryRetryCount: Long,
        relayTelemetry: NativeRuntimeSnapshot? = null,
        warpTelemetry: NativeRuntimeSnapshot? = null,
        awgTelemetry: NativeRuntimeSnapshot? = null,
        telemetryStatuses: RuntimeTelemetryStatuses = RuntimeTelemetryStatuses(),
        failureReason: FailureReason? = null,
        xrayProviderSnapshot: com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot? = null,
    ) {
        when (publication) {
            ServiceStatusPublication.Apply -> {
                statusPersistence.applyStatus(newStatus, failureReason)
            }

            ServiceStatusPublication.RetainedBarrier -> {
                statusPersistence.applyStatus(
                    newStatus,
                    failureReason,
                    retainedBarrier = true,
                )
            }

            ServiceStatusPublication.ConnectedAlreadyPublished -> {
                check(newStatus == ServiceStatus.Connected)
            }
        }
        val priorJournalStatus = journalStatus.getAndSet(newStatus)
        val failedNow = newStatus == ServiceStatus.Failed && priorJournalStatus != newStatus
        if (priorJournalStatus != newStatus) {
            when (newStatus) {
                ServiceStatus.Connected -> {
                    startupJournal.recordServiceStarted(mode = mode, occurredAtMillis = clock.nowMillis())
                }

                ServiceStatus.Failed -> {
                    startupJournal.recordServiceFailed(
                        mode = mode,
                        failureKind = failureReason.startupJournalKind(),
                        occurredAtMillis = clock.nowMillis(),
                    )
                }

                ServiceStatus.Disconnected -> {}
            }
        }
        val currentTelemetry = serviceStateStore.telemetry.value
        serviceStateStore.updateTelemetry(
            telemetryProjection
                .statusTelemetry(
                    newStatus = newStatus,
                    currentTelemetry = currentTelemetry,
                    activePolicy = activePolicy,
                    consumePendingNetworkHandoverClass = consumePendingNetworkHandoverClass,
                    currentNetworkHandoverState = currentNetworkHandoverState,
                    tunnelRecoveryRetryCount = tunnelRecoveryRetryCount,
                    relayTelemetry = relayTelemetry,
                    warpTelemetry = warpTelemetry,
                    awgTelemetry = awgTelemetry,
                    telemetryStatuses = telemetryStatuses,
                    failureReason = failureReason,
                    xrayProviderSnapshot = xrayProviderSnapshot,
                ).copy(relayFailed = foreignRelayFailed.get()),
        )
        if (failedNow) onFailed(failureReason)
    }

    fun reportTelemetry(
        activePolicy: ActiveConnectionPolicy?,
        consumePendingNetworkHandoverClass: () -> String?,
        currentNetworkHandoverState: () -> String?,
        proxyTelemetry: NativeRuntimeSnapshot,
        relayTelemetry: NativeRuntimeSnapshot,
        warpTelemetry: NativeRuntimeSnapshot,
        awgTelemetry: NativeRuntimeSnapshot,
        tunnelTelemetry: NativeRuntimeSnapshot,
        telemetryStatuses: RuntimeTelemetryStatuses,
        tunnelRecoveryRetryCount: Long,
        failureReason: FailureReason? = null,
        xrayProviderSnapshot: com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot? = null,
    ) {
        val currentTelemetry = serviceStateStore.telemetry.value

        serviceStateStore.updateTelemetry(
            telemetryProjection
                .liveTelemetry(
                    currentTelemetry = currentTelemetry,
                    activePolicy = activePolicy,
                    consumePendingNetworkHandoverClass = consumePendingNetworkHandoverClass,
                    currentNetworkHandoverState = currentNetworkHandoverState,
                    proxyTelemetry = proxyTelemetry,
                    relayTelemetry = relayTelemetry,
                    warpTelemetry = warpTelemetry,
                    awgTelemetry = awgTelemetry,
                    tunnelTelemetry = tunnelTelemetry,
                    proxyTelemetryStatus = telemetryStatuses.proxy ?: RuntimeTelemetryStatus.NoData,
                    relayTelemetryStatus = telemetryStatuses.relay ?: RuntimeTelemetryStatus.NoData,
                    warpTelemetryStatus = telemetryStatuses.warp ?: RuntimeTelemetryStatus.NoData,
                    awgTelemetryStatus = telemetryStatuses.awg ?: RuntimeTelemetryStatus.NoData,
                    tunnelTelemetryStatus = telemetryStatuses.tunnel ?: RuntimeTelemetryStatus.NoData,
                    tunnelRecoveryRetryCount = tunnelRecoveryRetryCount,
                    failureReason = failureReason,
                    xrayProviderSnapshot = xrayProviderSnapshot,
                ).copy(relayFailed = foreignRelayFailed.get()),
        )
    }

    fun reportRuntimeStartTelemetry(
        activePolicy: ActiveConnectionPolicy?,
        currentNetworkHandoverState: () -> String?,
        proxyTelemetry: NativeRuntimeSnapshot,
        tunnelRecoveryRetryCount: Long,
        xrayProviderSnapshot: com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot? = null,
    ) {
        val currentTelemetry = serviceStateStore.telemetry.value
        val projected =
            telemetryProjection.liveTelemetry(
                currentTelemetry = currentTelemetry,
                activePolicy = activePolicy,
                consumePendingNetworkHandoverClass = { null },
                currentNetworkHandoverState = currentNetworkHandoverState,
                proxyTelemetry = proxyTelemetry,
                relayTelemetry = NativeRuntimeSnapshot.idle(source = "relay"),
                warpTelemetry = NativeRuntimeSnapshot.idle(source = "warp"),
                awgTelemetry = NativeRuntimeSnapshot.idle(source = "amneziawg"),
                tunnelTelemetry = NativeRuntimeSnapshot.idle(source = "tunnel"),
                proxyTelemetryStatus = RuntimeTelemetryStatus(state = RuntimeTelemetryState.Snapshot),
                relayTelemetryStatus = RuntimeTelemetryStatus.NoData,
                warpTelemetryStatus = RuntimeTelemetryStatus.NoData,
                awgTelemetryStatus = RuntimeTelemetryStatus.NoData,
                tunnelTelemetryStatus = RuntimeTelemetryStatus.NoData,
                tunnelRecoveryRetryCount = tunnelRecoveryRetryCount,
                failureReason = null,
                xrayProviderSnapshot = xrayProviderSnapshot,
            )
        serviceStateStore.updateTelemetry(
            projected.copy(
                status = currentTelemetry.status,
                serviceStartedAt = currentTelemetry.serviceStartedAt,
                restartCount = currentTelemetry.restartCount,
                lastFailureSender = currentTelemetry.lastFailureSender,
                lastFailureAt = currentTelemetry.lastFailureAt,
                relayFailed = currentTelemetry.relayFailed,
            ),
        )
    }
}

internal fun FailureReason?.startupJournalKind(): String =
    when (this) {
        is FailureReason.NativeError -> "native_error"
        FailureReason.TunnelEstablishmentFailed -> "tunnel_establishment_failed"
        is FailureReason.WarpProvisioningFailed -> "warp_provisioning_failed"
        is FailureReason.WarpEndpointUnavailable -> "warp_endpoint_unavailable"
        is FailureReason.WarpRuntimeFailed -> "warp_runtime_failed"
        is FailureReason.RelayFingerprintPolicyRejected -> "relay_fingerprint_policy_rejected"
        is FailureReason.RelayConfigRejected -> "relay_config_rejected"
        is FailureReason.InitialTransportSelectionFailed -> "initial_transport_selection_failed"
        FailureReason.AmneziaWgUnreachable -> "amneziawg_unreachable"
        is FailureReason.Unexpected -> "unexpected"
        is FailureReason.PermissionLost -> "permission_lost"
        null -> "unavailable"
    }

internal enum class ServiceStatusPublication { Apply, RetainedBarrier, ConnectedAlreadyPublished }
