package com.poyka.ripdpi.diagnostics.application.execution

import com.poyka.ripdpi.data.DiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.data.InPathRouteLeaseAcquisition
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.application.DiagnosticsScanRequestFactory
import com.poyka.ripdpi.diagnostics.domain.PreparedDiagnosticsScan
import com.poyka.ripdpi.diagnostics.finalization.scopeReportJson
import com.poyka.ripdpi.diagnostics.finalization.withLocalNetworkDeferrals
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsInPathUnavailableReason
import kotlinx.serialization.json.Json

internal suspend fun persistPartialScanSession(
    session: com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity,
    partialReportJson: String,
    prepared: PreparedDiagnosticsScan?,
    scanRecordStore: DiagnosticsScanRecordStore,
    json: Json,
) {
    val scopedJson = prepared?.let { partialReportJson.withLocalNetworkDeferrals(it, json) } ?: partialReportJson
    val reportJson = prepared.scopeReportJson(scopedJson, json)
    scanRecordStore.upsertScanSession(
        session.copy(
            status = "completed",
            summary = "Scan completed with partial results",
            reportJson = reportJson,
            finishedAt = System.currentTimeMillis(),
        ),
    )
}

internal data class InPathPreflightFailure(
    val summary: String,
    val reason: DiagnosticsInPathUnavailableReason,
)

internal suspend fun PreparedDiagnosticsScan.bindCurrentInPathRoute(
    serviceStateStore: ServiceStateStore,
    runtimeCoordinator: DiagnosticsRuntimeCoordinator,
    scanRequestFactory: DiagnosticsScanRequestFactory,
): PreparedDiagnosticsScan {
    val liveRuntime = serviceStateStore.status.value
    val needsOwnedVpnRoute =
        pathMode == ScanPathMode.IN_PATH &&
            liveRuntime.first == AppStatus.Running &&
            liveRuntime.second == Mode.VPN
    return if (needsOwnedVpnRoute) {
        val lease =
            when (val acquisition = runtimeCoordinator.acquireInPathRouteLease()) {
                is InPathRouteLeaseAcquisition.Acquired -> {
                    acquisition.lease
                }

                is InPathRouteLeaseAcquisition.Unavailable -> {
                    throw inPathStartRejected(DiagnosticsInPathUnavailableReason.Route(acquisition))
                }
            }
        scanRequestFactory.bindInPathRoute(this, lease)
    } else {
        this
    }
}
