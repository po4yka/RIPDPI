package com.poyka.ripdpi.ui.screens.diagnostics.history.detail

import androidx.compose.runtime.Immutable
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.checkScore

@Immutable
data class RunScores(
    val selected: String,
    val other: String,
    val versionsKnown: Boolean,
)

internal fun compareRuns(
    selected: DiagnosticSessionDetail,
    other: DiagnosticSessionDetail,
): RunScores? {
    if (selected.session.id == other.session.id || selected.session.profileId != other.session.profileId) return null
    if (!selected.isFinishedRun() || !other.isFinishedRun()) return null
    val versions = selected.session.report?.packVersions
    if (versions != other.session.report?.packVersions) return null
    if (selected.probeCounts() != other.probeCounts()) return null
    return RunScores(selected.checkScore() ?: return null, other.checkScore() ?: return null, !versions.isNullOrEmpty())
}

private fun DiagnosticSessionDetail.probeCounts() = results.groupingBy { it.probeType to it.target }.eachCount()

private fun DiagnosticSessionDetail.isFinishedRun(): Boolean =
    session.status == "completed" && session.finishedAt != null &&
        session.report?.completionKind == ScanCompletionKind.NORMAL && session.report?.terminationReason == null &&
        session.report?.diagnoses?.none { it.code == "network_scope_unverified" } == true
