package com.poyka.ripdpi.ui.screens.status

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.permissions.PermissionAction
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionResult
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.startup.AppStartupReadinessState
import com.poyka.ripdpi.subscription.SubscriptionExpirySummaryUiState
import com.poyka.ripdpi.subscription.subscriptionExpiryUiState
import com.poyka.ripdpi.ui.components.foundation.bufferForUiLifecycle
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsUiState
import com.poyka.ripdpi.ui.feature.home.ConnectionRuntimeState
import com.poyka.ripdpi.ui.feature.home.ConnectionState
import com.poyka.ripdpi.ui.feature.home.MainActivityRuntimeUiState
import com.poyka.ripdpi.ui.feature.home.MainEffect
import com.poyka.ripdpi.ui.feature.home.MainStartupState
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.feature.home.PermissionRuntimeState
import com.poyka.ripdpi.ui.feature.home.StatusModeCardUiState
import com.poyka.ripdpi.ui.feature.home.toActivityRuntimeUiState
import com.poyka.ripdpi.ui.feature.settings.StrategyConfigApplyResult
import com.poyka.ripdpi.ui.screens.status.connect.ConnectionRuntimeStateReducer
import com.poyka.ripdpi.ui.screens.status.connect.MainConnectionActions
import com.poyka.ripdpi.ui.screens.status.connect.MainStrategyConfigApplyActions
import com.poyka.ripdpi.ui.screens.status.diagnostics.StatusDiagnosticsStateOwner
import com.poyka.ripdpi.ui.screens.status.lifecycle.ActiveTransportProvider
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainLifecycleStateOwner
import com.poyka.ripdpi.ui.screens.status.permissions.MainPermissionActions
import com.poyka.ripdpi.ui.screens.status.state.MainPrimaryConnectionAction
import com.poyka.ripdpi.ui.screens.status.state.MainUiStateOwner
import com.poyka.ripdpi.ui.screens.status.state.resolvePrimaryConnectionAction
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Optional
import java.util.UUID
import javax.inject.Inject

private const val StatusModesExpandedKey = "home.modesExpanded"

/**
 * Whether home shows its mode cards.
 *
 * Kept in saved state rather than in the composable so navigating away and back
 * — or a process death — does not silently re-collapse a section the user
 * deliberately opened.
 */
class StatusModesDisclosure internal constructor(
    private val savedStateHandle: SavedStateHandle,
) {
    val expanded: StateFlow<Boolean> = savedStateHandle.getStateFlow(StatusModesExpandedKey, false)

    fun onExpandedChange(expanded: Boolean) {
        savedStateHandle[StatusModesExpandedKey] = expanded
    }
}

