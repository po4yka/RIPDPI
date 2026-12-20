package com.poyka.ripdpi.ui.previews

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.platform.permissions.PermissionItemUiState
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsScanUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsShareUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsUiState
import com.poyka.ripdpi.ui.feature.home.ConnectionState
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorStatus
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorUiState
import com.poyka.ripdpi.ui.feature.home.StatusMode
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingInfoPageCount
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingUiState
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.TrafficPolicyUiState
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import com.poyka.ripdpi.ui.screens.diagnostics.DiagnosticsScreen
import com.poyka.ripdpi.ui.screens.diagnostics.state.toScreenUiState
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tuner.StrategyTunerTopBarAction
import com.poyka.ripdpi.ui.screens.onboarding.OnboardingScreen
import com.poyka.ripdpi.ui.screens.onboarding.OnboardingScreenActions
import com.poyka.ripdpi.ui.screens.settings.preferences.SettingsScreen
import com.poyka.ripdpi.ui.screens.settings.preferences.SettingsScreenActions
import com.poyka.ripdpi.ui.screens.status.StatusScreen
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

@Preview(name = "Home Expanded", showBackground = true, widthDp = 1040, heightDp = 920)
@Composable
private fun HomeExpandedPreview() {
    RipDpiHomeExpandedPreviewScene()
}

@Composable
internal fun RipDpiHomeExpandedPreviewScene(
    connectionActuator: StatusConnectionActuatorUiState =
        statusPreviewActuatorState(StatusConnectionActuatorStatus.Locked),
) {
    RipDpiTheme(themePreference = "light") {
        StatusScreen(
            uiState =
                MainUiState(
                    appStatus = AppStatus.Running,
                    activeMode = Mode.VPN,
                    configuredMode = Mode.VPN,
                    connectionState = ConnectionState.Connected,
                    connectionActuator = connectionActuator,
                    dataTransferred = 54_321_987L,
                    modeCards = statusPreviewModeCards(activeMode = StatusMode.RemoteVpn),
                ),
            onToggleConnection = {},
            onOpenDiagnostics = {},
            onOpenHistory = {},
            onRepairPermission = {},
            onOpenVpnPermissionDialog = {},
        )
    }
}

@Composable
internal fun RipDpiHomeCompactPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        StatusScreen(
            uiState =
                MainUiState(
                    appStatus = AppStatus.Running,
                    activeMode = Mode.VPN,
                    configuredMode = Mode.VPN,
                    connectionState = ConnectionState.Connected,
                    connectionActuator = statusPreviewActuatorState(StatusConnectionActuatorStatus.Locked),
                    dataTransferred = 54_321_987L,
                    modeCards = statusPreviewModeCards(activeMode = StatusMode.RemoteVpn),
                ),
            onToggleConnection = {},
            onOpenDiagnostics = {},
            onOpenHistory = {},
            onRepairPermission = {},
            onOpenVpnPermissionDialog = {},
        )
    }
}

@Composable
internal fun RipDpiHomeDarkPreviewScene() {
    RipDpiTheme(themePreference = "dark") {
        StatusScreen(
            uiState =
                MainUiState(
                    appStatus = AppStatus.Running,
                    activeMode = Mode.VPN,
                    configuredMode = Mode.VPN,
                    connectionState = ConnectionState.Connected,
                    connectionActuator = statusPreviewActuatorState(StatusConnectionActuatorStatus.Locked),
                    dataTransferred = 54_321_987L,
                    modeCards = statusPreviewModeCards(activeMode = StatusMode.RemoteVpn),
                ),
            onToggleConnection = {},
            onOpenDiagnostics = {},
            onOpenHistory = {},
            onRepairPermission = {},
            onOpenVpnPermissionDialog = {},
        )
    }
}

@Composable
internal fun RipDpiHomeConnectingPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        StatusScreen(
            uiState =
                MainUiState(
                    appStatus = AppStatus.Running,
                    activeMode = Mode.VPN,
                    configuredMode = Mode.VPN,
                    connectionState = ConnectionState.Connecting,
                    connectionActuator = statusPreviewActuatorState(StatusConnectionActuatorStatus.Engaging),
                    modeCards = statusPreviewModeCards(loadingMode = StatusMode.RemoteVpn),
                ),
            onToggleConnection = {},
            onOpenDiagnostics = {},
            onOpenHistory = {},
            onRepairPermission = {},
            onOpenVpnPermissionDialog = {},
        )
    }
}

