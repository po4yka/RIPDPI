package com.poyka.ripdpi.diagnostics.application.home

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.VpnRouteEvidence
import com.poyka.ripdpi.data.network.VpnRouteEvidenceProvider
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageSpec
import com.poyka.ripdpi.diagnostics.evidence.context.PassiveVpnRouteEvidenceBuilder
import com.poyka.ripdpi.diagnostics.evidence.context.PassiveVpnRouteEvidenceDisposition
import com.poyka.ripdpi.diagnostics.evidence.context.passiveVpnRouteEvidenceSummary
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import kotlinx.coroutines.flow.MutableStateFlow

internal class HomePassiveVpnRouteEvidenceStage(
    private val stageExecutor: HomeCompositeStageExecutor,
    private val progressState: MutableStateFlow<Map<String, DiagnosticsHomeCompositeProgress>>,
    private val vpnRouteEvidenceProvider: VpnRouteEvidenceProvider,
    private val serviceStateStore: ServiceStateStore,
) {
    private val passiveVpnRouteEvidenceBuilder = PassiveVpnRouteEvidenceBuilder()

    fun run(
        runId: String,
        stageIndex: Int,
        spec: HomeCompositeStageSpec,
    ) {
        val currentGeneration = runCatching(vpnRouteEvidenceProvider::currentRouteGeneration).getOrNull()
        val routeEvidence = runCatching(vpnRouteEvidenceProvider::capture).getOrDefault(VpnRouteEvidence())
        val evidence =
            passiveVpnRouteEvidenceBuilder.build(
                runId = runId,
                serviceStatus = serviceStateStore.status.value,
                currentGeneration = currentGeneration,
                vpnRouteEvidence = routeEvidence,
            )
        val captured = evidence.disposition == PassiveVpnRouteEvidenceDisposition.CAPTURED
        stageExecutor.updateStage(progressState, runId, stageIndex) { current ->
            current.copy(
                sessionId = null,
                status =
                    if (captured) {
                        DiagnosticsHomeCompositeStageStatus.COMPLETED
                    } else {
                        DiagnosticsHomeCompositeStageStatus.SKIPPED
                    },
                headline = "${spec.label} ${if (captured) "captured" else "skipped"}",
                summary = passiveVpnRouteEvidenceSummary(evidence),
                passiveVpnRouteEvidence = evidence.pathValidation,
            )
        }
    }
}
