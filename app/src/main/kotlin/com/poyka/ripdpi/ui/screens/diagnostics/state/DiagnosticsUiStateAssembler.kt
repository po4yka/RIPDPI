package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.network.currentNetworkScopeKey
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.ui.feature.diagnostics.model.ConfigSnapshot
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsUiState
import com.poyka.ripdpi.ui.feature.diagnostics.model.FilterState
import com.poyka.ripdpi.ui.feature.diagnostics.model.LiveDataSnapshot
import com.poyka.ripdpi.ui.feature.diagnostics.model.LiveRuntimeSnapshot
import com.poyka.ripdpi.ui.feature.diagnostics.model.ScanDataSnapshot
import com.poyka.ripdpi.ui.feature.diagnostics.model.ScanLifecycleState
import com.poyka.ripdpi.ui.feature.diagnostics.model.SelectionState
import com.poyka.ripdpi.ui.feature.diagnostics.model.SessionDetailState
import com.poyka.ripdpi.ui.feature.diagnostics.model.UiControlState
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.selectActiveConnectionPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

private const val DiagnosticsStateSubscriptionMillis = 5_000L
private const val DiagnosticsRememberedPolicyLimit = 64

internal class DiagnosticsUiStateAssembler
    @Inject
    constructor(
        private val uiStateFactory: DiagnosticsUiStateFactory,
        private val dispatchers: AppCoroutineDispatchers,
    ) {
        fun assemble(
            scope: CoroutineScope,
            interactionDependencies: DiagnosticsInteractionDependencies,
            contextDependencies: DiagnosticsContextDependencies,
            selectionState: StateFlow<SelectionState>,
            filterState: StateFlow<FilterState>,
            sessionDetailState: StateFlow<SessionDetailState>,
            scanLifecycleState: StateFlow<ScanLifecycleState>,
            localeState: StateFlow<String>,
        ): DiagnosticsUiStates {
            val projectionScope = CoroutineScope(scope.coroutineContext + dispatchers.default)
            val data =
                assembleDiagnosticsDataState(
                    scope = projectionScope,
                    interactionDependencies = interactionDependencies,
                    contextDependencies = contextDependencies,
                )
            val controls =
                assembleControlState(
                    scope = projectionScope,
                    selectionState = selectionState,
                    filterState = filterState,
                    sessionDetailState = sessionDetailState,
                    scanLifecycleState = scanLifecycleState,
                )

            var previous: DiagnosticsUiState? = null
            val full =
                combine(data, controls, localeState) { diagnosticsData, controls, _ ->
                    uiStateFactory
                        .buildUiState(
                            buildInput(
                                diagnosticsData = diagnosticsData,
                                controls = controls,
                            ),
                        ).let(::reprojectSelectedProbe)
                        .reuseUnchangedSections(previous)
                        .also { previous = it }
                }.stateIn(
                    scope = projectionScope,
                    started = SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                    initialValue = uiStateFactory.initialUiState(),
                )
            return DiagnosticsUiStates(
                full = full,
                screen =
                    full.map(DiagnosticsUiState::toScreenUiState).stateIn(
                        scope = projectionScope,
                        started = SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                        initialValue = full.value.toScreenUiState(),
                    ),
            )
        }

        private fun reprojectSelectedProbe(state: DiagnosticsUiState): DiagnosticsUiState {
            val selected = state.selectedProbe ?: return state
            val projected =
                state.selectedSessionDetail
                    ?.probeGroups
                    ?.asSequence()
                    ?.flatMap { it.items.asSequence() }
                    ?.firstOrNull { it.id == selected.id }
                    ?: state.scan.latestResults.firstOrNull { it.id == selected.id }
                    ?: state.selectedStrategyProbeCandidate
                        ?.resultGroups
                        ?.asSequence()
                        ?.flatMap { it.items.asSequence() }
                        ?.firstOrNull { it.id == selected.id }
            return state.copy(selectedProbe = projected ?: selected)
        }

        private fun projectSessionDetail(state: SessionDetailState): DiagnosticsSessionDetailUiModel? =
            state.selectedSessionDetail?.let { detail ->
                uiStateFactory.toSessionDetailUiModel(
                    detail = detail,
                    showSensitiveDetails = state.sensitiveSessionDetailsVisible,
                )
            }

        private fun assembleDiagnosticsDataState(
            scope: CoroutineScope,
            interactionDependencies: DiagnosticsInteractionDependencies,
            contextDependencies: DiagnosticsContextDependencies,
        ): StateFlow<DiagnosticsAssemblyData> {
            val live = assembleLiveDataState(scope, interactionDependencies, contextDependencies)
            val scan = assembleScanDataState(scope, interactionDependencies)
            val config = assembleConfigState(scope, contextDependencies)
            return combine(live, scan, config) { liveData, scanData, configData ->
                DiagnosticsAssemblyData(
                    live = liveData,
                    scan = scanData,
                    config = configData,
                )
            }.stateIn(
                scope,
                SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                DiagnosticsAssemblyData(
                    live = LiveDataSnapshot.EMPTY,
                    scan = ScanDataSnapshot.EMPTY,
                    config = config.value,
                ),
            )
        }

        private fun assembleLiveDataState(
            scope: CoroutineScope,
            interactionDependencies: DiagnosticsInteractionDependencies,
            contextDependencies: DiagnosticsContextDependencies,
        ): StateFlow<LiveDataSnapshot> {
            val timeline = interactionDependencies.diagnosticsTimelineSource
            val archivedTelemetry = assembleArchivedTelemetryState(scope, interactionDependencies)
            val liveRuntime = assembleLiveRuntimeState(scope, interactionDependencies)
            val currentTelemetry =
                combine(
                    contextDependencies.serviceStateStore.status,
                    contextDependencies.serviceStateStore.telemetry,
                    timeline.activeConnectionSession,
                ) { (status, mode), telemetry, activeConnectionSession ->
                    buildCurrentServiceTelemetry(
                        status = status,
                        mode = mode,
                        telemetry = telemetry,
                        activeConnectionSession = activeConnectionSession,
                    )
                }.stateIn(
                    scope,
                    SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                    null,
                )

            return combine(archivedTelemetry, liveRuntime, currentTelemetry) { archived, runtime, current ->
                archived.copy(
                    activeConnectionSession = runtime.activeConnectionSession,
                    currentTelemetry = current,
                    liveTelemetry = runtime.liveTelemetry,
                    liveNativeEvents = runtime.liveNativeEvents,
                    liveSnapshots = runtime.liveSnapshots,
                    liveContexts = runtime.liveContexts,
                )
            }.stateIn(
                scope,
                SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                LiveDataSnapshot.EMPTY,
            )
        }

        private fun assembleArchivedTelemetryState(
            scope: CoroutineScope,
            interactionDependencies: DiagnosticsInteractionDependencies,
        ): StateFlow<LiveDataSnapshot> {
            val timeline = interactionDependencies.diagnosticsTimelineSource
            return combine(
                timeline.telemetry,
                timeline.nativeEvents,
                timeline.activeScanProgress,
                timeline.snapshots,
                timeline.contexts,
            ) { telemetry, nativeEvents, progress, snapshots, contexts ->
                LiveDataSnapshot(
                    activeConnectionSession = null,
                    currentTelemetry = null,
                    telemetry = telemetry,
                    nativeEvents = nativeEvents,
                    progress = progress,
                    snapshots = snapshots,
                    contexts = contexts,
                    liveTelemetry = emptyList(),
                    liveNativeEvents = emptyList(),
                    liveSnapshots = emptyList(),
                    liveContexts = emptyList(),
                )
            }.stateIn(
                scope,
                SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                LiveDataSnapshot.EMPTY,
            )
        }

        private fun assembleLiveRuntimeState(
            scope: CoroutineScope,
            interactionDependencies: DiagnosticsInteractionDependencies,
        ): StateFlow<LiveRuntimeSnapshot> {
            val timeline = interactionDependencies.diagnosticsTimelineSource
            return combine(
                timeline.activeConnectionSession,
                timeline.liveSnapshots,
                timeline.liveContexts,
                timeline.liveTelemetry,
                timeline.liveNativeEvents,
            ) { activeConnectionSession, liveSnapshots, liveContexts, liveTelemetry, liveNativeEvents ->
                LiveRuntimeSnapshot(
                    activeConnectionSession = activeConnectionSession,
                    liveSnapshots = liveSnapshots,
                    liveContexts = liveContexts,
                    liveTelemetry = liveTelemetry,
                    liveNativeEvents = liveNativeEvents,
                )
            }.stateIn(
                scope,
                SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                LiveRuntimeSnapshot.EMPTY,
            )
        }

        private fun assembleScanDataState(
            scope: CoroutineScope,
            interactionDependencies: DiagnosticsInteractionDependencies,
        ): StateFlow<ScanDataSnapshot> {
            val timeline = interactionDependencies.diagnosticsTimelineSource
            return combine(
                timeline.profiles,
                timeline.sessions,
                timeline.approachStats,
                timeline.exports,
            ) { profiles, sessions, approachStats, exports ->
                ScanDataSnapshot(profiles, sessions, approachStats, exports)
            }.stateIn(
                scope,
                SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                ScanDataSnapshot.EMPTY,
            )
        }

        private fun assembleConfigState(
            scope: CoroutineScope,
            contextDependencies: DiagnosticsContextDependencies,
        ): StateFlow<ConfigSnapshot> =
            combine(
                contextDependencies.appSettingsRepository.settings,
                contextDependencies.rememberedPolicySource.observePolicies(
                    limit = DiagnosticsRememberedPolicyLimit,
                ),
                contextDependencies.serviceStateStore.status,
                contextDependencies.activeConnectionPolicySource.activePolicies,
                currentNetworkScopeKey(
                    contextDependencies.networkHandoverMonitor,
                    contextDependencies.networkFingerprintProvider,
                ).flowOn(dispatchers.io),
            ) { settings, rememberedPolicies, serviceStatus, activePolicies, networkScopeKey ->
                val (status, activeMode) = serviceStatus
                val connectionPolicy =
                    selectActiveConnectionPolicy(
                        serviceMode = activeMode,
                        activePolicies = activePolicies,
                    )
                ConfigSnapshot(settings, rememberedPolicies, connectionPolicy, status, activeMode, networkScopeKey)
            }.stateIn(
                scope,
                SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                ConfigSnapshot(
                    settings = AppSettingsSerializer.defaultValue,
                    rememberedPolicies = emptyList(),
                    activeConnectionPolicy = null,
                    serviceStatus = AppStatus.Halted,
                ),
            )

        private fun assembleControlState(
            scope: CoroutineScope,
            selectionState: StateFlow<SelectionState>,
            filterState: StateFlow<FilterState>,
            sessionDetailState: StateFlow<SessionDetailState>,
            scanLifecycleState: StateFlow<ScanLifecycleState>,
        ): StateFlow<UiControlState> =
            combine(
                selectionState,
                filterState,
                sessionDetailState,
                scanLifecycleState,
            ) { selection, filter, sessionDetail, scanLifecycle ->
                UiControlState(selection, filter, sessionDetail, scanLifecycle)
            }.stateIn(
                scope,
                SharingStarted.WhileSubscribed(DiagnosticsStateSubscriptionMillis),
                UiControlState(
                    selection = SelectionState(),
                    filter = FilterState(),
                    sessionDetail = SessionDetailState(),
                    scanLifecycle = ScanLifecycleState(),
                ),
            )

        private fun buildInput(
            diagnosticsData: DiagnosticsAssemblyData,
            controls: UiControlState,
        ): DiagnosticsUiStateInput {
            val live = diagnosticsData.live
            val scan = diagnosticsData.scan
            val config = diagnosticsData.config
            return DiagnosticsUiStateInput(
                profiles = scan.profiles,
                settings = config.settings,
                progress = live.progress,
                sessions = scan.sessions,
                approachStats = scan.approachStats,
                snapshots = live.snapshots,
                contexts = live.contexts,
                currentTelemetry = live.currentTelemetry,
                telemetry = live.telemetry,
                nativeEvents = live.nativeEvents,
                activeConnectionSession = live.activeConnectionSession,
                liveSnapshots = live.liveSnapshots,
                liveContexts = live.liveContexts,
                liveTelemetry = live.liveTelemetry,
                liveNativeEvents = live.liveNativeEvents,
                exports = scan.exports,
                rememberedPolicies = config.rememberedPolicies,
                activeConnectionPolicy = config.activeConnectionPolicy,
                serviceStatus = config.serviceStatus,
                serviceMode = config.serviceMode,
                currentNetworkScopeKey = config.currentNetworkScopeKey,
                selectedSectionRequest = controls.selection.selectedSectionRequest,
                selectedProfileId =
                    controls.selection.selectedProfileId
                        ?: config.settings.diagnosticsActiveProfileId.takeIf { it.isNotBlank() },
                selectiveMatrixHostsInput = controls.selection.selectiveMatrixHostsInput,
                tlsHopComparisonInput = controls.selection.tlsHopComparisonInput,
                quicVersionMatrixInput = controls.selection.quicVersionMatrixInput,
                verifiedDownloadInput = controls.selection.verifiedDownloadInput,
                verifiedUploadInput = controls.selection.verifiedUploadInput,
                transferComparisonInput = controls.selection.transferComparisonInput,
                volumeComparisonInput = controls.selection.volumeComparisonInput,
                selectedApproachMode = controls.selection.selectedApproachMode,
                selectedProbe = controls.selection.selectedProbe,
                selectedEventId = controls.selection.selectedEventId,
                sessionSearch = controls.filter.sessionSearch,
                eventSource = controls.filter.eventSourceFilter,
                eventSeverity = controls.filter.eventSeverityFilter,
                eventSearch = controls.filter.eventSearch,
                eventAutoScroll = controls.filter.eventAutoScroll,
                selectedSessionDetail = projectSessionDetail(controls.sessionDetail),
                selectedStrategyProbeCandidate = controls.selection.selectedStrategyProbeCandidate,
                selectedApproachDetail =
                    controls.selection.selectedApproachDetail?.let(
                        uiStateFactory::toApproachDetailUiModel,
                    ),
                sensitiveSessionDetailsVisible = controls.sessionDetail.sensitiveSessionDetailsVisible,
                archiveActionState = controls.scanLifecycle.archiveActionState,
                scanStartedAt = controls.scanLifecycle.scanStartedAt,
                activeScanPathMode = controls.scanLifecycle.activeScanPathMode,
                completedProbes = controls.scanLifecycle.accumulatedProbes,
                candidateTimeline = controls.scanLifecycle.accumulatedStrategyCandidates,
                dnsBaselineStatus = controls.scanLifecycle.dnsBaselineStatus,
                dpiFailureClass = controls.scanLifecycle.dpiFailureClass,
                hiddenProbeConflictDialog = controls.scanLifecycle.hiddenProbeConflictDialog,
                sensitiveProfileConsentDialog = controls.scanLifecycle.sensitiveProfileConsentDialog,
                queuedManualScanRequest = controls.scanLifecycle.queuedManualScanRequest,
            )
        }
    }