@Preview(name = "Settings Medium", showBackground = true, widthDp = 720, heightDp = 1100)
@Composable
private fun SettingsMediumPreview() {
    RipDpiSettingsMediumPreviewScene()
}

@Composable
internal fun RipDpiSettingsMediumPreviewScene(themePreference: String = "light") {
    RipDpiTheme(themePreference = themePreference) {
        SettingsScreen(
            uiState =
                SettingsUiState(
                    appTheme = "system",
                    dns = DnsUiState(dnsIp = "1.1.1.1"),
                    biometricEnabled = true,
                    backupPinHash = "preview_pin_set",
                    trafficPolicy = TrafficPolicyUiState(webrtcProtectionEnabled = true),
                    themedAppIconEnabled = true,
                ),
            actions = settingsPreviewActions(),
            permissionSummary =
                PermissionSummaryUiState(
                    items =
                        persistentListOf(
                            PermissionItemUiState(
                                kind = PermissionKind.VpnConsent,
                                title = "VPN permission",
                                subtitle = "Required before traffic can be tunneled.",
                                statusLabel = "Granted",
                            ),
                            PermissionItemUiState(
                                kind = PermissionKind.BatteryOptimization,
                                title = "Battery optimization",
                                subtitle = "Allow background runtime to keep the tunnel alive.",
                                statusLabel = "Attention",
                                actionLabel = "Open settings",
                            ),
                        ),
                ),
        )
    }
}

@Composable
internal fun RipDpiSettingsDarkPreviewScene() {
    RipDpiTheme(themePreference = "dark") {
        SettingsScreen(
            uiState =
                SettingsUiState(
                    appTheme = "system",
                    dns = DnsUiState(dnsIp = "1.1.1.1"),
                    biometricEnabled = true,
                    backupPinHash = "preview_pin_set",
                    trafficPolicy = TrafficPolicyUiState(webrtcProtectionEnabled = true),
                    themedAppIconEnabled = true,
                ),
            actions = settingsPreviewActions(),
            permissionSummary =
                PermissionSummaryUiState(
                    items =
                        persistentListOf(
                            PermissionItemUiState(
                                kind = PermissionKind.VpnConsent,
                                title = "VPN permission",
                                subtitle = "Required before traffic can be tunneled.",
                                statusLabel = "Granted",
                            ),
                            PermissionItemUiState(
                                kind = PermissionKind.BatteryOptimization,
                                title = "Battery optimization",
                                subtitle = "Allow background runtime to keep the tunnel alive.",
                                statusLabel = "Attention",
                                actionLabel = "Open settings",
                            ),
                        ),
                ),
        )
    }
}

private fun settingsPreviewActions(): SettingsScreenActions =
    SettingsScreenActions(
        onOpenAdvancedSettings = {},
        onOpenCustomization = {},
        onOpenAbout = {},
        onOpenDataTransparency = {},
        onOpenDetectionCheck = {},
        onShareDebugBundle = {},
        onRepairPermission = {},
        onOpenVpnPermissionDialog = {},
        onThemeSelected = {},
        onPersonaSelected = {},
        onWebRtcProtectionChanged = {},
        onExcludeRussianAppsChanged = {},
        onFullTunnelModeChanged = {},
        onStartOnBootChanged = {},
        onBiometricChanged = {},
        onSaveBackupPin = {},
    )

@Preview(name = "Intro Large Font", showBackground = true, widthDp = 420, heightDp = 900, fontScale = 1.3f)
@Composable
private fun IntroLargeFontPreview() {
    RipDpiIntroLargeFontPreviewScene()
}

@Composable
internal fun RipDpiIntroLargeFontPreviewScene() {
    RipDpiTheme(themePreference = "dark") {
        OnboardingScreen(
            uiState = OnboardingUiState(currentPage = OnboardingInfoPageCount),
            actions = OnboardingScreenActions(),
        )
    }
}

// ── Diagnostics preview scenes ──────────────────────────────────────────────

