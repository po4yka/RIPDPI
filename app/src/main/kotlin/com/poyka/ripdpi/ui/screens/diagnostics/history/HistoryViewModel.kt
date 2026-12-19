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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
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
        dispatchers: com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers,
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

        private val connections =
            historyPages(
                connectionFilters,
                localeState,
                120,
                diagnosticsHistorySource::observeConnectionSessions,
                historyUiStateFactory::matchesConnection,
                { it.startedAt to it.id },
            ).map { (filters, rows) -> historyUiStateFactory.connections(rows, filters) }

        private val scans =
            historyPages(
                diagnosticsFilters,
                localeState,
                120,
                diagnosticsHistorySource::observeDiagnosticsSessions,
                historyUiStateFactory::matchesScan,
                { it.startedAt to it.id },
            ).combine(
                detailState
                    .map {
                        HistoryDetailState(
                            selectedDiagnosticsDetail = it.selectedDiagnosticsDetail,
                            matrixPair = it.matrixPair,
                        )
                    }.distinctUntilChanged(),
            ) { (filters, rows), detail ->
                historyUiStateFactory.scans(rows, filters, detail)
            }

        private val events =
            historyPages(
                eventFilters,
                localeState,
                250,
                diagnosticsHistorySource::observeNativeEvents,
                historyUiStateFactory::matchesEvent,
                { it.createdAt to it.id },
            ).combine(detailState.map { it.selectedEventId }.distinctUntilChanged()) { (filters, rows), id ->
                historyUiStateFactory.events(rows, filters, id)
            }

        private val details = combine(detailState, localeState) { detail, _ -> historyUiStateFactory.details(detail) }

        val uiState: StateFlow<HistoryUiState> =
            combine(connections, scans, events, details, selectedSectionRequest, ::combineHistory)
                .combine(refreshing) { state, active -> state.copy(isRefreshing = active) }
                .flowOn(dispatchers.default)
                .stateIn(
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
): Flow<Pair<F, List<T>>> =
    combine(filters, locale) { current, _ -> current to predicate(current) }.flatMapLatest { (filter, matches) ->
        observe(size, null, null).conflate().map { recent ->
            if (matches == null || recent.size < size) return@map filter to recent
            val rows = recent.toMutableList()
            var cursor = key(recent.last())
            do {
                val page = observe(size, cursor.first, cursor.second).first()
                page.filterTo(rows, matches)
                if (page.isEmpty()) break
                cursor = key(page.last())
            } while (page.size == size)
            filter to rows
        }
    }