@HiltViewModel
class MainViewModel
    @Inject
    constructor(
        private val appSettingsRepository: AppSettingsRepository,
        private val mainServiceDependencies: MainServiceDependencies,
        private val mainPermissionDependencies: MainPermissionDependencies,
        private val mainDiagnosticsDependencies: MainDiagnosticsDependencies,
        private val mainControlPlaneDependencies: MainControlPlaneDependencies,
        private val mainLifecycleDependencies: MainLifecycleDependencies,
        private val stringResolver: StringResolver,
        private val activeTransportProvider: Optional<ActiveTransportProvider>,
        private val pcapCaptureRuntimeController: PcapCaptureRuntimeController?,
        private val savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        val navigationSessionKey: String = UUID.randomUUID().toString()
        val statusModesDisclosure = StatusModesDisclosure(savedStateHandle)

        private val initialized = MutableStateFlow(false)
        private val runtimeState = MutableStateFlow(ConnectionRuntimeState())
        private val permissionState = MutableStateFlow(PermissionRuntimeState())
        private val _effects =
            MutableSharedFlow<MainEffect>(
                extraBufferCapacity = 1,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        val effects = _effects.bufferForUiLifecycle(viewModelScope)

        private val strategyConfigActions =
            MainStrategyConfigApplyActions(
                scope = viewModelScope,
                appSettingsRepository = appSettingsRepository,
                currentSettings = { settingsState.value },
                serviceStateStore = mainServiceDependencies.serviceStateStore,
                reconnectCoordinator = mainServiceDependencies.reconnectCoordinator,
                onReconnectFailure = { result ->
                    _effects.tryEmit(MainEffect.ShowError(result.reason.message(stringResolver)))
                },
                onUnsupportedVpnDns = {
                    _effects.tryEmit(
                        MainEffect.ShowError(stringResolver.getString(R.string.dns_custom_doq_unavailable)),
                    )
                },
            )

        private val settingsState = MutableStateFlow(com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue)
        private val canonicalSettings =
            flow {
                // Successful recovery is terminal; no settings can be cached before that boundary.
                mainLifecycleDependencies.appStartupReadiness.readiness.first {
                    it == AppStartupReadinessState.Ready
                }
                emitAll(appSettingsRepository.settings)
            }.onEach { settingsState.value = it }
                .shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)

        private val mutations =
            MainMutationRunner(
                scope = viewModelScope,
                effects = _effects,
                currentUiState = { uiState.value },
                clock = mainControlPlaneDependencies.clock,
            )
        private val lifecycleOwner =
            MainLifecycleStateOwner(
                scope = viewModelScope,
                settings = canonicalSettings,
                settingsState = settingsState,
                permissionState = permissionState,
                dependencies = mainLifecycleDependencies,
                effects = _effects,
            )
        val pendingCrashReport = lifecycleOwner.pendingCrashReport
        val crashReports = lifecycleOwner.crashReports
        val appLock = lifecycleOwner.appLock

        private val connectionActions: MainConnectionActions by lazy {
            MainConnectionActions(
                mutations = mutations,
                serviceController = mainServiceDependencies.serviceController,
                serviceStateStore = mainServiceDependencies.serviceStateStore,
                trafficStatsReader = mainServiceDependencies.trafficStatsReader,
                stringResolver = stringResolver,
                currentSettings = { settingsState.value },
                runtimeState = ConnectionRuntimeStateReducer(runtimeState),
                refreshPermissionSnapshot = { permissionActions.refreshPermissionSnapshot() },
                hasExternalProvider = { mode -> mainServiceDependencies.externalProviders.current(mode) != null },
                onLocalNetworkRequired = { mode, verified ->
                    val action =
                        when {
                            mode == Mode.Proxy -> PermissionAction.StartProxyMode
                            verified -> PermissionAction.StartVerifiedVpn
                            else -> PermissionAction.StartVpnMode
                        }
                    permissionActions.localNetwork.onRequired(action)
                },
            )
        }

        private val permissionActions: MainPermissionActions by lazy {
            MainPermissionActions(
                mutations = mutations,
                permissionCoordinator = mainPermissionDependencies.permissionCoordinator,
                permissionStatusProvider = mainPermissionDependencies.permissionStatusProvider,
                permissionPlatformBridge = mainPermissionDependencies.permissionPlatformBridge,
                stringResolver = stringResolver,
                permissionState = permissionState,
                onStartMode = { mode -> connectionActions.startMode(mode) },
                onStartVerifiedVpn = {
                    homeDiagnostics.continueVerifiedVpnStart {
                        connectionActions.startMode(
                            Mode.VPN,
                            verified = true,
                        )
                    }
                },
                onShowPermissionIssue = { issue ->
                    permissionState.update { it.copy(issue = issue) }
                    connectionActions.showPermissionIssue(issue)
                },
                onDismissError = { connectionActions.dismissError() },
            )
        }

        private val homeDiagnostics: StatusDiagnosticsStateOwner by lazy {
            StatusDiagnosticsStateOwner(
                scope = viewModelScope,
                settingsState = settingsState,
                serviceStateStore = mainServiceDependencies.serviceStateStore,
                connectionRuntimeState = runtimeState,
                permissionState = permissionState,
                mutations = mutations,
                diagnosticsDependencies = mainDiagnosticsDependencies,
                stringResolver = stringResolver,
                requestVpnStart = {
                    permissionActions.resolvePermissionAction(PermissionAction.StartVerifiedVpn)
                },
                pcapCaptureRuntimeController = pcapCaptureRuntimeController,
            )
        }

        val startupState: StateFlow<MainStartupState> = lifecycleOwner.startupState
        val homeDiagnosticsUiState: StateFlow<StatusDiagnosticsUiState> = homeDiagnostics.uiState
        val homeDiagnosticCard: StateFlow<StatusModeCardUiState> = homeDiagnostics.diagnosticCard
        val subscriptionExpiryUiState: StateFlow<SubscriptionExpirySummaryUiState> =
            combine(
                mainControlPlaneDependencies.proxyGroupRepository.groups(),
                mainControlPlaneDependencies.subscriptionExpiryClock.ticks(),
            ) { groups, nowMillis ->
                subscriptionExpiryUiState(groups, nowMillis)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = SubscriptionExpirySummaryUiState(),
            )

        /** Privacy-safe details for the active Simple transport, or `null` when unavailable. */
        val activeTransportDescriptor =
            (
                activeTransportProvider.orElse(null)?.activeTransport
                    ?: flowOf(null)
            ).stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = null,
            )
        private val uiStateOwner =
            MainUiStateOwner(
                scope = viewModelScope,
                settings = canonicalSettings,
                initialized = initialized,
                serviceDependencies = mainServiceDependencies,
                diagnosticsDependencies = mainDiagnosticsDependencies,
                controlPlaneDependencies = mainControlPlaneDependencies,
                runtimeState = runtimeState,
                permissionState = permissionState,
                stringResolver = stringResolver,
                buildApproachSummary = connectionActions::buildApproachSummary,
            )
        val uiState: StateFlow<MainUiState> = uiStateOwner.uiState

        // Keep action snapshots current while the shell observes only permission changes.
        val permissionSummary: Flow<PermissionSummaryUiState> =
            uiState.map { it.permissionSummary }.distinctUntilChanged()

        internal val activityRuntimeState: Flow<MainActivityRuntimeUiState> =
            uiState.map { it.toActivityRuntimeUiState() }.distinctUntilChanged()

        internal val onLocaleChanged: (String) -> Unit = { localeTags ->
            uiStateOwner.onLocaleChanged(localeTags)
            homeDiagnostics.onLocaleChanged(localeTags)
        }

        fun initialize() {
            if (startupState.value.readiness != AppStartupReadinessState.Ready || initialized.value) {
                return
            }
            permissionActions.refreshPermissionSnapshot()
            viewModelScope.launch {
                mainServiceDependencies.hardKillSwitchStateStore.snapshot.collect {
                    permissionActions.refreshPermissionSnapshot()
                }
            }
            connectionActions.initialize()
            homeDiagnostics.initialize()
            viewModelScope.launch {
                mainControlPlaneDependencies.hostPackCatalogUiStateCoordinator.ensureLoaded()
            }
            lifecycleOwner.initialize()
            initialized.value = true
        }

        val retryStartupRecovery: () -> Unit = lifecycleOwner::retryStartupRecovery

        val onStartRequested: () -> Unit = {
            val state = uiState.value
            if (resolvePrimaryConnectionAction(state.connectionState, state.appStatus) ==
                MainPrimaryConnectionAction.START_CONFIGURED_MODE
            ) {
                onPrimaryConnectionAction()
            }
        }

        fun onPrimaryConnectionAction() {
            when (
                resolvePrimaryConnectionAction(
                    connectionState = uiState.value.connectionState,
                    appStatus = uiState.value.appStatus,
                )
            ) {
                MainPrimaryConnectionAction.NONE -> {
                    return
                }

                MainPrimaryConnectionAction.START_CONFIGURED_MODE -> {
                    permissionActions.resolvePermissionAction(PermissionAction.StartConfiguredMode)
                }

                MainPrimaryConnectionAction.STOP -> {
                    connectionActions.stop()
                }
            }
        }

        val onReconnectSavedConfiguration:
            (com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest.ConfirmedRuntime) -> Unit = {
                strategyConfigActions.applySavedStrategyConfig(it)
            }

        val onCancelConfigurationReconnect: () -> Unit = strategyConfigActions::cancelReconnect

        fun onStopRequested() {
            permissionActions.localNetwork.cancelDeferredAction()
            onVpnPermissionDismissed()
            // A freshly accepted start can still report Halted while its startup coroutine is
            // suspended. Forward Stop for that optimistic Connecting state as well. The service
            // owns the authoritative Android-lockdown check because its cached UI snapshot can be stale.
            val status = mainServiceDependencies.serviceStateStore.status.value.first
            if (status != AppStatus.Halted || uiState.value.connectionState == ConnectionState.Connecting) {
                connectionActions.stop()
            }
        }

        fun onToggleVpn(enabled: Boolean) {
            if (enabled) {
                permissionActions.resolvePermissionAction(PermissionAction.StartVpnMode)
            } else if (uiState.value.appStatus == AppStatus.Running && uiState.value.activeMode == Mode.VPN) {
                connectionActions.stop()
            }
        }

        fun onVpnPermissionContinueRequested() = permissionActions.onVpnPermissionContinueRequested()

        internal val vpnExplanationVisible
            get() = permissionActions.vpnExplanationVisible

        fun onVpnPermissionDismissed() {
            permissionActions.onVpnPermissionDismissed()
            homeDiagnostics.cancelPendingVerifiedVpnStart()
        }

        fun onOpenVpnPermissionRequested() = permissionActions.onOpenVpnPermissionRequested()

        fun onRepairPermissionRequested(
            kind: PermissionKind,
            resumeLocalNetworkAction: Boolean = false,
        ) = permissionActions.onRepairPermissionRequested(kind, resumeLocalNetworkAction)

        fun onPermissionResult(
            kind: PermissionKind,
            result: PermissionResult,
        ) = permissionActions.onPermissionResult(kind, result)

        fun onForeground() {
            if (startupState.value.readiness != AppStartupReadinessState.Ready) return
            mainServiceDependencies.serviceController.refreshHardKillSwitchState()
            permissionActions.onForeground()
        }

        fun dismissError() = connectionActions.dismissError()

        fun onDismissBatteryBanner() {
            mainLifecycleDependencies.settingsDismissCoordinator.dismissBatteryBanner(viewModelScope)
        }

        fun onDismissBackgroundGuidance() {
            mainLifecycleDependencies.settingsDismissCoordinator.dismissBackgroundGuidance(viewModelScope)
        }

        fun onRunHomeFullAnalysis() = homeDiagnostics.actions.runFullAnalysis()

        fun onCancelHomeAnalysis() = homeDiagnostics.actions.cancelAnalysis()

        fun onRunHomeQuickAnalysis() = homeDiagnostics.actions.runQuickAnalysis()

        fun onStartVerifiedVpn() = homeDiagnostics.actions.startVerifiedVpn()

        fun onToggleHomePcapRecording() = homeDiagnostics.actions.togglePcapRecording()

        internal val reportSupportError: (String, String, String?) -> Unit = { message, supportCode, supportPayload ->
            mutations.trySend(
                MainEffect.ShowError(
                    message = message,
                    supportCode = supportCode,
                    supportPayload = supportPayload,
                ),
            )
        }

        fun applySavedStrategyConfig(): StrategyConfigApplyResult =
            strategyConfigActions.applySavedStrategyConfig(
                com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest.CurrentSaved(
                    mainServiceDependencies.serviceStateStore.status.value.second,
                ),
            )

        val onShareHomeAnalysis: () -> Unit = {
            homeDiagnostics.actions.exports.share()
        }

        val onSaveHomeAnalysis: () -> Unit = {
            homeDiagnostics.actions.exports.save()
        }

        val dismissHomeAnalysisSheet: () -> Unit = {
            homeDiagnostics.actions.dismissAnalysisSheet()
        }

        val dismissHomeVerificationSheet: () -> Unit = {
            homeDiagnostics.actions.dismissVerificationSheet()
        }
    }
