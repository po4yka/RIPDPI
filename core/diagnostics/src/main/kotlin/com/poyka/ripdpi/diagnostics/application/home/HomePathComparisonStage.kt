package com.poyka.ripdpi.diagnostics.application.home

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsProfileCatalog
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageSpec
import com.poyka.ripdpi.diagnostics.application.home.stage.PathComparisonSelection
import com.poyka.ripdpi.diagnostics.application.home.stage.buildCompletedStageSummary
import com.poyka.ripdpi.diagnostics.application.home.stage.buildPathComparisonSelection
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

internal class HomePathComparisonStage(
    private val stageExecutor: HomeCompositeStageExecutor,
    private val progressState: MutableStateFlow<Map<String, DiagnosticsHomeCompositeProgress>>,
    private val diagnosticsProfileCatalog: DiagnosticsProfileCatalog,
    private val scanRecordStore: DiagnosticsScanRecordStore,
    private val serviceStateStore: ServiceStateStore,
    private val json: Json,
) {
    suspend fun run(
        runId: String,
        stageIndex: Int,
        spec: HomeCompositeStageSpec,
        executeProfileStage: suspend (
            String,
            Int,
            HomeCompositeStageSpec,
            DiagnosticsScanTargetOverrides,
        ) -> Pair<String, DiagnosticScanSession>?,
    ): PathComparisonSelection? {
        if (!stageExecutor.requireInPathRuntime(progressState, runId, stageIndex, spec)) return null
        val selection =
            buildPathComparisonSelection(
                runId = runId,
                progressState = progressState,
                diagnosticsProfileCatalog = diagnosticsProfileCatalog,
                scanRecordStore = scanRecordStore,
                json = json,
                serviceStateStore = serviceStateStore,
            )
        if (selection == null) {
            stageExecutor.updateStage(progressState, runId, stageIndex) { current ->
                current.copy(
                    status = DiagnosticsHomeCompositeStageStatus.SKIPPED,
                    headline = "${spec.label} skipped",
                    summary = "Raw-path evidence did not justify a focused in-path confirmation leg.",
                )
            }
        } else {
            stageExecutor.updateStage(progressState, runId, stageIndex) { current ->
                current.copy(
                    summary =
                        "Comparing ${selection.domainTargets.size} domain targets and " +
                            "${selection.serviceTargets.size + selection.circumventionTargets.size}" +
                            " service targets in path.",
                )
            }
            val result =
                executeProfileStage(
                    runId,
                    stageIndex,
                    spec,
                    DiagnosticsScanTargetOverrides(
                        domainTargets = selection.domainTargets,
                        serviceTargets = selection.serviceTargets,
                        circumventionTargets = selection.circumventionTargets,
                    ),
                )
            if (result != null) {
                val (sessionId, session) = result
                val completedSummary =
                    buildCompletedStageSummary(
                        spec = spec,
                        sessionId = sessionId,
                        session = session,
                        scanRecordStore = scanRecordStore,
                        json = json,
                    )
                stageExecutor.updateStage(progressState, runId, stageIndex) {
                    completedSummary.copy(
                        summary =
                            completedSummary.summary +
                                " Controls=${selection.domainTargets.filter(
                                    DomainTarget::isControl,
                                ).map(DomainTarget::host)}" +
                                " failed=${selection.failedTargetLabels}",
                    )
                }
            }
        }
        return selection
    }
}
