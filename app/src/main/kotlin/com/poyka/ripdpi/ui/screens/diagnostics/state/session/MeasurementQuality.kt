package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import androidx.annotation.StringRes
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeTaxonomy
import com.poyka.ripdpi.diagnostics.model.DiagnosticsOutcomeBucket
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.network.LocalObservationState
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail

/** Confidence in repeatability only. A reproducible failure does not establish its cause. */
@StringRes
internal fun DiagnosticSessionDetail.measurementQuality(): Int {
    val report = session.report
    val device = context?.context?.localNetwork?.device
    val path = ScanPathMode.entries.firstOrNull { it.name == session.pathMode }
    if (
        session.status != "completed" || session.finishedAt == null || path == null ||
        report?.completionKind != ScanCompletionKind.NORMAL || report.terminationReason != null ||
        report.diagnoses.any { it.code == "network_scope_unverified" } ||
        device?.deviceIdle == LocalObservationState.ENABLED || results.isEmpty()
    ) {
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
