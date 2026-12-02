package com.poyka.ripdpi.ui.screens.diagnostics.history

import androidx.compose.runtime.Immutable
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsContextGroupUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsNetworkSnapshotUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.screens.diagnostics.history.detail.SelectiveMatrixPairingUiModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

enum class HistorySection {
    Connections,
    Diagnostics,
    Events,
}

@Immutable
data class HistoryConnectionFiltersUiModel(
    val mode: String? = null,
    val status: String? = null,
    val query: String = "",
)

@Immutable
data class HistoryConnectionRowUiModel(
    val id: String,
    val title: String,
    val subtitle: String,
    val serviceMode: String,
    val connectionState: String,
    val networkType: String,
    val startedAtLabel: String,
    val summary: String?,
    val rememberedPolicyBadge: String? = null,
    val metrics: ImmutableList<DiagnosticsMetricUiModel>,
    val tone: DiagnosticsTone,
)

@Immutable
data class HistoryConnectionDetailUiModel(
    val session: HistoryConnectionRowUiModel,
    val highlights: ImmutableList<DiagnosticsMetricUiModel>,
    val contextGroups: ImmutableList<DiagnosticsContextGroupUiModel>,
    val snapshots: ImmutableList<DiagnosticsNetworkSnapshotUiModel>,
    val events: ImmutableList<DiagnosticsEventUiModel>,
)

@Immutable
data class HistoryConnectionsUiModel(
    val filters: HistoryConnectionFiltersUiModel = HistoryConnectionFiltersUiModel(),
    val sessions: ImmutableList<HistoryConnectionRowUiModel> = persistentListOf(),
    val modes: ImmutableList<String> = persistentListOf(),
    val statuses: ImmutableList<String> = persistentListOf(),
    val focusedSessionId: String? = null,
)

@Immutable
data class GroupedEventUiModel(
    val representative: DiagnosticsEventUiModel,
    val count: Int,
    val lastTimestampLabel: String?,
)

@Immutable
data class HistoryEventIdentityUiModel(
    val id: String,
    val createdAt: Long,
    val matchesFilters: Boolean = true,
)

@Immutable
data class HistoryUiState(
    val selectedSection: HistorySection = HistorySection.Connections,
    val connections: HistoryConnectionsUiModel = HistoryConnectionsUiModel(),
    val diagnostics: DiagnosticsSessionsUiModel = DiagnosticsSessionsUiModel(),
    val events: DiagnosticsEventsUiModel = DiagnosticsEventsUiModel(),
    val groupedEvents: ImmutableList<GroupedEventUiModel> = persistentListOf(),
    val eventTimeline: ImmutableList<HistoryEventIdentityUiModel> = persistentListOf(),
    val selectedConnectionDetail: HistoryConnectionDetailUiModel? = null,
    val selectedDiagnosticsDetail: DiagnosticsSessionDetailUiModel? = null,
    val selectedMatrixPairing: SelectiveMatrixPairingUiModel? = null,
    val selectedEvent: DiagnosticsEventUiModel? = null,
    val isRefreshing: Boolean = false,
    /** True until the first repository snapshot arrives, so the empty state does not flash on a cold open. */
    val isLoading: Boolean = false,
    val hasConnectionHistory: Boolean = connections.sessions.isNotEmpty(),
    val hasDiagnosticsHistory: Boolean = diagnostics.sessions.isNotEmpty(),
    val hasEventHistory: Boolean = events.events.isNotEmpty(),
)
