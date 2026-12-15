package com.poyka.ripdpi.diagnostics.application.execution

import com.poyka.ripdpi.data.DiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.data.InPathRouteLeaseAcquisition
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.application.DiagnosticsScanRequestFactory
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.PreparedDiagnosticsScan
import com.poyka.ripdpi.diagnostics.finalization.partialReport
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsInPathUnavailableReason
import kotlinx.serialization.json.Json

internal suspend fun persistPartialScanSession(
    session: com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity,
    partialReportJson: String,
    prepared: PreparedDiagnosticsScan?,
    scanRecordStore: DiagnosticsScanRecordStore,
    json: Json,
    failure: String? = null,
) {
    val report = prepared.partialReport(session, partialReportJson, json)
    val reportJson = report?.let { json.encodeToString(EngineScanReportWire.serializer(), it) }
    val error = failure ?: if (report == null) "Invalid partial diagnostics report" else null
    scanRecordStore.upsertScanSession(
        session.copy(
            status = if (error == null) "completed" else "failed",
            summary = error ?: "Scan completed with partial results",
            reportCompletionKind = report?.completionKind?.name,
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
