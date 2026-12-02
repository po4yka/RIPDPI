package com.poyka.ripdpi.activities

import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.runtime.evidence.StrategyPackRuntimeState
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.ConnectionQualitySnapshot
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.platform.permissions.PermissionIssueUiState
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectState
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screens.settings.ControlPlaneHealthSummaryUiModel
import com.poyka.ripdpi.ui.screens.settings.HostPackCatalogUiState
import com.poyka.ripdpi.ui.screens.status.DefaultStatusModeCards
import com.poyka.ripdpi.ui.screens.status.HardKillSwitchUiState
import com.poyka.ripdpi.ui.screens.status.StatusConnectionActuatorUiState
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsUiState
import com.poyka.ripdpi.ui.screens.status.StatusMode
import com.poyka.ripdpi.ui.screens.status.StatusModeCardUiState
import com.poyka.ripdpi.ui.screens.status.StatusModeSummaryFacet
import com.poyka.ripdpi.ui.screens.status.StrategyPassageScene
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Duration
import kotlin.time.Duration.Companion.ZERO

enum class ConnectionState {
    Disconnected,
    Connecting,
    Connected,
    Error,
}

sealed interface MainEffect {
    data class RequestPermission(
        val kind: PermissionKind,
        val payload: Intent? = null,
    ) : MainEffect

    data class OpenAppSettings(
        val intent: Intent,
    ) : MainEffect

    data object ConnectionEstablished : MainEffect

    data class ShowError(
        val message: String,
        val supportCode: String? = null,
        val supportPayload: String? = null,
        val hapticFeedbackEnabled: Boolean = true,
    ) : MainEffect

    data class PrepareDiagnosticsExport(
        val preparation: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportPreparation,
    ) : MainEffect

    data object RelockRequested : MainEffect
}

@Immutable
internal data class MainActivityRuntimeUiState(
    val settingsLoaded: Boolean = false,
)

internal fun MainUiState.toActivityRuntimeUiState(): MainActivityRuntimeUiState =
    MainActivityRuntimeUiState(settingsLoaded = settingsLoaded)

@Stable
data class MainUiState(
    val settingsLoaded: Boolean = false,
    val appStatus: AppStatus = AppStatus.Halted,
    val activeMode: Mode = Mode.VPN,
    val configuredMode: Mode = Mode.VPN,
    val proxyIp: String = "127.0.0.1",
    val proxyPort: String = "1080",
    val theme: String = "system",
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val connectionActuator: StatusConnectionActuatorUiState = StatusConnectionActuatorUiState(),
    val connectionDuration: Duration = ZERO,
    val dataTransferred: Long = 0L,
    val errorMessage: String? = null,
    val permissionSummary: PermissionSummaryUiState = PermissionSummaryUiState(),
    val hardKillSwitch: HardKillSwitchUiState = HardKillSwitchUiState(),
    val approachSummary: StatusApproachSummaryUiState? = null,
    val homeDiagnostics: StatusDiagnosticsUiState = StatusDiagnosticsUiState(),
    val appliedConfiguration: StatusAppliedConfigurationUiState = StatusAppliedConfigurationUiState(),
    val modeCards: ImmutableList<StatusModeCardUiState> = DefaultStatusModeCards,
    val controlPlaneHealthSummary: ControlPlaneHealthSummaryUiModel? = null,
    val connectionQuality: ConnectionQualitySnapshot? = null,
    val connectionQualitySource: com.poyka.ripdpi.service.telemetry.snapshot.RuntimeMeasurementSource? = null,
    val networkCondition: com.poyka.ripdpi.service.platform.network.NetworkCondition =
        com.poyka.ripdpi.service.platform.network.NetworkCondition.Normal,
    /**
     * Live embedded-Xray provider engine snapshot, surfaced DISTINCTLY from the
     * tunnel data plane on Home (see [com.poyka.ripdpi.ui.screens.status.StatusXrayProviderBanner]).
     * Null on the native provider path or when no Xray session is active.
     */
    val xrayProviderSnapshot: com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot? = null,
    val connectedServer: com.poyka.ripdpi.ui.screens.status.StatusConnectedServer? = null,
) {
    val localBypassCard: StatusModeCardUiState
        get() =
            modeCards.firstOrNull { it.mode == StatusMode.LocalDpiBypass } ?: StatusModeCardUiState(
                mode = StatusMode.LocalDpiBypass,
            )

    val vpnCard: StatusModeCardUiState
        get() =
            modeCards.firstOrNull { it.mode == StatusMode.RemoteVpn } ?: StatusModeCardUiState(
                mode = StatusMode.RemoteVpn,
            )

    val diagnosticCard: StatusModeCardUiState
        get() =
            modeCards.firstOrNull { it.mode == StatusMode.Diagnostic } ?: StatusModeCardUiState(
                mode = StatusMode.Diagnostic,
            )

    val isConnected: Boolean
        get() = connectionState == ConnectionState.Connected
}

