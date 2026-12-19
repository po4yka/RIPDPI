package com.poyka.ripdpi.ui.screens.diagnostics.history

import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiCoreSupport
import com.poyka.ripdpi.ui.feature.diagnostics.matchesQuery
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventFiltersUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionFiltersUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toSessionRowUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.history.detail.selectiveMatrixPairing
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsSessionDetailUiMapper
import kotlinx.collections.immutable.toImmutableList
import javax.inject.Inject

internal class HistoryUiStateFactory
    @Inject
    constructor(
        private val coreSupport: DiagnosticsUiCoreSupport,
        private val connectionDetailUiFactory: HistoryConnectionDetailUiFactory,
        private val diagnosticsSessionDetailUiMapper: DiagnosticsSessionDetailUiMapper,
    ) {
        fun matchesConnection(filter: HistoryConnectionFilterState): ((DiagnosticConnectionSession) -> Boolean)? {
            if (filter.modeFilter == null && filter.statusFilter == null && filter.search.isBlank()) return null
            return { row -> connectionDetailUiFactory.toConnectionRowUiModel(row).matches(filter) }
        }

        fun matchesScan(filter: HistoryDiagnosticsFilterState): ((DiagnosticScanSession) -> Boolean)? {
            if (filter.pathModeFilter == null && filter.statusFilter == null && filter.search.isBlank()) return null
            return { row -> coreSupport.toSessionRowUiModel(row).matches(filter) }
        }

        fun matchesEvent(filter: HistoryEventFilterState): ((DiagnosticEvent) -> Boolean)? {
            if (filter.sourceFilter == null && filter.severityFilter == null && filter.search.isBlank()) return null
            return { row -> coreSupport.toEventUiModel(row).matches(filter) }
        }

        fun connections(
            rows: List<DiagnosticConnectionSession>,
            connectionFilters: HistoryConnectionFilterState,
        ): HistoryUiState {
            val connectionRows =
                rows.map(connectionDetailUiFactory::toConnectionRowUiModel)
            val filteredConnections = connectionRows.filter { it.matches(connectionFilters) }
            return HistoryUiState(
                hasConnectionHistory = connectionRows.isNotEmpty(),
                connections =
                    HistoryConnectionsUiModel(
                        filters =
                            HistoryConnectionFiltersUiModel(
                                mode = connectionFilters.modeFilter,
                                status = connectionFilters.statusFilter,
                                query = connectionFilters.search,
                            ),
                        sessions = filteredConnections.toImmutableList(),
                        modes = connectionRows.map { it.serviceMode }.distinct().toImmutableList(),
                        statuses = connectionRows.map { it.connectionState }.distinct().toImmutableList(),
                    ),
            )
        }

        fun scans(
            rows: List<DiagnosticScanSession>,
            diagnosticsFilters: HistoryDiagnosticsFilterState,
            detailState: HistoryDetailState,
        ): HistoryUiState {
            val diagnosticsRows = rows.map(coreSupport::toSessionRowUiModel)
            val filteredDiagnostics = diagnosticsRows.filter { it.matches(diagnosticsFilters) }
            return HistoryUiState(
                hasDiagnosticsHistory = diagnosticsRows.isNotEmpty(),
                diagnostics =
                    diagnosticsSessions(diagnosticsFilters, diagnosticsRows, filteredDiagnostics, detailState),
                selectedMatrixPairing =
                    detailState.selectedDiagnosticsDetail?.let {
                        selectiveMatrixPairing(
                            it,
                            rows,
                            diagnosticsRows,
                            detailState.matrixPair,
                        )
                    },
            )
        }

        fun events(
            rows: List<DiagnosticEvent>,
            eventFilters: HistoryEventFilterState,
            selectedId: String?,
        ): HistoryUiState {
            val eventModels = rows.map(coreSupport::toEventUiModel)
            val filteredEvents = eventModels.filter { it.matches(eventFilters) }

            val groupedEvents = groupConsecutiveEvents(filteredEvents)
            val matchingEventIds = filteredEvents.mapTo(hashSetOf()) { it.id }
            return HistoryUiState(
                hasEventHistory = eventModels.isNotEmpty(),
                events =
                    DiagnosticsEventsUiModel(
                        filters =
                            DiagnosticsEventFiltersUiModel(
                                source = eventFilters.sourceFilter,
                                severity = eventFilters.severityFilter,
                                search = eventFilters.search,
                                autoScroll = eventFilters.autoScroll,
                            ),
                        events = filteredEvents.toImmutableList(),
                        availableSources = eventModels.map { it.source }.distinct().toImmutableList(),
                        availableSeverities = eventModels.map { it.severity }.distinct().toImmutableList(),
                        focusedEventId = selectedId,
                    ),
                groupedEvents = groupedEvents.toImmutableList(),
                eventTimeline =
                    rows
                        .map { event ->
                            HistoryEventIdentityUiModel(
                                id = event.id,
                                createdAt = event.createdAt,
                                matchesFilters = event.id in matchingEventIds,
                            )
                        }.toImmutableList(),
                selectedEvent = eventModels.firstOrNull { it.id == selectedId },
            )
        }

        fun details(detailState: HistoryDetailState): HistoryUiState {
            val selectedConnection =
                detailState.selectedConnectionDetail?.let(
                    connectionDetailUiFactory::toConnectionDetail,
                )
            val selectedDiagnostics =
                detailState.selectedDiagnosticsDetail?.let {
                    diagnosticsSessionDetailUiMapper.toSessionDetailUiModel(it, showSensitiveDetails = false)
                }

            return HistoryUiState(
                connections =
                    HistoryConnectionsUiModel(
                        focusedSessionId = detailState.selectedConnectionDetail?.session?.id,
                    ),
                selectedConnectionDetail = selectedConnection,
                selectedDiagnosticsDetail = selectedDiagnostics,
            )
        }
    }

