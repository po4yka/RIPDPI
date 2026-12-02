package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsSessionFiltersUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsSessionsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.matchesQuery
import kotlinx.collections.immutable.toImmutableList

internal fun DiagnosticsUiFactorySupport.buildSessionsUiModel(
    sessions: List<DiagnosticScanSession>,
    sessionRows: List<DiagnosticsSessionRowUiModel>,
    sessionSearch: String,
    selectedSessionDetail: DiagnosticsSessionDetailUiModel?,
): DiagnosticsSessionsUiModel {
    val filteredSessions = sessionRows.filter { session -> session.matchesQuery(sessionSearch) }
    return DiagnosticsSessionsUiModel(
        filters = DiagnosticsSessionFiltersUiModel(query = sessionSearch),
        sessions = filteredSessions.toImmutableList(),
        pathModes = sessions.map { it.pathMode }.distinct().toImmutableList(),
        statuses = sessions.map { it.status }.distinct().toImmutableList(),
        focusedSessionId = selectedSessionDetail?.session?.id,
    )
}
