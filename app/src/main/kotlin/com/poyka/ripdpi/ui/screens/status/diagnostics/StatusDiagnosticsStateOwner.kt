package com.poyka.ripdpi.ui.screens.status.diagnostics

import com.poyka.ripdpi.R
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsUiState
import com.poyka.ripdpi.ui.feature.home.ConnectionRuntimeState
import com.poyka.ripdpi.ui.feature.home.MainEffect
import com.poyka.ripdpi.ui.feature.home.PermissionRuntimeState
import com.poyka.ripdpi.ui.feature.home.StatusModeCardUiState
import com.poyka.ripdpi.ui.feature.home.buildDiagnosticCard
import com.poyka.ripdpi.ui.feature.home.hasUnsupportedVpnDoq
import com.poyka.ripdpi.ui.screens.status.MainDiagnosticsDependencies
import com.poyka.ripdpi.ui.screens.status.MainMutationRunner
import com.poyka.ripdpi.ui.screens.status.state.resolveEffectiveConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

@Suppress("LongParameterList")
internal class StatusDiagnosticsStateOwner(
    scope: CoroutineScope,
    settingsState: StateFlow<AppSettings>,
    serviceStateStore: com.poyka.ripdpi.data.ServiceStateStore,
    connectionRuntimeState: MutableStateFlow<ConnectionRuntimeState>,
    permissionState: MutableStateFlow<PermissionRuntimeState>,
    private val mutations: MainMutationRunner,
    private val diagnosticsDependencies: MainDiagnosticsDependencies,
    private val stringResolver: StringResolver,
    requestVpnStart: () -> Unit,
    pcapCaptureRuntimeController: PcapCaptureRuntimeController? = null,
) {
    val runtimeState: MutableStateFlow<HomeDiagnosticsRuntimeState> =
        MutableStateFlow(HomeDiagnosticsRuntimeState())

    private val localeState = MutableStateFlow("")

    val uiState: StateFlow<StatusDiagnosticsUiState> =
        combine(
            settingsState,
            serviceStateStore.status,
            connectionRuntimeState,
            runtimeState,
            localeState,
        ) { settings, statusAndMode, connectionRuntime, homeDiagnosticsRuntime, _ ->
            buildHomeDiagnosticsUiState(
                settings = settings,
                appStatus = statusAndMode.first,
                connectionState =
                    resolveEffectiveConnectionState(
                        appStatus = statusAndMode.first,
                        runtimeConnectionState = connectionRuntime.connectionState,
                    ),
                runtime = homeDiagnosticsRuntime,
                stringResolver = stringResolver,
            )
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = StatusDiagnosticsUiState(),
        )

    val diagnosticCard: StateFlow<StatusModeCardUiState> =
        uiState
            .map { homeDiagnostics ->
                buildDiagnosticCard(
                    homeDiagnostics = homeDiagnostics,
                    stringResolver = stringResolver,
                )
            }.stateIn(
                scope = scope,
                started = SharingStarted.Eagerly,
                initialValue =
                    buildDiagnosticCard(
                        homeDiagnostics = StatusDiagnosticsUiState(),
                        stringResolver = stringResolver,
                    ),
            )

    val actions: MainHomeDiagnosticsActions =
        MainHomeDiagnosticsActions(
            mutations = mutations,
            diagnosticsTimelineSource = diagnosticsDependencies.diagnosticsTimelineSource,
            diagnosticsScanController = diagnosticsDependencies.diagnosticsScanController,
            diagnosticsHomeWorkflowService = diagnosticsDependencies.homeDiagnosticsServices.workflowService,
            diagnosticsHomeCompositeRunService = diagnosticsDependencies.homeDiagnosticsServices.compositeRunService,
            serviceStateStore = serviceStateStore,
            latestDirectModeOutcomeStore = diagnosticsDependencies.latestDirectModeOutcomeStore,
            runtimeState = connectionRuntimeState,
            permissionState = permissionState,
            homeDiagnosticsState = this.runtimeState,
            stringResolver = stringResolver,
            requestVpnStart = requestVpnStart,
            commandModeEnabled = { settingsState.value.enableCmdSettings },
            vpnStartBlockedByDns = { hasUnsupportedVpnDoq(settingsState.value) },
            pcapCaptureRuntimeController = pcapCaptureRuntimeController,
        )

    fun continueVerifiedVpnStart(startVpn: () -> Unit) {
        mutations.launch {
            val latestOutcome = runtimeState.value.latestCompositeOutcome
            if (!runtimeState.value.waitingForVerifiedVpnStart) {
                actions.startVerifiedVpn()
                return@launch
            }
            val fingerprint = diagnosticsDependencies.homeDiagnosticsServices.workflowService.currentFingerprintHash()
            val current = runtimeState.value
            if (!current.waitingForVerifiedVpnStart) return@launch
            if (latestOutcome?.matchesKnownNetwork(fingerprint) != true ||
                current.latestCompositeOutcome != latestOutcome
            ) {
                cancelPendingVerifiedVpnStart()
                mutations.emit(MainEffect.ShowError(stringResolver.getString(R.string.status_diagnostics_run_again)))
                return@launch
            }
            startVpn()
        }
    }

    fun cancelPendingVerifiedVpnStart() {
        runtimeState.update { current ->
            if (current.waitingForVerifiedVpnStart) {
                current.copy(waitingForVerifiedVpnStart = false, verificationProgress = null)
            } else {
                current
            }
        }
    }

    fun onLocaleChanged(localeTags: String) {
        localeState.value = localeTags
    }

    fun initialize() {
        actions.initialize(diagnosticsDependencies.networkHandoverMonitor)
    }
}
