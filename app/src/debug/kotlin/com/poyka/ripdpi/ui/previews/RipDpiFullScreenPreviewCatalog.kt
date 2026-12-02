package com.poyka.ripdpi.ui.previews

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.HostPackCatalogSnapshot
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.launcher.LauncherIconManager
import com.poyka.ripdpi.service.session.config.ProfileAddressResult
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.buildConfigPresets
import com.poyka.ripdpi.ui.feature.connection.toConfigDraft
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.home.ConnectionState
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorStatus
import com.poyka.ripdpi.ui.feature.home.StatusMode
import com.poyka.ripdpi.ui.feature.home.StatusModeCardUiState
import com.poyka.ripdpi.ui.feature.home.StatusModeSummaryFacet
import com.poyka.ripdpi.ui.feature.logs.LogEntry
import com.poyka.ripdpi.ui.feature.logs.LogSeverity
import com.poyka.ripdpi.ui.feature.logs.LogSubsystem
import com.poyka.ripdpi.ui.feature.logs.LogsUiState
import com.poyka.ripdpi.ui.feature.settings.DesyncCoreUiState
import com.poyka.ripdpi.ui.feature.settings.HostAutolearnUiState
import com.poyka.ripdpi.ui.feature.settings.HttpParserUiState
import com.poyka.ripdpi.ui.feature.settings.ProxyNetworkUiState
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.TlsPreludeUiState
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.StrategyPackCatalogUiState
import com.poyka.ripdpi.ui.screens.connection.ConnectionScreen
import com.poyka.ripdpi.ui.screens.connection.mode.ModeEditorChainBlockEditor
import com.poyka.ripdpi.ui.screens.connection.mode.NoOpModeEditorActions
import com.poyka.ripdpi.ui.screens.diagnostics.history.HistoryConnectionFiltersUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.history.HistoryConnectionRowUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.history.HistoryConnectionsUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.history.HistoryScreen
import com.poyka.ripdpi.ui.screens.diagnostics.history.HistoryUiState
import com.poyka.ripdpi.ui.screens.diagnostics.logs.LogsScreen
import com.poyka.ripdpi.ui.screens.settings.advanced.AdvancedSettingsScreen
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsActions
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.TlsPreludeModeDisabled
import com.poyka.ripdpi.ui.screens.settings.backup.DataTransparencyScreen
import com.poyka.ripdpi.ui.screens.settings.customization.AboutScreen
import com.poyka.ripdpi.ui.screens.settings.customization.AppCustomizationScreen
import com.poyka.ripdpi.ui.screens.settings.dns.DnsSettingsScreen
import com.poyka.ripdpi.ui.screens.settings.permissions.BiometricPromptScreen
import com.poyka.ripdpi.ui.screens.settings.permissions.BiometricPromptStage
import com.poyka.ripdpi.ui.screens.settings.strategy.StrategyConfigScreen
import com.poyka.ripdpi.ui.screens.settings.strategy.StrategyConfigScreenState
import com.poyka.ripdpi.ui.screens.settings.strategy.StrategyConfigSource
import com.poyka.ripdpi.ui.screens.status.StatusScreen
import com.poyka.ripdpi.ui.screens.status.permissions.VpnPermissionDialog
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

// -- Home state variants --------------------------------------------------------

@Composable
internal fun RipDpiHomeDisconnectedPreviewScene(themePreference: String = "light") {
    RipDpiTheme(themePreference = themePreference) {
        StatusScreen(
            uiState = MainUiState(modeCards = statusPreviewModeCards()),
            onToggleConnection = {},
            onOpenDiagnostics = {},
            onOpenHistory = {},
            onRepairPermission = {},
            onOpenVpnPermissionDialog = {},
        )
    }
}

@Composable
internal fun RipDpiHomeErrorPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        StatusScreen(
            uiState =
                MainUiState(
                    connectionState = ConnectionState.Error,
                    connectionActuator = statusPreviewActuatorState(StatusConnectionActuatorStatus.Fault),
                    errorMessage = "Failed to start VPN",
                    configuredMode = Mode.Proxy,
                    proxyIp = "127.0.0.1",
                    proxyPort = "1080",
                    modeCards = statusPreviewModeCards(),
                ),
            onToggleConnection = {},
            onOpenDiagnostics = {},
            onOpenHistory = {},
            onRepairPermission = {},
            onOpenVpnPermissionDialog = {},
        )
    }
}

