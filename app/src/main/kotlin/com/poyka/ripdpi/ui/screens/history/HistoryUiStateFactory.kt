package com.poyka.ripdpi.ui.screens.history

import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsEventFiltersUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsEventsUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsSessionDetailUiMapper
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsSessionFiltersUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsSessionsUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsUiCoreSupport
import com.poyka.ripdpi.ui.screens.diagnostics.state.matchesQuery
import com.poyka.ripdpi.ui.screens.diagnostics.state.toEventUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.toSessionRowUiModel
import com.poyka.ripdpi.ui.screens.status.message
import kotlinx.collections.immutable.toImmutableList
import javax.inject.Inject

internal class HistoryUiStateFactory
    @Inject
    constructor(
        private val coreSupport: DiagnosticsUiCoreSupport,
        private val connectionDetailUiFactory: HistoryConnectionDetailUiFactory,
        private val diagnosticsSessionDetailUiMapper: DiagnosticsSessionDetailUiMapper,
    ) {
        fun buildUiState(
            repositorySnapshot: HistoryRepositorySnapshot,
            selectedSection: HistorySection,
            connectionFilters: HistoryConnectionFilterState,
            diagnosticsFilters: HistoryDiagnosticsFilterState,
            eventFilters: HistoryEventFilterState,
            detailState: HistoryDetailState,
        ): HistoryUiState {
            val connectionRows =
                repositorySnapshot.connectionSessions.map(connectionDetailUiFactory::toConnectionRowUiModel)
            val filteredConnections = connectionRows.filter { it.matches(connectionFilters) }
            val diagnosticsRows = repositorySnapshot.scanSessions.map(coreSupport::toSessionRowUiModel)
            val filteredDiagnostics = diagnosticsRows.filter { it.matches(diagnosticsFilters) }
            val eventModels = repositorySnapshot.nativeEvents.map(coreSupport::toEventUiModel)
            val filteredEvents = eventModels.filter { it.matches(eventFilters) }

            val groupedEvents = groupConsecutiveEvents(filteredEvents)
            val matchingEventIds = filteredEvents.mapTo(hashSetOf()) { it.id }
            val selectedConnection =
                detailState.selectedConnectionDetail?.let(
                    connectionDetailUiFactory::toConnectionDetail,
                )
            val selectedDiagnostics =
                detailState.selectedDiagnosticsDetail?.let {
                    diagnosticsSessionDetailUiMapper.toSessionDetailUiModel(it, showSensitiveDetails = false)
                }

            return HistoryUiState(
                selectedSection = selectedSection,
                hasConnectionHistory = connectionRows.isNotEmpty(),
                hasDiagnosticsHistory = diagnosticsRows.isNotEmpty(),
                hasEventHistory = eventModels.isNotEmpty(),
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
                        focusedSessionId = detailState.selectedConnectionDetail?.session?.id,
                    ),
                diagnostics =
                    diagnosticsSessions(diagnosticsFilters, diagnosticsRows, filteredDiagnostics, detailState),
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
                        focusedEventId = detailState.selectedEventId,
                    ),
                groupedEvents = groupedEvents.toImmutableList(),
                eventTimeline =
                    repositorySnapshot.nativeEvents
                        .map { event ->
                            HistoryEventIdentityUiModel(
                                id = event.id,
                                createdAt = event.createdAt,
                                matchesFilters = event.id in matchingEventIds,
                            )
                        }.toImmutableList(),
                selectedConnectionDetail = selectedConnection,
                selectedDiagnosticsDetail = selectedDiagnostics,
                selectedMatrixPairing =
                    detailState.selectedDiagnosticsDetail?.let {
                        selectiveMatrixPairing(
                            it,
                            repositorySnapshot.scanSessions,
                            diagnosticsRows,
                            detailState.matrixPair,
                        )
                    },
                selectedEvent = eventModels.firstOrNull { it.id == detailState.selectedEventId },
            )
        }
    }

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