@Immutable
data class StatusApproachSummaryUiState(
    val title: String,
    val verification: String,
    val successRate: String,
    val supportingText: String,
    val facets: ImmutableList<StatusModeSummaryFacet> = persistentListOf(),
    val passage: StrategyPassageScene? = null,
)

internal data class ConnectionRuntimeState(
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val errorMessage: String? = null,
    val connectingStartedAtMs: Long? = null,
    val connectionStartedAtMs: Long? = null,
    val baselineTransferredBytes: Long = 0L,
    val dataTransferred: Long = 0L,
    val connectionDuration: Duration = ZERO,
)

internal data class PermissionRuntimeState(
    val snapshot: com.poyka.ripdpi.platform.permissions.PermissionSnapshot =
        com.poyka.ripdpi.platform.permissions
            .PermissionSnapshot(),
    val issue: PermissionIssueUiState? = null,
)

internal data class MainUiInputs(
    val settings: AppSettings,
    val statusAndMode: Pair<AppStatus, Mode>,
    val runtime: ConnectionRuntimeState,
    val telemetry: ServiceTelemetrySnapshot,
    val permissions: PermissionRuntimeState,
    val hardKillSwitch: AndroidHardKillSwitchSnapshot,
    val approachStats: List<com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary>,
    val hostPackCatalog: HostPackCatalogUiState,
    val strategyPackRuntimeState: StrategyPackRuntimeState,
    val pathValidation: NetworkPathValidationEvidence?,
    val applications: Map<Mode, com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication> = emptyMap(),
    val pendingConfigurations: Map<Mode, com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationPendingStatus> =
        emptyMap(),
    val reconnectState: RunningReconnectState = RunningReconnectState.Idle,
    val reconnectSettingsIdentity: ReconnectSettingsIdentity = ReconnectSettingsIdentity(),
    val activeExit: com.poyka.ripdpi.ui.screens.connection.ActiveExit? = null,
    val serverNames: Map<String, String> = emptyMap(),
)

internal data class MainUiInputsBase(
    val settings: AppSettings,
    val statusAndMode: Pair<AppStatus, Mode>,
    val runtime: ConnectionRuntimeState,
    val telemetry: ServiceTelemetrySnapshot,
    val permissions: PermissionRuntimeState,
    val approachStats: List<com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary>,
    val pathValidation: NetworkPathValidationEvidence? = null,
    val reconnectSettingsIdentity: ReconnectSettingsIdentity = ReconnectSettingsIdentity(),
)

internal fun calculateTransferredBytes(
    totalBytes: Long,
    baselineBytes: Long,
): Long = (totalBytes - baselineBytes).coerceAtLeast(0L)

internal fun shouldPollConnectionMetrics(connectionState: ConnectionState): Boolean =
    connectionState == ConnectionState.Connected

@Immutable
data class MainStartupState(
    val readiness: com.poyka.ripdpi.startup.AppStartupReadinessState =
        com.poyka.ripdpi.startup.AppStartupReadinessState.Pending,
    val theme: String = "system",
    val hapticFeedbackDisabled: Boolean = false,
    val dynamicColor: Boolean = false,
    val startDestination: Route = Route.Status,
) {
    val isReady: Boolean
        get() = readiness == com.poyka.ripdpi.startup.AppStartupReadinessState.Ready
}

internal fun resolveStartupDestination(settings: AppSettings): Route =
    when {
        !settings.onboardingComplete -> Route.Onboarding
        settings.biometricEnabled -> Route.BiometricPrompt
        else -> Route.Status
    }

@Immutable
data class StatusAppliedConfigurationUiState(
    val visible: Boolean = false,
    val status: String = "",
    val confirmedSummary: String? = null,
    val previous: Boolean = false,
    val pending: Boolean = false,
    val reconnecting: Boolean = false,
    val message: String? = null,
    val confirmation: RunningReconnectRequest.ConfirmedRuntime? = null,
    val reconnectSettingsIdentity: ReconnectSettingsIdentity = ReconnectSettingsIdentity(),
    val reconnectComparison: StatusReconnectComparisonUiState? = null,
)
