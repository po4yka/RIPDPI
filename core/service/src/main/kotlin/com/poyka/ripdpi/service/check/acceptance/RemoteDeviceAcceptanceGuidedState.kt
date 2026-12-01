package com.poyka.ripdpi.service.check.acceptance

import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode

internal data class FreshTelemetrySample(
    val fresh: Boolean,
)

internal data class ServiceInstance(
    val startedAt: Long?,
    val restartCount: Int,
)

internal data class GuidedObservation(
    val status: AppStatus,
    val mode: Mode,
    val telemetry: ServiceTelemetrySnapshot,
    val interactive: Boolean,
    val underlayTransport: String?,
) {
    val isVpnRunning: Boolean
        get() = status == AppStatus.Running && mode == Mode.VPN
}

internal data class GuidedTriggers(
    val reconnect: Boolean,
    val handover: Boolean,
) {
    val any: Boolean
        get() = reconnect || handover
}

internal data class GuidedDataPlaneResult(
    val status: RemoteDeviceAcceptanceStatus,
    val errorClass: String?,
)

internal fun guidedDataPlaneResult(status: RemoteDeviceAcceptanceStatus): GuidedDataPlaneResult =
    when (status) {
        RemoteDeviceAcceptanceStatus.Pass -> {
            GuidedDataPlaneResult(RemoteDeviceAcceptanceStatus.Pass, null)
        }

        RemoteDeviceAcceptanceStatus.Incomplete -> {
            GuidedDataPlaneResult(RemoteDeviceAcceptanceStatus.Incomplete, ErrorPostActionProbeInconclusive)
        }

        else -> {
            GuidedDataPlaneResult(RemoteDeviceAcceptanceStatus.Fail, ErrorPostActionProbe)
        }
    }

internal const val RemoteAcceptanceScreenOffDwellMs = 300_000L

internal const val RemoteAcceptanceTelemetryFreshTimeoutMs = 6_000L

internal const val StepPathPolicyConsistency = "path_policy_consistency"

internal const val ErrorScreenOffDwellTooShort = "background_dwell_too_short"

internal const val ErrorScreenOffNoDataPlaneDelta = "background_no_data_plane_delta"

internal const val ErrorScreenOffProbeMissing = "background_screen_off_probe_missing"

internal const val ErrorScreenOffScreenStateChanged = "background_screen_state_changed"

internal const val ErrorScreenOffServiceStopped = "background_service_stopped"

internal const val ErrorScreenOffServiceRestarted = "background_service_restarted"

internal const val ErrorScreenOffTelemetryStale = "background_telemetry_stale"
