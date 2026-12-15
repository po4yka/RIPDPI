package com.poyka.ripdpi.ui.screens.diagnostics.history

import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionDetail
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.evidence.selective.SelectiveMatrixComparison
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.ui.screens.diagnostics.history.detail.RunScores

internal data class HistoryConnectionFilterState(
    val modeFilter: String? = null,
    val statusFilter: String? = null,
    val search: String = "",
)

internal data class HistoryDiagnosticsFilterState(
    val pathModeFilter: String? = null,
    val statusFilter: String? = null,
    val search: String = "",
)

internal data class HistoryEventFilterState(
    val sourceFilter: String? = null,
    val severityFilter: String? = null,
    val search: String = "",
    val autoScroll: Boolean = true,
)

internal data class HistoryDetailState(
    val selectedConnectionDetail: DiagnosticConnectionDetail? = null,
    val selectedDiagnosticsDetail: DiagnosticSessionDetail? = null,
    /** The selected diagnostics session compared with a second selective matrix session. */
    val matrixPair: HistoryMatrixPairState? = null,
    val selectedEventId: String? = null,
)

internal data class HistoryRepositorySnapshot(
    val connectionSessions: List<DiagnosticConnectionSession> = emptyList(),
    val scanSessions: List<DiagnosticScanSession> = emptyList(),
    val nativeEvents: List<DiagnosticEvent> = emptyList(),
)

internal data class HistoryMatrixPairState(
    val pairedSessionId: String,
    val comparison: SelectiveMatrixComparison?,
    val scores: RunScores? = null,
)
