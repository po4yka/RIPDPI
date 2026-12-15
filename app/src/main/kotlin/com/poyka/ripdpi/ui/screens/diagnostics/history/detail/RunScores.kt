package com.poyka.ripdpi.ui.screens.diagnostics.history.detail

import androidx.compose.runtime.Immutable
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.checkScore
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.isFinishedRun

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
    val versions = selected.session.report?.packVersions
    val sameProfile = selected.session.profileId == other.session.profileId
    val comparable = sameProfile && selected.session.id != other.session.id
    if (!comparable || !selected.isFinishedRun() || !other.isFinishedRun()) return null
    return if (versions == other.session.report?.packVersions && selected.probeCounts() == other.probeCounts()) {
        val first = selected.checkScore()
        val second = other.checkScore()
        if (first == null || second == null) null else RunScores(first, second, !versions.isNullOrEmpty())
    } else {
        null
    }
}

private fun DiagnosticSessionDetail.probeCounts() = results.groupingBy { it.probeType to it.target }.eachCount()