// -- Config screen --------------------------------------------------------------

@Composable
internal fun RipDpiConfigPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        ConnectionScreen(
            uiState =
                ConnectionUiState(
                    activeMode = Mode.VPN,
                    presets = buildConfigPresets(AppSettingsSerializer.defaultValue.toConfigDraft()),
                    draft = AppSettingsSerializer.defaultValue.toConfigDraft(),
                ),
            onModeSelected = {},
            onPresetSelected = {},
            onOpenConfigEditor = {},
            onRetestStrategies = {},
            onPasteServerLink = {},
        )
    }
}

// -- Advanced Settings ----------------------------------------------------------

@Composable
internal fun RipDpiAdvancedSettingsPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        AdvancedSettingsScreen(
            uiState =
                SettingsUiState(
                    enableCmdSettings = false,
                    cmdArgs = "",
                    proxy =
                        ProxyNetworkUiState(
                            proxyIp = "127.0.0.1",
                            proxyPort = 1080,
                            maxConnections = 512,
                            bufferSize = 16_384,
                            noDomain = false,
                            tcpFastOpen = true,
                        ),
                    desync =
                        DesyncCoreUiState(
                            desyncMethod = "disorder",
                            splitMarker = "host+2",
                            defaultTtl = 8,
                            customTtl = true,
                            udpFakeCount = 0,
                        ),
                    desyncHttp = true,
                    desyncHttps = true,
                    desyncUdp = false,
                    httpParser = HttpParserUiState(hostMixedCase = true),
                    tlsPrelude =
                        TlsPreludeUiState(
                            tlsrecEnabled = false,
                            tlsPreludeMode = TlsPreludeModeDisabled,
                            tlsPreludeStepCount = 0,
                        ),
                    hostsMode = "disable",
                    autolearn =
                        HostAutolearnUiState(
                            hostAutolearnEnabled = true,
                            hostAutolearnRuntimeEnabled = true,
                            hostAutolearnStorePresent = true,
                            hostAutolearnLearnedHostCount = 18,
                            hostAutolearnPenalizedHostCount = 2,
                            hostAutolearnLastHost = "video.example.org",
                            hostAutolearnLastGroup = 2,
                            hostAutolearnLastAction = "host_promoted",
                        ),
                    serviceStatus = AppStatus.Running,
                ),
            hostPackCatalog = HostPackCatalogUiState(snapshot = HostPackCatalogSnapshot()),
            strategyPackCatalog = StrategyPackCatalogUiState(),
            notice = null,
            actions = noopAdvancedSettingsActions(),
        )
    }
}

@Composable
internal fun RipDpiStrategyConfigPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        StrategyConfigScreen(
            state =
                StrategyConfigScreenState(
                    source = StrategyConfigSource.CustomYaml,
                    configText = "",
                    luaPath = "",
                    luaFunction = "",
                    banner = null,
                ),
            onBack = {},
            onSourceChanged = {},
            onConfigTextChanged = {},
            onLuaPathChanged = {},
            onLuaFunctionChanged = {},
            onImport = {},
            onExport = {},
            onSave = {},
            onReload = {},
            onValidateLua = {},
        )
    }
}

private fun noopAdvancedSettingsActions(): AdvancedSettingsActions =
    AdvancedSettingsActions(
        onBack = {},
        onOpenStrategyConfig = {},
        onOpenBlockcheck = {},
        onOpenAssetProvider = {},
        onOpenRememberedNetworks = {},
        onLookupAddress = { ProfileAddressResult(reason = "unavailable") },
        onToggleChanged = { _, _ -> },
        onTextConfirmed = { _, _ -> },
        onOptionSelected = { _, _ -> },
        onApplyHostPackPreset = { _, _, _ -> },
        onRefreshHostPackCatalog = {},
        onRefreshStrategyPackCatalog = {},
        onForgetLearnedHosts = {},
        onClearRememberedNetworks = {},
        onWsTunnelModeChanged = {},
        onSaveWsTunnelWorkerTransport = { _, _, _ -> },
        onClearWsTunnelWorkerTransport = {},
        onRotateSalt = {},
        onSaveActivationRange = { _, _, _ -> },
        onResetAdaptiveSplit = {},
        onResetAdaptiveFakeTtlProfile = {},
        onResetActivationWindow = {},
        onResetHttpParserEvasions = {},
        onResetFakePayloadLibrary = {},
        onResetFakeTlsProfile = {},
        onRoutingPolicyModeSelected = {},
        onDhtMitigationModeSelected = {},
        onAntiCorrelationEnabledChanged = {},
        onAppRoutingPresetEnabledChanged = { _, _ -> },
    )

