package com.poyka.ripdpi.ui.screens.diagnostics.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.diagnostics.DiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.DiagnosticsHistorySource
import com.poyka.ripdpi.ui.screens.diagnostics.state.actions.loadSessionDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@Suppress("TooManyFunctions")
@HiltViewModel
class HistoryViewModel
    @Inject
    internal constructor(
        diagnosticsHistorySource: DiagnosticsHistorySource,
        historyDetailLoader: HistoryDetailLoader,
        private val diagnosticsBootstrapper: DiagnosticsBootstrapper,
        historyUiStateFactory: HistoryUiStateFactory,
    ) : ViewModel() {
        private var initialized = false
        private val selectedSectionRequest = MutableStateFlow(HistorySection.Connections)
        private val connectionFilters = MutableStateFlow(HistoryConnectionFilterState())
        private val diagnosticsFilters = MutableStateFlow(HistoryDiagnosticsFilterState())
        private val eventFilters = MutableStateFlow(HistoryEventFilterState())
        private val detailState = MutableStateFlow(HistoryDetailState())
        private val refreshing = MutableStateFlow(false)
        private val localeState = MutableStateFlow("")

        private val connectionActions =
            HistoryConnectionActions(
                scope = viewModelScope,
                connectionFilters = connectionFilters,
                detailState = detailState,
                loadConnectionDetail = historyDetailLoader::loadConnectionDetail,
            )

        private val diagnosticsActions =
            HistoryDiagnosticsActions(
                scope = viewModelScope,
                diagnosticsFilters = diagnosticsFilters,
                detailState = detailState,
                loadSessionDetail = historyDetailLoader::loadDiagnosticsDetail,
            )

        private val eventActions =
            HistoryEventActions(
                eventFilters = eventFilters,
                detailState = detailState,
            )

        private val repositorySnapshot =
            combine(
                historyPages(
                    connectionFilters,
                    localeState,
                    120,
                    diagnosticsHistorySource::observeConnectionSessions,
                    historyUiStateFactory::matchesConnection,
                    { it.startedAt to it.id },
                ),
                historyPages(
                    diagnosticsFilters,
                    localeState,
                    120,
                    diagnosticsHistorySource::observeDiagnosticsSessions,
                    historyUiStateFactory::matchesScan,
                    { it.startedAt to it.id },
                ),
                historyPages(
                    eventFilters,
                    localeState,
                    250,
                    diagnosticsHistorySource::observeNativeEvents,
                    historyUiStateFactory::matchesEvent,
                    { it.createdAt to it.id },
                ),
            ) { connectionSessions, scanSessions, nativeEvents ->
                HistoryRepositorySnapshot(
                    connectionSessions = connectionSessions,
                    scanSessions = scanSessions,
                    nativeEvents = nativeEvents,
                )
            }

        val uiState: StateFlow<HistoryUiState> =
            combine(
                repositorySnapshot,
                selectedSectionRequest,
                connectionFilters,
                diagnosticsFilters,
                eventFilters,
                detailState,
                refreshing,
                localeState,
            ) { values ->
                historyUiStateFactory
                    .buildUiState(
                        repositorySnapshot = values[0] as HistoryRepositorySnapshot,
                        selectedSection = values[1] as HistorySection,
                        connectionFilters = values[2] as HistoryConnectionFilterState,
                        diagnosticsFilters = values[3] as HistoryDiagnosticsFilterState,
                        eventFilters = values[4] as HistoryEventFilterState,
                        detailState = values[5] as HistoryDetailState,
                    ).copy(isRefreshing = values[6] as Boolean)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = HistoryUiState(isLoading = true),
            )

        fun onLocaleChanged(localeTags: String) {
            localeState.value = localeTags
        }

        fun initialize() {
            if (initialized) {
                return
            }
            initialized = true
            viewModelScope.launch {
                diagnosticsBootstrapper.initialize()
            }
        }

        fun refresh() {
            viewModelScope.launch {
                refreshing.value = true
                diagnosticsBootstrapper.initialize()
                delay(REFRESH_SETTLE_DELAY_MS)
                refreshing.value = false
            }
        }

        fun selectSection(section: HistorySection) {
            // Open details belong to their section; leaving them open stacks sheets once the window narrows.
            if (section != selectedSectionRequest.value) {
                connectionActions.dismissDetail()
                diagnosticsActions.dismissDetail()
                eventActions.dismissDetail()
            }
            selectedSectionRequest.value = section
        }

        fun setConnectionModeFilter(mode: String?) = connectionActions.setModeFilter(mode)

        fun setConnectionStatusFilter(status: String?) = connectionActions.setStatusFilter(status)

        fun setConnectionSearch(query: String) = connectionActions.setSearch(query)

        fun clearConnectionFilters() = connectionActions.clearFilters()

        fun setDiagnosticsPathModeFilter(pathMode: String?) = diagnosticsActions.setPathModeFilter(pathMode)

        fun setDiagnosticsStatusFilter(status: String?) = diagnosticsActions.setStatusFilter(status)

        fun setDiagnosticsSearch(query: String) = diagnosticsActions.setSearch(query)

        fun clearDiagnosticsFilters() = diagnosticsActions.clearFilters()

        fun toggleEventFilter(
            source: String? = null,
            severity: String? = null,
        ) = eventActions.toggleFilter(source, severity)

        fun setEventSearch(query: String) = eventActions.setSearch(query)

        fun clearEventFilters() = eventActions.clearFilters()

        fun setEventAutoScroll(enabled: Boolean) = eventActions.setAutoScroll(enabled)

        fun selectConnection(sessionId: String) = connectionActions.selectConnection(sessionId)

        fun dismissConnectionDetail() = connectionActions.dismissDetail()

        fun selectDiagnosticsSession(sessionId: String) = diagnosticsActions.selectSession(sessionId)

        fun dismissDiagnosticsDetail() = diagnosticsActions.dismissDetail()

        fun compareMatrixSession(sessionId: String) = diagnosticsActions.compareMatrixSession(sessionId)

        fun selectEvent(eventId: String) = eventActions.selectEvent(eventId)

        fun dismissEventDetail() = eventActions.dismissDetail()

        private companion object {
            const val REFRESH_SETTLE_DELAY_MS = 300L
        }
    }

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private fun <T, F> historyPages(
    filters: StateFlow<F>,
    locale: StateFlow<String>,
    size: Int,
    observe: (Int, Long?, String?) -> Flow<List<T>>,
    predicate: (F) -> ((T) -> Boolean)?,
    key: (T) -> Pair<Long, String>,
): Flow<List<T>> =
    combine(filters, locale) { current, _ -> predicate(current) }.flatMapLatest { matches ->
        observe(size, null, null).conflate().map { recent ->
            if (matches == null || recent.size < size) return@map recent
            val rows = recent.toMutableList()
            var cursor = key(recent.last())
            do {
                val page = observe(size, cursor.first, cursor.second).first()
                page.filterTo(rows, matches)
                if (page.isEmpty()) break
                cursor = key(page.last())
            } while (page.size == size)
            rows
        }
    }