internal fun combineHistory(
    connections: HistoryUiState,
    scans: HistoryUiState,
    events: HistoryUiState,
    details: HistoryUiState,
    section: HistorySection,
): HistoryUiState =
    events.copy(
        selectedSection = section,
        connections = connections.connections.copy(focusedSessionId = details.connections.focusedSessionId),
        hasConnectionHistory = connections.hasConnectionHistory,
        diagnostics = scans.diagnostics,
        hasDiagnosticsHistory = scans.hasDiagnosticsHistory,
        selectedConnectionDetail = details.selectedConnectionDetail,
        selectedDiagnosticsDetail = details.selectedDiagnosticsDetail,
        selectedMatrixPairing =
            scans.selectedMatrixPairing?.takeIf {
                scans.diagnostics.focusedSessionId == details.selectedDiagnosticsDetail?.session?.id
            },
    )

private fun diagnosticsSessions(
    filters: HistoryDiagnosticsFilterState,
    rows: List<DiagnosticsSessionRowUiModel>,
    filtered: List<DiagnosticsSessionRowUiModel>,
    detailState: HistoryDetailState,
): DiagnosticsSessionsUiModel =
    DiagnosticsSessionsUiModel(
        filters =
            DiagnosticsSessionFiltersUiModel(
                pathMode = filters.pathModeFilter,
                status = filters.statusFilter,
                query = filters.search,
            ),
        sessions = filtered.toImmutableList(),
        pathModes = rows.map { it.pathMode }.distinct().toImmutableList(),
        statuses = rows.map { it.status }.distinct().toImmutableList(),
        focusedSessionId = detailState.selectedDiagnosticsDetail?.session?.id,
    )

private fun HistoryConnectionRowUiModel.matches(filters: HistoryConnectionFilterState): Boolean =
    (filters.modeFilter == null || serviceMode == filters.modeFilter) &&
        (filters.statusFilter == null || connectionState.equals(filters.statusFilter, ignoreCase = true)) &&
        matchesQuery(filters.search)

private fun DiagnosticsSessionRowUiModel.matches(filters: HistoryDiagnosticsFilterState): Boolean =
    (filters.pathModeFilter == null || pathMode == filters.pathModeFilter) &&
        (filters.statusFilter == null || status.equals(filters.statusFilter, ignoreCase = true)) &&
        matchesQuery(filters.search)

private fun DiagnosticsEventUiModel.matches(filters: HistoryEventFilterState): Boolean =
    (filters.sourceFilter == null || source.equals(filters.sourceFilter, ignoreCase = true)) &&
        (filters.severityFilter == null || severity.equals(filters.severityFilter, ignoreCase = true)) &&
        matchesQuery(filters.search)

/**
 * Collapses consecutive events that share the same severity, source, and message
 * into [GroupedEventUiModel] entries. Single occurrences get count = 1 and no
 * last-timestamp label.
 */
internal fun groupConsecutiveEvents(events: List<DiagnosticsEventUiModel>): List<GroupedEventUiModel> {
    if (events.isEmpty()) return emptyList()

    val result = mutableListOf<GroupedEventUiModel>()
    var currentFirst = events.first()
    var currentLast = currentFirst
    var count = 1

    for (i in 1 until events.size) {
        val event = events[i]
        if (event.severity == currentFirst.severity &&
            event.source == currentFirst.source &&
            event.message == currentFirst.message
        ) {
            count++
            currentLast = event
        } else {
            result +=
                GroupedEventUiModel(
                    representative = currentFirst,
                    count = count,
                    lastTimestampLabel =
                        if (count > 1 && currentLast.createdAtLabel != currentFirst.createdAtLabel) {
                            currentLast.createdAtLabel
                        } else {
                            null
                        },
                )
            currentFirst = event
            currentLast = event
            count = 1
        }
    }
    result +=
        GroupedEventUiModel(
            representative = currentFirst,
            count = count,
            lastTimestampLabel =
                if (count > 1 && currentLast.createdAtLabel != currentFirst.createdAtLabel) {
                    currentLast.createdAtLabel
                } else {
                    null
                },
        )
    return result
}