// -- Logs -----------------------------------------------------------------------

private val previewLogEntries =
    persistentListOf(
        LogEntry(
            id = "service-started",
            createdAtMs = 1_711_452_264_000,
            timestamp = "12:31:04",
            subsystem = LogSubsystem.Service,
            severity = LogSeverity.Info,
            message = "VPN service started",
            source = "service",
            runtimeId = "runtime-preview",
            isActiveSession = true,
        ),
        LogEntry(
            id = "proxy-dns",
            createdAtMs = 1_711_452_268_000,
            timestamp = "12:31:08",
            subsystem = LogSubsystem.Proxy,
            severity = LogSeverity.Info,
            message = "DNS resolver switched to 1.1.1.1",
            source = "proxy",
            runtimeId = "runtime-preview",
            isActiveSession = true,
        ),
        LogEntry(
            id = "tunnel-fallback",
            createdAtMs = 1_711_452_276_000,
            timestamp = "12:31:16",
            subsystem = LogSubsystem.Tunnel,
            severity = LogSeverity.Warn,
            message = "Fallback resolver is active",
            source = "tunnel",
            runtimeId = "runtime-preview",
            isActiveSession = true,
        ),
        LogEntry(
            id = "diagnostics-failure",
            createdAtMs = 1_711_452_282_000,
            timestamp = "12:31:22",
            subsystem = LogSubsystem.Diagnostics,
            severity = LogSeverity.Error,
            message = "Proxy service failed to start",
            source = "diagnostics",
            diagnosticsSessionId = "scan-preview",
            isActiveSession = false,
        ),
    )

@Composable
internal fun RipDpiLogsPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        LogsScreen(
            uiState = LogsUiState(logs = previewLogEntries),
            onToggleSubsystemFilter = {},
            onToggleSeverityFilter = {},
            onAutoScrollChanged = {},
            onActiveSessionOnlyChanged = {},
            onClearLogs = {},
            onSaveLogs = {},
            onShareSupportBundle = {},
        )
    }
}

@Composable
internal fun RipDpiLogsEmptyDarkPreviewScene() {
    RipDpiTheme(themePreference = "dark") {
        LogsScreen(
            uiState = LogsUiState(),
            onToggleSubsystemFilter = {},
            onToggleSeverityFilter = {},
            onAutoScrollChanged = {},
            onActiveSessionOnlyChanged = {},
            onClearLogs = {},
            onSaveLogs = {},
            onShareSupportBundle = {},
        )
    }
}

// -- DNS Settings ---------------------------------------------------------------

@Composable
internal fun RipDpiDnsSettingsPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        DnsSettingsScreen(
            uiState =
                SettingsUiState(
                    ripdpiMode = Mode.VPN.preferenceValue,
                    dns =
                        DnsUiState(
                            dnsIp = "1.1.1.1",
                            dnsMode = DnsModePlainUdp,
                        ),
                    isVpn = true,
                ),
            onBack = {},
            onModeSelected = {},
            onProtocolSelected = {},
            onResolverSelected = {},
            onSaveCustomDoh = { _, _ -> },
            onSaveCustomDot = { _, _, _, _, _ -> },
            onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
            onSaveCustomOdoh = { _, _ -> },
            onSavePlainDns = {},
            onIpv6Changed = {},
        )
    }
}

// -- About ----------------------------------------------------------------------

@Composable
internal fun RipDpiAboutPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        AboutScreen(onBack = {})
    }
}

// -- Data Transparency ----------------------------------------------------------

@Composable
internal fun RipDpiDataTransparencyPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        DataTransparencyScreen(onBack = {})
    }
}

// -- App Customization ----------------------------------------------------------

@Composable
internal fun RipDpiCustomizationPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        AppCustomizationScreen(
            uiState =
                SettingsUiState(
                    appIconVariant = LauncherIconManager.DefaultIconKey,
                    themedAppIconEnabled = true,
                ),
            onBack = {},
            onIconSelected = {},
            onThemedIconChanged = {},
        )
    }
}

// -- History (connections tab) --------------------------------------------------