private val diagnosticsScanProfiles =
    listOf(
        DiagnosticsProfileOptionUiModel(
            id = "general",
            name = "General",
            source = "builtin",
            family = DiagnosticProfileFamily.GENERAL,
        ),
        DiagnosticsProfileOptionUiModel(
            id = "web_connectivity",
            name = "Web Connectivity",
            source = "builtin",
            family = DiagnosticProfileFamily.WEB_CONNECTIVITY,
        ),
        DiagnosticsProfileOptionUiModel(
            id = "dpi_full",
            name = "DPI Full",
            source = "builtin",
            family = DiagnosticProfileFamily.DPI_FULL,
        ),
        DiagnosticsProfileOptionUiModel(
            id = "quick_strategy",
            name = "Quick Strategy Probe v1",
            source = "builtin",
            kind = ScanKind.STRATEGY_PROBE,
            strategyProbeSuiteId = "quick_v1",
        ),
    )

private val diagnosticsScanState =
    DiagnosticsScanUiModel(
        profiles = diagnosticsScanProfiles.toImmutableList(),
        selectedProfileId = "dpi_full",
        selectedProfile = diagnosticsScanProfiles[2],
        selectedProfileScopeLabel = "DNS + HTTP + TLS + TCP + QUIC + Services + Throughput",
        runRawEnabled = true,
        runInPathEnabled = true,
    )

private val diagnosticsShareState =
    DiagnosticsShareUiModel(
        previewTitle = "RIPDPI diagnostics",
        previewBody = "DPI Full scan completed. 42 probes, 8 diagnoses.",
        metrics =
            kotlinx.collections.immutable.persistentListOf(
                DiagnosticsMetricUiModel("Probes", "42", DiagnosticsTone.Info),
                DiagnosticsMetricUiModel("Blocked", "12", DiagnosticsTone.Negative),
                DiagnosticsMetricUiModel("DNS poisoned", "3", DiagnosticsTone.Warning),
            ),
    )

private val noopDiagnosticsCallbacks: DiagnosticsNoopCallbacks
    get() = DiagnosticsNoopCallbacks

private object DiagnosticsNoopCallbacks

@Composable
private fun DiagnosticsPreviewSceneImpl(
    uiState: DiagnosticsUiState,
    initialPage: Int = 0,
) {
    val pagerState =
        rememberPagerState(initialPage = initialPage) {
            DiagnosticsSection.entries.size
        }
    DiagnosticsScreen(
        uiState = uiState.toScreenUiState(),
        pagerState = pagerState,
        snackbarHostState = remember { SnackbarHostState() },
        topBarExtraActions = { StrategyTunerTopBarAction(onOpen = {}) },
    )
}

@Preview(name = "Diagnostics Scan", showBackground = true, widthDp = 420, heightDp = 900)
@Composable
private fun DiagnosticsScanPreview() {
    RipDpiDiagnosticsScanPreviewScene()
}

@Composable
internal fun RipDpiDiagnosticsScanPreviewScene(themePreference: String = "light") {
    RipDpiTheme(themePreference = themePreference) {
        DiagnosticsPreviewSceneImpl(
            uiState =
                DiagnosticsUiState(
                    selectedSection = DiagnosticsSection.Scan,
                    scan =
                        diagnosticsScanState.copy(
                            runRawHint =
                                stringResource(R.string.diagnostics_scope_direct_description) + " " +
                                    stringResource(R.string.diagnostics_scope_resume_enabled),
                            runInPathHint = stringResource(R.string.diagnostics_scope_active_description),
                        ),
                ),
            initialPage = DiagnosticsSection.Scan.ordinal,
        )
    }
}

@Preview(name = "Diagnostics Share", showBackground = true, widthDp = 420, heightDp = 900)
@Composable
private fun DiagnosticsSharePreview() {
    RipDpiDiagnosticsSharePreviewScene()
}

@Composable
internal fun RipDpiDiagnosticsSharePreviewScene() {
    RipDpiTheme(themePreference = "light") {
        DiagnosticsPreviewSceneImpl(
            uiState =
                DiagnosticsUiState(
                    selectedSection = DiagnosticsSection.Tools,
                    share = diagnosticsShareState,
                ),
            initialPage = DiagnosticsSection.Tools.ordinal,
        )
    }
}
