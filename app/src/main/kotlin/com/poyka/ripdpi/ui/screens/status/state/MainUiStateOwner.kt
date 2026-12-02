package com.poyka.ripdpi.ui.screens.status.state

import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationPendingStatus
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.feature.home.ConnectionRuntimeState
import com.poyka.ripdpi.ui.feature.home.MainUiInputs
import com.poyka.ripdpi.ui.feature.home.MainUiInputsBase
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.feature.home.PermissionRuntimeState
import com.poyka.ripdpi.ui.feature.home.StatusApproachSummaryUiState
import com.poyka.ripdpi.ui.feature.home.applied.ReconnectSettingsIdentity
import com.poyka.ripdpi.ui.screens.status.MainControlPlaneDependencies
import com.poyka.ripdpi.ui.screens.status.MainDiagnosticsDependencies
import com.poyka.ripdpi.ui.screens.status.MainServiceDependencies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

@Suppress("LongParameterList")
internal class MainUiStateOwner(
    scope: CoroutineScope,
    settings: Flow<AppSettings>,
    initialized: StateFlow<Boolean>,
    serviceDependencies: MainServiceDependencies,
    diagnosticsDependencies: MainDiagnosticsDependencies,
    controlPlaneDependencies: MainControlPlaneDependencies,
    runtimeState: MutableStateFlow<ConnectionRuntimeState>,
    permissionState: MutableStateFlow<PermissionRuntimeState>,
    stringResolver: StringResolver,
    buildApproachSummary: suspend (AppSettings, Mode, List<BypassApproachSummary>) -> StatusApproachSummaryUiState?,
) {
    private val localeState = MutableStateFlow("")
    private val settingsSnapshots = settings.map { it to ReconnectSettingsIdentity() }

    val uiState: StateFlow<MainUiState> =
        combine(
            settingsSnapshots,
            serviceDependencies.serviceStateStore.status,
            runtimeState,
            permissionState,
            diagnosticsDependencies.diagnosticsTimelineSource.approachStats,
        ) { settingsSnapshot, statusAndMode, runtime, permissions, approachStats ->
            val (settings, settingsIdentity) = settingsSnapshot
            MainUiInputsBase(
                settings = settings,
                reconnectSettingsIdentity = settingsIdentity,
                statusAndMode = statusAndMode,
                runtime = runtime,
                telemetry = serviceDependencies.serviceStateStore.telemetry.value,
                permissions = permissions,
                approachStats = approachStats,
            )
        }.combine(
            diagnosticsDependencies.networkPathValidationSource.evidence,
        ) { base, pathValidation ->
            base.copy(pathValidation = pathValidation)
        }.combine(
            serviceDependencies.hardKillSwitchStateStore.snapshot,
        ) { base, hardKillSwitch ->
            base to hardKillSwitch
        }.combine(
            controlPlaneDependencies.hostPackCatalogUiStateStore.state,
        ) { (base, hardKillSwitch), hostPackCatalog ->
            Triple(base, hardKillSwitch, hostPackCatalog)
        }.combine(
            serviceDependencies.serviceStateStore.telemetry,
        ) { (base, hardKillSwitch, hostPackCatalog), telemetry ->
            Triple(base.copy(telemetry = telemetry), hardKillSwitch, hostPackCatalog)
        }.combine(
            controlPlaneDependencies.strategyPackStateStore.state,
        ) { (base, hardKillSwitch, hostPackCatalog), strategyPackRuntimeState ->
            MainUiInputs(
                settings = base.settings,
                reconnectSettingsIdentity = base.reconnectSettingsIdentity,
                statusAndMode = base.statusAndMode,
                runtime = base.runtime,
                telemetry = base.telemetry,
                permissions = base.permissions,
                hardKillSwitch = hardKillSwitch,
                approachStats = base.approachStats,
                hostPackCatalog = hostPackCatalog,
                strategyPackRuntimeState = strategyPackRuntimeState,
                pathValidation = base.pathValidation,
            )
        }.combine(serviceDependencies.appliedConfigurationSource.applications) { inputs, applications ->
            inputs.copy(applications = applications)
        }.combine(serviceDependencies.appliedConfigurationSource.pendingChanges) { inputs, pending ->
            inputs.copy(pendingConfigurations = pending)
        }.combine(serviceDependencies.reconnectCoordinator.reconnectState) { inputs, reconnect ->
            inputs.copy(reconnectState = reconnect)
        }.combine(serviceDependencies.externalProviders.activeExit) { inputs, exit ->
            inputs.copy(activeExit = exit)
        }.combine(serviceDependencies.externalProviders.serverNames) { inputs, names ->
            inputs.copy(serverNames = names)
        }.combine(localeState) { inputs, _ ->
            val settings = inputs.settings
            val (status, activeMode) = inputs.statusAndMode
            val configuredMode = Mode.fromString(settings.ripdpiMode.ifEmpty { "vpn" })
            buildMainUiState(
                inputs = inputs,
                // The runtime clock ticks while connected, so the warning also ends without new telemetry.
                recentWarningStages = serviceDependencies.recentWarningTracker.recentStages(),
                stringResolver = stringResolver,
                approachSummary =
                    buildApproachSummary(
                        settings,
                        if (status == AppStatus.Running) activeMode else configuredMode,
                        inputs.approachStats,
                    )?.let { summary ->
                        // Saved edits wait for a reconnect, so the running session does not follow that chain yet.
                        val savedAhead =
                            status == AppStatus.Running &&
                                inputs.pendingConfigurations[activeMode] ==
                                RuntimeConfigurationPendingStatus.SavedChangesPending
                        if (savedAhead) summary.copy(passage = null) else summary
                    },
            )
        }.onStart { initialized.first { it } }
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = MainUiState(),
            )

    fun onLocaleChanged(localeTags: String) {
        // Locale changes refresh presentation even when runtime inputs are unchanged.
        localeState.value = localeTags
    }
}