@Composable
internal fun RipDpiHistoryPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        HistoryScreen(
            uiState =
                HistoryUiState(
                    connections =
                        HistoryConnectionsUiModel(
                            filters = HistoryConnectionFiltersUiModel(),
                            sessions =
                                listOf(
                                    HistoryConnectionRowUiModel(
                                        id = "1",
                                        title = "VPN session",
                                        subtitle = "Wi-Fi - Home network",
                                        serviceMode = "vpn",
                                        connectionState = "connected",
                                        networkType = "wifi",
                                        startedAtLabel = "Today 14:02",
                                        summary = "18 min, 12 MB transferred",
                                        metrics = persistentListOf(),
                                        tone = DiagnosticsTone.Positive,
                                    ),
                                    HistoryConnectionRowUiModel(
                                        id = "2",
                                        title = "Proxy session",
                                        subtitle = "Mobile - Carrier",
                                        serviceMode = "proxy",
                                        connectionState = "error",
                                        networkType = "mobile",
                                        startedAtLabel = "Yesterday 09:15",
                                        summary = "2 min, connection lost",
                                        metrics = persistentListOf(),
                                        tone = DiagnosticsTone.Negative,
                                    ),
                                ).toImmutableList(),
                        ),
                ),
            onBack = {},
            onRefresh = {},
            onSelectSection = {},
            onConnectionModeFilter = {},
            onConnectionStatusFilter = {},
            onConnectionSearch = {},
            onClearConnectionFilters = {},
            onSelectConnection = {},
            onDismissConnectionDetail = {},
            onDiagnosticsPathFilter = {},
            onDiagnosticsStatusFilter = {},
            onDiagnosticsSearch = {},
            onClearDiagnosticsFilters = {},
            onSelectDiagnosticsSession = {},
            onDismissDiagnosticsDetail = {},
            onToggleEventFilter = { _, _ -> },
            onEventSearch = {},
            onClearEventFilters = {},
            onEventAutoScroll = {},
            onSelectEvent = {},
            onDismissEventDetail = {},
        )
    }
}

// -- Biometric prompt -----------------------------------------------------------

@Composable
internal fun RipDpiBiometricPromptPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        BiometricPromptScreen(
            uiState =
                SettingsUiState(
                    biometricEnabled = true,
                    backupPinHash = "preview_pin_set",
                ),
            stage = BiometricPromptStage.Biometric,
            pin = "",
            pinError = null,
            onAuthenticate = {},
            onUseBackupPin = {},
            onBackToBiometric = {},
            onPinChanged = {},
            onSubmitPin = {},
        )
    }
}

@Composable
internal fun RipDpiBiometricPinPreviewScene() {
    RipDpiTheme(themePreference = "dark") {
        BiometricPromptScreen(
            uiState =
                SettingsUiState(
                    biometricEnabled = true,
                    backupPinHash = "preview_pin_set",
                ),
            stage = BiometricPromptStage.Pin,
            pin = "0000",
            pinError = "The backup PIN does not match.",
            onAuthenticate = {},
            onUseBackupPin = {},
            onBackToBiometric = {},
            onPinChanged = {},
            onSubmitPin = {},
        )
    }
}

// -- VPN Permission dialog ------------------------------------------------------

@Composable
internal fun RipDpiVpnPermissionDialogPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        VpnPermissionDialog(
            uiState = MainUiState(),
            onDismiss = {},
            onContinue = {},
        )
    }
}

// -- Detection Check ------------------------------------------------------------

@Composable
internal fun RipDpiDetectionCheckPreviewScene() {
    RipDpiTheme(themePreference = "light") {
        com.poyka.ripdpi.ui.screens.detection.check.DetectionCheckScreen(
            uiState =
                com.poyka.ripdpi.ui.screens.detection.check.DetectionCheckUiState(
                    stealthScore = 78,
                    stealthLabel = "Good",
                ),
            onStart = {},
            onStop = {},
            onBack = {},
            onDismissOnboarding = {},
            onReloadCommunityStats = {},
            onRequestPermissions = {},
        )
    }
}

@Composable
internal fun RipDpiDetectionCheckDarkPreviewScene() {
    RipDpiTheme(themePreference = "dark") {
        com.poyka.ripdpi.ui.screens.detection.check.DetectionCheckScreen(
            uiState =
                com.poyka.ripdpi.ui.screens.detection.check.DetectionCheckUiState(
                    stealthScore = 42,
                    stealthLabel = "Moderate",
                ),
            onStart = {},
            onStop = {},
            onBack = {},
            onDismissOnboarding = {},
            onReloadCommunityStats = {},
            onRequestPermissions = {},
        )
    }
}