internal data class DiagnosticsUiStates(
    val full: StateFlow<DiagnosticsUiState>,
    val screen: StateFlow<DiagnosticsScreenUiState>,
)

private data class DiagnosticsAssemblyData(
    val live: LiveDataSnapshot,
    val scan: ScanDataSnapshot,
    val config: ConfigSnapshot,
)

internal fun buildCurrentServiceTelemetry(
    status: AppStatus,
    mode: Mode,
    telemetry: ServiceTelemetrySnapshot,
    activeConnectionSession: DiagnosticConnectionSession?,
): DiagnosticTelemetrySample? {
    if (!hasCurrentServiceTelemetry(status, telemetry, activeConnectionSession)) {
        return null
    }

    val createdAt =
        listOfNotNull(
            telemetry.updatedAt.takeIf { it > 0L },
            telemetry.lastFailureAt,
            activeConnectionSession?.updatedAt?.takeIf { it > 0L },
            telemetry.serviceStartedAt,
        ).maxOrNull() ?: 0L
    return DiagnosticTelemetrySample(
        id = "service-state:${activeConnectionSession?.id ?: mode.name.lowercase()}:$createdAt",
        sessionId = null,
        connectionSessionId = activeConnectionSession?.id,
        activeMode = telemetry.mode?.name ?: activeConnectionSession?.serviceMode ?: mode.name,
        connectionState = resolveCurrentConnectionState(status, activeConnectionSession),
        networkType = activeConnectionSession?.networkType ?: UnknownCurrentNetworkType,
        publicIp = activeConnectionSession?.publicIp,
        failureClass = telemetry.runtimeFieldTelemetry.failureClass?.wireValue,
        telemetryNetworkFingerprintHash = telemetry.runtimeFieldTelemetry.telemetryNetworkFingerprintHash,
        winningTcpStrategyFamily = telemetry.runtimeFieldTelemetry.winningTcpStrategyFamily,
        winningQuicStrategyFamily = telemetry.runtimeFieldTelemetry.winningQuicStrategyFamily,
        proxyRttBand = telemetry.runtimeFieldTelemetry.proxyRttBand.wireValue,
        resolverRttBand = telemetry.runtimeFieldTelemetry.resolverRttBand.wireValue,
        proxyRouteRetryCount = telemetry.runtimeFieldTelemetry.proxyRouteRetryCount,
        tunnelRecoveryRetryCount = telemetry.runtimeFieldTelemetry.tunnelRecoveryRetryCount,
        resolverId = telemetry.tunnelTelemetry.resolverId,
        resolverProtocol = telemetry.tunnelTelemetry.resolverProtocol,
        resolverEndpoint = telemetry.tunnelTelemetry.resolverEndpoint,
        resolverLatencyMs = telemetry.tunnelTelemetry.resolverLatencyMs,
        dnsFailuresTotal = telemetry.tunnelTelemetry.dnsFailuresTotal + telemetry.tunnelTelemetry.directDnsFailures,
        resolverFallbackActive = telemetry.tunnelTelemetry.resolverFallbackActive,
        resolverFallbackReason = telemetry.tunnelTelemetry.resolverFallbackReason,
        networkHandoverClass = telemetry.tunnelTelemetry.networkHandoverClass,
        networkHandoverState = telemetry.networkHandoverState,
        proxyTelemetryState = telemetry.proxyTelemetryStatus.state.wireValue,
        proxyTelemetryMessage = telemetry.proxyTelemetryStatus.message,
        relayTelemetryState = telemetry.relayTelemetryStatus.state.wireValue,
        relayTelemetryMessage = telemetry.relayTelemetryStatus.message,
        warpTelemetryState = telemetry.warpTelemetryStatus.state.wireValue,
        warpTelemetryMessage = telemetry.warpTelemetryStatus.message,
        tunnelTelemetryState = telemetry.tunnelTelemetryStatus.state.wireValue,
        tunnelTelemetryMessage = telemetry.tunnelTelemetryStatus.message,
        lastFailureClass = telemetry.proxyTelemetry.lastFailureClass,
        lastFallbackAction = telemetry.proxyTelemetry.lastFallbackAction,
        txPackets = telemetry.tunnelStats.txPackets,
        txBytes = telemetry.tunnelStats.txBytes,
        rxPackets = telemetry.tunnelStats.rxPackets,
        rxBytes = telemetry.tunnelStats.rxBytes,
        initialTransportRace = telemetry.initialTransportRaceSnapshot,
        createdAt = createdAt,
    )
}

