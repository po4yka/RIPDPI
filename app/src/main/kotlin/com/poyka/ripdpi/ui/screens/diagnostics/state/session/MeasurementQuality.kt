package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import androidx.annotation.StringRes
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeTaxonomy
import com.poyka.ripdpi.diagnostics.model.DiagnosticsOutcomeBucket
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.network.LocalObservationState
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail

@StringRes
internal fun DiagnosticSessionDetail.measurementQuality(): Int {
    val device = context?.context?.localNetwork?.device
    val path = ScanPathMode.entries.firstOrNull { it.name == session.pathMode }
    val idle = device?.deviceIdle == LocalObservationState.ENABLED
    val complete = isFinishedRun() && results.isNotEmpty()
    if (!complete || path == null || idle) {
        return R.string.diagnostics_measured_insufficient
    }
    val observations = results.groupBy { it.probeType to it.target }
    val verdicts =
        observations.values.map { attempts ->
            attempts.map { DiagnosticsOutcomeTaxonomy.classifyProbeResult(path, it, results).bucket }
        }
    return when {
        verdicts.any { DiagnosticsOutcomeBucket.Healthy in it && DiagnosticsOutcomeBucket.Failed in it } -> {
            R.string.diagnostics_measured_conflict
        }

        verdicts.any { DiagnosticsOutcomeBucket.Inconclusive in it || DiagnosticsOutcomeBucket.Attention in it } -> {
            R.string.diagnostics_measured_insufficient
        }

        verdicts.none { DiagnosticsOutcomeBucket.Healthy in it } -> {
            R.string.diagnostics_measured_insufficient
        }

        device?.powerSaveMode == LocalObservationState.ENABLED || session.networkScopeKey.isNullOrBlank() ||
            observations.keys
                .map { it.second }
                .distinct()
                .size < 2 || verdicts.any { it.size < 2 } -> {
            R.string.diagnostics_measured_probable
        }

        else -> {
            R.string.diagnostics_measured_confirmed
        }
    }
}

internal fun DiagnosticSessionDetail.isFinishedRun(): Boolean =
    session.status == "completed" && session.finishedAt != null &&
        session.report?.completionKind == ScanCompletionKind.NORMAL && session.report?.terminationReason == null &&
        session.report?.diagnoses?.none { it.code == "network_scope_unverified" } == true