// -- Mode Editor ----------------------------------------------------------------

@Composable
internal fun RipDpiModeEditorPreviewScene() {
    val draft = AppSettingsSerializer.defaultValue.toConfigDraft()
    com.poyka.ripdpi.ui.screens.connection.mode.ModeEditorScreenWithNoOpCallbacks(
        uiState =
            ConnectionUiState(
                activeMode = Mode.VPN,
                presets = buildConfigPresets(draft),
                draft = draft,
            ),
    )
}

@Composable
internal fun RipDpiModeEditorInvalidChainPreviewScene() {
    val draft = AppSettingsSerializer.defaultValue.toConfigDraft().copy(chainDsl = "[tcp]\nsplit host\ntlsrec sniext+1")
    RipDpiTheme(themePreference = "light") {
        Column(
            modifier =
                androidx.compose.ui.Modifier
                    .fillMaxWidth()
                    .padding(RipDpiThemeTokens.layout.horizontalPadding),
        ) {
            ModeEditorChainBlockEditor(
                draft = draft,
                uiState = ConnectionUiState(activeMode = Mode.VPN, presets = buildConfigPresets(draft), draft = draft),
                actions = NoOpModeEditorActions,
            )
        }
    }
}

// -- Home high contrast ---------------------------------------------------------

@Composable
internal fun RipDpiHomeHighContrastPreviewScene() {
    RipDpiTheme(
        themePreference = "light",
        contrastLevel = com.poyka.ripdpi.ui.theme.RipDpiContrastLevel.High,
    ) {
        StatusScreen(
            uiState =
                MainUiState(
                    appStatus = AppStatus.Running,
                    connectionState = ConnectionState.Connected,
                    connectionActuator = statusPreviewActuatorState(StatusConnectionActuatorStatus.Locked),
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

internal fun statusPreviewModeCards(
    activeMode: StatusMode? = null,
    loadingMode: StatusMode? = null,
) = persistentListOf(
    statusPreviewModeCard(
        mode = StatusMode.LocalDpiBypass,
        activeMode = activeMode,
        loadingMode = loadingMode,
    ),
    statusPreviewModeCard(
        mode = StatusMode.RemoteVpn,
        activeMode = activeMode,
        loadingMode = loadingMode,
    ),
    statusPreviewModeCard(
        mode = StatusMode.Diagnostic,
        activeMode = activeMode,
        loadingMode = loadingMode,
    ),
)

private fun statusPreviewModeCard(
    mode: StatusMode,
    activeMode: StatusMode?,
    loadingMode: StatusMode?,
): StatusModeCardUiState {
    val active = mode == activeMode
    val loading = mode == loadingMode
    return StatusModeCardUiState(
        mode = mode,
        title =
            when (mode) {
                StatusMode.LocalDpiBypass -> "Local DPI Bypass"
                StatusMode.RemoteVpn -> "VPN with Remote Server"
                StatusMode.Diagnostic -> "Network Diagnostic"
            },
        primaryLabel =
            when (mode) {
                StatusMode.LocalDpiBypass -> "tlsrec_split_host - AdGuard DoH"
                StatusMode.RemoteVpn -> "relay.example"
                StatusMode.Diagnostic -> if (loading) "Stage 2 of 4 - Testing TCP" else "No analysis yet"
            },
        summaryFacets =
            if (mode == StatusMode.LocalDpiBypass) {
                persistentListOf(
                    StatusModeSummaryFacet(label = "Strategy", value = "tcp: split(host+1)"),
                    StatusModeSummaryFacet(label = "DNS", value = "Encrypted DNS · AdGuard DNS (DoH)"),
                )
            } else {
                persistentListOf()
            },
        secondaryLabel = if (active) "Connected 00:47:00" else null,
        statusLine =
            when {
                loading -> "Running"
                active -> "Connected 00:47:00"
                else -> "Inactive"
            },
        primaryActionLabel =
            when {
                mode == StatusMode.Diagnostic -> "Run Scan"
                active -> "Disable"
                else -> "Enable"
            },
        configureLabel = "Configure",
        primaryActionEnabled = !loading,
        isActive = active,
        isLoading = loading,
    )
}
