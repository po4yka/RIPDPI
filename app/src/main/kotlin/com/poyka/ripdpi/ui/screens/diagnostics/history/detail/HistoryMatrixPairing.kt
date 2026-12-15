package com.poyka.ripdpi.ui.screens.diagnostics.history.detail

import androidx.compose.runtime.Immutable
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.evidence.selective.SelectiveMatrixComparison
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.history.HistoryMatrixPairState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlin.math.abs

/** Pair selection for an open selective matrix session and, once a second session is chosen, the comparison. */
@Immutable
data class SelectiveMatrixPairingUiModel(
    val candidates: ImmutableList<SelectiveMatrixPairCandidateUiModel>,
    /** Target id to the label the open session measured, for display only. */
    val targetLabels: ImmutableMap<String, String>,
    val pairedSessionId: String? = null,
    val comparison: SelectiveMatrixComparison? = null,
    val general: Boolean = false,
    val scores: RunScores? = null,
)

@Immutable
data class SelectiveMatrixPairCandidateUiModel(
    val sessionId: String,
    val transport: String?,
    val startedAtLabel: String,
    val pathMode: String? = null,
)

internal fun selectiveMatrixPairing(
    detail: DiagnosticSessionDetail,
    sessions: List<DiagnosticScanSession>,
    rows: List<DiagnosticsSessionRowUiModel>,
    pair: HistoryMatrixPairState?,
): SelectiveMatrixPairingUiModel? {
    val attempts = detail.results.filter { it.probeType == MatrixAttemptProbeType }
    val general = attempts.isEmpty()
    if (general && detail.results.isEmpty()) return null
    val startedAtLabels = rows.associate { it.id to it.startedAtLabel }
    val candidates =
        sessions.filter { session ->
            session.id != detail.session.id &&
                if (general) {
                    session.profileId == detail.session.profileId && session.status == "completed" &&
                        session.matrixRevisions == null
                } else {
                    session.matrixRevisions != null
                }
        }
    if (general && candidates.isEmpty()) return null
    return SelectiveMatrixPairingUiModel(
        general = general,
        scores = pair?.scores,
        // Sessions saved before pairing revisions existed cannot be compared, so they are not offered.
        candidates =
            candidates
                // Nearest runs first: only a run within the pairing window can be compared.
                .sortedBy { abs(it.startedAt - detail.session.startedAt) }
                .take(MaxPairCandidates)
                .map { session ->
                    SelectiveMatrixPairCandidateUiModel(
                        session.id,
                        session.networkTransport,
                        startedAtLabels[session.id].orEmpty(),
                        if (general) session.pathMode else null,
                    )
                }.toImmutableList(),
        targetLabels =
            attempts
                .mapNotNull { result ->
                    result.details.firstOrNull { it.key == "targetId" }?.let { it.value to result.target }
                }.toMap()
                .toImmutableMap(),
        pairedSessionId = pair?.pairedSessionId,
        comparison = pair?.comparison,
    )
}

private const val MatrixAttemptProbeType = "selective_availability"

// shortcut: a fixed cap keeps the sheet short, add paging if users need older runs.
private const val MaxPairCandidates = 6