internal fun hasCurrentServiceTelemetry(
    status: AppStatus,
    telemetry: ServiceTelemetrySnapshot,
    activeConnectionSession: DiagnosticConnectionSession?,
): Boolean =
    status == AppStatus.Running ||
        activeConnectionSession != null ||
        telemetry.updatedAt > 0L ||
        telemetry.serviceStartedAt != null ||
        telemetry.restartCount > 0 ||
        telemetry.lastFailureAt != null ||
        telemetry.tunnelStats.txPackets > 0L ||
        telemetry.tunnelStats.txBytes > 0L ||
        telemetry.tunnelStats.rxPackets > 0L ||
        telemetry.tunnelStats.rxBytes > 0L

internal fun resolveCurrentConnectionState(
    status: AppStatus,
    activeConnectionSession: DiagnosticConnectionSession?,
): String =
    when (status) {
        AppStatus.Running -> {
            activeConnectionSession?.connectionState ?: AppStatus.Running.name
        }

        AppStatus.Blocked -> {
            AppStatus.Blocked.name
        }

        AppStatus.Reconnecting -> {
            activeConnectionSession?.connectionState ?: AppStatus.Reconnecting.name
        }

        AppStatus.Halted -> {
            if (activeConnectionSession?.connectionState.equals("Failed", ignoreCase = true)) {
                "Failed"
            } else {
                "Stopped"
            }
        }
    }

private const val UnknownCurrentNetworkType = "unknown"
