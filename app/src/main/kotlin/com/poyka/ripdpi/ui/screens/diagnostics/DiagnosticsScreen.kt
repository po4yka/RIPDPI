package com.poyka.ripdpi.ui.screens.diagnostics

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiProbeKind
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceReport
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.buttons.RipDpiIconButton
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.feedback.RipDpiSnackbarHost
import com.poyka.ripdpi.ui.components.navigation.RipDpiListDetailLayout
import com.poyka.ripdpi.ui.components.navigation.RipDpiTopAppBar
import com.poyka.ripdpi.ui.components.navigation.rememberListDetailTwoPane
import com.poyka.ripdpi.ui.components.scaffold.RipDpiScreenScaffold
import com.poyka.ripdpi.ui.debug.TrackRecomposition
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsUiState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachMode
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiToolsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeCandidateDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsIpv4WhitelistToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsPluggableTransportToolUiModel
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.DiagnosticsExpertToggle
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.DiagnosticsGuidedTools
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.DiagnosticsVerificationResult
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.XrayProviderToolUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsDpiToolActions
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsPerformanceCard
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsSectionSwitcher
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsShareActions
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsToolsNavActions
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsToolsUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.sections.OverviewSection
import com.poyka.ripdpi.ui.screens.diagnostics.sections.ToolsSection
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsScreenUiState
import com.poyka.ripdpi.ui.screens.diagnostics.state.actions.DiagnosticsManualProbeInputActions
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.canOpenSelectiveMatrix
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tlsfallback.TlsFallbackSheet
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiDialogTone
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground

data class DiagnosticsScreenActions(
    val onSelectSection: (DiagnosticsSection) -> Unit = {},
    val onSelectProfile: (String) -> Unit = {},
    val onSelectiveMatrixHostsChanged: (String) -> Unit = {},
    val manualProbeInput: DiagnosticsManualProbeInputActions = DiagnosticsManualProbeInputActions(),
    val onRunScan: () -> Unit = {},
    val onRunRawScan: () -> Unit = {},
    val onRunInPathScan: () -> Unit = {},
    val onWaitForHiddenProbeAndRun: () -> Unit = {},
    val onCancelHiddenProbeAndRun: () -> Unit = {},
    val onDismissHiddenProbeConflictDialog: () -> Unit = {},
    val onConfirmSensitiveProfileRun: () -> Unit = {},
    val onDismissSensitiveProfileConsentDialog: () -> Unit = {},
    val onCancelScan: () -> Unit = {},
    val onKeepResolverRecommendation: (String?) -> Unit = {},
    val onSaveResolverRecommendation: (String?) -> Unit = {},
    val onSelectSession: (String) -> Unit = {},
    val onDismissSessionDetail: () -> Unit = {},
    val onSelectStrategyProbeCandidate: (DiagnosticsStrategyProbeCandidateDetailUiModel) -> Unit = {},
    val onDismissStrategyProbeCandidate: () -> Unit = {},
    val onSelectApproachMode: (DiagnosticsApproachMode) -> Unit = {},
    val onSelectApproach: (String) -> Unit = {},
    val onDismissApproachDetail: () -> Unit = {},
    val onSelectEvent: (String) -> Unit = {},
    val onDismissEventDetail: () -> Unit = {},
    val onSelectProbe: (DiagnosticsProbeResultUiModel) -> Unit = {},
    val onDismissProbeDetail: () -> Unit = {},
    val onToggleSensitiveSessionDetails: () -> Unit = {},
    val onSessionSearch: (String) -> Unit = {},
    val onToggleEventFilter: (String?, String?) -> Unit = { _, _ -> },
    val onEventSearch: (String) -> Unit = {},
    val onEventAutoScroll: (Boolean) -> Unit = {},
    val onShareSummary: (String?) -> Unit = {},
    val onShareArchive: (String?) -> Unit = {},
    val onSaveArchive: (String?) -> Unit = {},
    val onSaveLogs: () -> Unit = {},
    val onOpenLogs: () -> Unit = {},
    val onOpenConnectionHealth: () -> Unit = {},
    val onOpenAdvancedSettings: () -> Unit = {},
    val onOpenDnsSettings: () -> Unit = {},
    val onOpenDetectionCheck: () -> Unit = {},
    val onRequestVpnPermission: () -> Unit = {},
    val onOpenHistory: () -> Unit = {},
    val onOpenModeEditor: () -> Unit = {},
    val onReviewRecommendedPath: () -> Unit = {},
    val onCheckNetwork: () -> Unit = {},
    val onStartVerifiedVpn: () -> Unit = {},
    val onDismissVerification: () -> Unit = {},
    val onOpenOwnedStackBrowser: (String) -> Unit = {},
    val onOpenPcapCaptureList: () -> Unit = {},
    val onOpenNodeAddressCheck: () -> Unit = {},
    val onOpenPastReplays: () -> Unit = {},
    val onReplayProbe: ((Route.ReplayFailure) -> Unit)? = null,
    val onTogglePcapRecording: () -> Unit = {},
    val onRunDnsIntegrityCheck: () -> Unit = {},
    val onRunRemoteDeviceAcceptance: () -> Unit = {},
    val onShareRemoteDeviceAcceptance: () -> Unit = {},
    val onRunDnsAvailabilitySurvey: () -> Unit = {},
    val onRunDomainReachabilityScan: () -> Unit = {},
    val onRunCompressionProbe: () -> Unit = {},
    val onOpenSelectiveMatrix: () -> Unit = {},
    val onCacheIpv4WhitelistSubnets: () -> Unit = {},
    val onCheckIpv4WhitelistSubnets: () -> Unit = {},
    val onSaveIpv4WhitelistCsv: () -> Unit = {},
    val onRunTcp16FatHeaderProbe: () -> Unit = {},
    val onRunAllowlistSniFinder: () -> Unit = {},
    val onRunPluggableTransportProbe: () -> Unit = {},
    val onRunByohCompatibilityCheck: () -> Unit = {},
    val onRunRknBlockDiagnosis: () -> Unit = {},
    val onRknSelfInfoEnabledChange: (Boolean) -> Unit = {},
    val onCompressionProbeZstdEnabledChange: (Boolean) -> Unit = {},
    val onByohDstIpChange: (String) -> Unit = {},
    val onByohUrlPathChange: (String) -> Unit = {},
    val onByohSyntheticFixtureEnabledChange: (Boolean) -> Unit = {},
    val onDpiSuiteProbeEnabledChange: (DpiProbeKind, Boolean) -> Unit = { _, _ -> },
    val onDpiSuiteCustomDomainsChange: (String) -> Unit = {},
    val onDpiSuiteConcurrencyDelta: (Int) -> Unit = {},
    val onRunDpiProbeSuite: () -> Unit = {},
    val onCancelDpiProbeSuite: () -> Unit = {},
    val onRunXrayProviderProbe: () -> Unit = {},
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    uiState: DiagnosticsScreenUiState,
    pagerState: PagerState,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    actions: DiagnosticsScreenActions = DiagnosticsScreenActions(),
    dpiTools: DiagnosticsDpiToolsUiModel = DiagnosticsDpiToolsUiModel(),
    ipv4WhitelistTool: DiagnosticsIpv4WhitelistToolUiModel = DiagnosticsIpv4WhitelistToolUiModel(),
    pluggableTransportTool: DiagnosticsPluggableTransportToolUiModel = DiagnosticsPluggableTransportToolUiModel(),
    xrayProvider: XrayProviderToolUiModel = XrayProviderToolUiModel(),
    remoteDeviceAcceptance: RemoteDeviceAcceptanceReport = RemoteDeviceAcceptanceReport(),
    pcapRecording: Boolean = false,
    topBarExtraActions: @Composable () -> Unit = {},
) {
    TrackRecomposition("DiagnosticsScreen")
    val homeDiagnostics = uiState.homeDiagnostics
    var showDebugInfo by rememberSaveable { mutableStateOf(false) }
    var expertMode by rememberSaveable(uiState.uiPersona) { mutableStateOf(uiState.uiPersona == "advanced") }

    val twoPane = rememberListDetailTwoPane()
    val frame: @Composable () -> Unit = {
        DiagnosticsScreenFrame(
            uiState = uiState,
            pagerState = pagerState,
            snackbarHostState = snackbarHostState,
            actions = actions,
            showDebugInfo = showDebugInfo,
            expertMode = expertMode,
            onExpertModeChange = { expertMode = it },
            homeDiagnostics = homeDiagnostics,
            onToggleDebugInfo = { if (BuildConfig.DEBUG) showDebugInfo = !showDebugInfo },
            tools =
                DiagnosticsToolsUiModel(
                    dpiTools = dpiTools,
                    canOpenMatrix = uiState.scan.canOpenSelectiveMatrix,
                    ipv4WhitelistTool = ipv4WhitelistTool,
                    pluggableTransportTool = pluggableTransportTool,
                    xrayProvider = xrayProvider,
                    onRunXrayProviderProbe = actions.onRunXrayProviderProbe,
                    remoteDeviceAcceptance = remoteDeviceAcceptance,
                    onRunRemoteDeviceAcceptance = actions.onRunRemoteDeviceAcceptance,
                    onShareRemoteDeviceAcceptance = actions.onShareRemoteDeviceAcceptance,
                ),
            pcapRecording = pcapRecording,
            topBarExtraActions = topBarExtraActions,
            modifier = modifier,
        )
    }
    // Always laid out through the list-detail layout so the list keeps its state when the window crosses Expanded.
    RipDpiListDetailLayout(
        showList = true,
        showDetail = twoPane,
        listPane = frame,
        detailPane = {
            DiagnosticsDetailPane(diagnosticsDetails(uiState, actions, expertMode).lastOrNull())
        },
    )
    DiagnosticsScreenDialogs(uiState = uiState, actions = actions, expertMode = expertMode, twoPane = twoPane)
    DiagnosticsVerificationResult(homeDiagnostics.verificationSheet, actions.onDismissVerification)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiagnosticsScreenFrame(
    uiState: DiagnosticsScreenUiState,
    pagerState: PagerState,
    snackbarHostState: SnackbarHostState,
    actions: DiagnosticsScreenActions,
    showDebugInfo: Boolean,
    expertMode: Boolean,
    onExpertModeChange: (Boolean) -> Unit,
    homeDiagnostics: StatusDiagnosticsUiState,
    onToggleDebugInfo: () -> Unit,
    tools: DiagnosticsToolsUiModel,
    pcapRecording: Boolean,
    topBarExtraActions: @Composable () -> Unit,
    modifier: Modifier,
) {
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing

    val topBarScrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    RipDpiScreenScaffold(
        scrollBehavior = topBarScrollBehavior,
        modifier =
            modifier
                .ripDpiTestTag(RipDpiTestTags.screen(Route.Diagnostics()))
                .fillMaxSize()
                .ripDpiScreenBackground(),
        snackbarHost = { RipDpiSnackbarHost(snackbarHostState) },
        topBar = {
            DiagnosticsTopBar(
                actions = actions,
                debugInfoAvailable = uiState.performance != null,
                onToggleDebugInfo = onToggleDebugInfo,
                topBarExtraActions = topBarExtraActions,
                scrollBehavior = topBarScrollBehavior,
            )
        },
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .ripDpiScreenBackground()
                    .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier =
                    Modifier
                        .widthIn(max = layout.contentMaxWidth)
                        .fillMaxSize(),
            ) {
                DiagnosticsSectionSwitcher(
                    selectedSection = uiState.selectedSection,
                    onSelectSection = actions.onSelectSection,
                    modifier = Modifier.padding(horizontal = layout.horizontalPadding),
                )
                if (showDebugInfo) {
                    uiState.performance?.let { performance ->
                        DiagnosticsPerformanceCard(
                            performance = performance,
                            selectedSection = uiState.selectedSection,
                            modifier =
                                Modifier.padding(
                                    start = layout.horizontalPadding,
                                    end = layout.horizontalPadding,
                                    bottom = spacing.sm,
                                ),
                        )
                    }
                }
                DiagnosticsScreenPager(
                    uiState = uiState,
                    pagerState = pagerState,
                    actions = actions,
                    expertMode = expertMode,
                    onExpertModeChange = onExpertModeChange,
                    homeDiagnostics = homeDiagnostics,
                    tools = tools,
                    pcapRecording = pcapRecording,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsTopBar(
    actions: DiagnosticsScreenActions,
    debugInfoAvailable: Boolean,
    onToggleDebugInfo: () -> Unit,
    topBarExtraActions: @Composable () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    RipDpiTopAppBar(
        scrollBehavior = scrollBehavior,
        title = stringResource(R.string.diagnostics_title),
        modifier =
            if (BuildConfig.DEBUG && debugInfoAvailable) {
                val debugLabel = stringResource(R.string.detection_debug_diagnostics_label)
                Modifier.combinedClickable(
                    onClickLabel = debugLabel,
                    onLongClickLabel = debugLabel,
                    onClick = onToggleDebugInfo,
                    onLongClick = onToggleDebugInfo,
                )
            } else {
                Modifier
            },
        actions = {
            RipDpiIconButton(
                icon = RipDpiIcons.NetworkCheck,
                contentDescription = stringResource(R.string.connection_health_open_action),
                onClick = actions.onOpenConnectionHealth,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.DiagnosticsConnectionHealthAction),
            )
            topBarExtraActions()
            RipDpiIconButton(
                icon = RipDpiIcons.History,
                contentDescription = stringResource(R.string.history_open_action),
                onClick = actions.onOpenHistory,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.DiagnosticsTopHistoryAction),
            )
        },
    )
}

@Composable
private fun DiagnosticsScreenPager(
    uiState: DiagnosticsScreenUiState,
    pagerState: PagerState,
    actions: DiagnosticsScreenActions,
    expertMode: Boolean,
    onExpertModeChange: (Boolean) -> Unit,
    homeDiagnostics: StatusDiagnosticsUiState,
    tools: DiagnosticsToolsUiModel,
    pcapRecording: Boolean,
    modifier: Modifier = Modifier,
) {
    // The toggle scrolls with each page's content instead of staying pinned above the pager.
    val expertToggle: @Composable () -> Unit = { DiagnosticsExpertToggle(expertMode, onExpertModeChange) }
    HorizontalPager(
        state = pagerState,
        verticalAlignment = Alignment.Top,
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RectangleShape),
    ) { page ->
        when (DiagnosticsSection.entries[page]) {
            DiagnosticsSection.Dashboard -> {
                OverviewSection(
                    overview = uiState.overview,
                    scan = uiState.scan,
                    live = uiState.live,
                    isActiveScan = uiState.scan.activeProgress != null || homeDiagnostics.diagnosticsAdmissionBusy,
                    onSelectSection = actions.onSelectSection,
                    onRunScan = if (uiState.uiPersona == "simple") actions.onCheckNetwork else actions.onRunScan,
                    runNetworkCheck = uiState.uiPersona == "simple",
                    onReviewRecommendedPath = actions.onReviewRecommendedPath,
                    expertMode = expertMode,
                    homeDiagnostics = homeDiagnostics,
                    onStartVerifiedVpn = actions.onStartVerifiedVpn,
                    onSelectSession = actions.onSelectSession,
                    onOpenHistory = actions.onOpenHistory,
                    header = expertToggle,
                )
            }

            DiagnosticsSection.Scan -> {
                ScanSection(
                    scan = uiState.scan,
                    onSelectProfile = actions.onSelectProfile,
                    onSelectiveMatrixHostsChanged = actions.onSelectiveMatrixHostsChanged,
                    manualProbeInput = actions.manualProbeInput,
                    onRunRawScan = actions.onRunRawScan,
                    onRunInPathScan = actions.onRunInPathScan,
                    onCancelScan = actions.onCancelScan,
                    onOpenAdvancedSettings = actions.onOpenAdvancedSettings,
                    onOpenDnsSettings = actions.onOpenDnsSettings,
                    onRequestVpnPermission = actions.onRequestVpnPermission,
                    onSelectStrategyProbeCandidate = actions.onSelectStrategyProbeCandidate,
                    onSelectProbe = actions.onSelectProbe,
                    onOpenHistory = actions.onOpenHistory,
                    onOpenModeEditor = actions.onOpenModeEditor,
                    onOpenOwnedStackBrowser = actions.onOpenOwnedStackBrowser,
                    onSelectSession = actions.onSelectSession,
                    expertMode = expertMode,
                    compositeRunBusy = homeDiagnostics.compositeRunBusy,
                    admissionBusy = homeDiagnostics.diagnosticsAdmissionBusy,
                    header = expertToggle,
                )
            }

            DiagnosticsSection.Tools -> {
                if (!expertMode) {
                    DiagnosticsGuidedTools(
                        scan = uiState.scan,
                        busy = homeDiagnostics.diagnosticsAdmissionBusy || uiState.scan.isBusy,
                        onSelectProfile = actions.onSelectProfile,
                        onSelectSection = actions.onSelectSection,
                        header = expertToggle,
                    )
                } else {
                    DiagnosticsToolsPagerPage(
                        uiState = uiState,
                        actions = actions,
                        tools = tools,
                        pcapRecording = pcapRecording,
                        header = expertToggle,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsToolsPagerPage(
    uiState: DiagnosticsScreenUiState,
    actions: DiagnosticsScreenActions,
    tools: DiagnosticsToolsUiModel,
    pcapRecording: Boolean,
    header: @Composable () -> Unit,
) {
    var showTlsFallback by rememberSaveable { mutableStateOf(false) }
    if (showTlsFallback) TlsFallbackSheet(onDismiss = { showTlsFallback = false })
    ToolsSection(
        approaches = uiState.approaches,
        share = uiState.share,
        onSelectApproachMode = actions.onSelectApproachMode,
        onSelectApproach = actions.onSelectApproach,
        shareActions = actions.toDiagnosticsShareActions(),
        tools = tools,
        dpiToolActions = actions.toDiagnosticsDpiToolActions(),
        navActions =
            DiagnosticsToolsNavActions(
                onOpenDetectionCheck = actions.onOpenDetectionCheck,
                onOpenPcapCaptureList = actions.onOpenPcapCaptureList,
                onOpenNodeAddressCheck = actions.onOpenNodeAddressCheck,
                onOpenTlsFallback = { showTlsFallback = true },
                onOpenPastReplays = actions.onOpenPastReplays,
            ),
        pcapRecording = pcapRecording,
        onTogglePcapRecording = actions.onTogglePcapRecording,
        header = header,
    )
}

private fun DiagnosticsScreenActions.toDiagnosticsShareActions(): DiagnosticsShareActions =
    DiagnosticsShareActions(
        onShareSummary = onShareSummary,
        onShareArchive = onShareArchive,
        onSaveArchive = onSaveArchive,
        onSaveLogs = onSaveLogs,
        onOpenLogs = onOpenLogs,
    )

private fun DiagnosticsScreenActions.toDiagnosticsDpiToolActions(): DiagnosticsDpiToolActions =
    DiagnosticsDpiToolActions(
        onRunDnsIntegrityCheck = onRunDnsIntegrityCheck,
        onRunDnsAvailabilitySurvey = onRunDnsAvailabilitySurvey,
        onRunDomainReachabilityScan = onRunDomainReachabilityScan,
        onRunCompressionProbe = onRunCompressionProbe,
        onOpenSelectiveMatrix = onOpenSelectiveMatrix,
        onCacheIpv4WhitelistSubnets = onCacheIpv4WhitelistSubnets,
        onCheckIpv4WhitelistSubnets = onCheckIpv4WhitelistSubnets,
        onSaveIpv4WhitelistCsv = onSaveIpv4WhitelistCsv,
        onRunTcp16FatHeaderProbe = onRunTcp16FatHeaderProbe,
        onRunAllowlistSniFinder = onRunAllowlistSniFinder,
        onRunPluggableTransportProbe = onRunPluggableTransportProbe,
        onRunByohCompatibilityCheck = onRunByohCompatibilityCheck,
        onRunRknBlockDiagnosis = onRunRknBlockDiagnosis,
        onRknSelfInfoEnabledChange = onRknSelfInfoEnabledChange,
        onCompressionProbeZstdEnabledChange = onCompressionProbeZstdEnabledChange,
        onByohDstIpChange = onByohDstIpChange,
        onByohUrlPathChange = onByohUrlPathChange,
        onByohSyntheticFixtureEnabledChange = onByohSyntheticFixtureEnabledChange,
        onDpiSuiteProbeEnabledChange = onDpiSuiteProbeEnabledChange,
        onDpiSuiteCustomDomainsChange = onDpiSuiteCustomDomainsChange,
        onDpiSuiteConcurrencyDelta = onDpiSuiteConcurrencyDelta,
        onRunDpiProbeSuite = onRunDpiProbeSuite,
        onCancelDpiProbeSuite = onCancelDpiProbeSuite,
    )

@Composable
private fun DiagnosticsScreenDialogs(
    uiState: DiagnosticsScreenUiState,
    actions: DiagnosticsScreenActions,
    expertMode: Boolean,
    twoPane: Boolean,
) {
    if (!twoPane) {
        DiagnosticsDetailSheets(diagnosticsDetails(uiState, actions, expertMode))
    }
    uiState.scan.hiddenProbeConflictDialog?.let { dialogState ->
        HiddenProbeConflictDialog(dialogState.profileName, actions)
    }
    uiState.scan.sensitiveProfileConsentDialog?.let { dialogState ->
        SensitiveProfileConsentDialog(dialogState.profileName, actions)
    }
}

@Composable
private fun HiddenProbeConflictDialog(
    profileName: String,
    actions: DiagnosticsScreenActions,
) {
    RipDpiDialog(
        onDismissRequest = actions.onDismissHiddenProbeConflictDialog,
        title = stringResource(R.string.diagnostics_hidden_probe_conflict_title),
        dialogTestTag = RipDpiTestTags.DiagnosticsHiddenProbeConflictDialog,
        dismissAction =
            RipDpiDialogAction(
                label = stringResource(R.string.diagnostics_hidden_probe_wait_action),
                onClick = actions.onWaitForHiddenProbeAndRun,
                testTag = RipDpiTestTags.DiagnosticsHiddenProbeConflictWait,
            ),
        confirmAction =
            RipDpiDialogAction(
                label = stringResource(R.string.diagnostics_hidden_probe_cancel_and_run_action),
                onClick = actions.onCancelHiddenProbeAndRun,
                testTag = RipDpiTestTags.DiagnosticsHiddenProbeConflictCancelAndRun,
            ),
        visuals =
            RipDpiDialogVisuals(
                message = stringResource(R.string.diagnostics_hidden_probe_conflict_body_format, profileName),
                tone = RipDpiDialogTone.Info,
            ),
    ) {
        RipDpiButton(
            text = stringResource(R.string.diagnostics_hidden_probe_dismiss_action),
            onClick = actions.onDismissHiddenProbeConflictDialog,
            variant = RipDpiButtonVariant.Ghost,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .ripDpiTestTag(RipDpiTestTags.DiagnosticsHiddenProbeConflictDismiss),
        )
    }
}

@Composable
private fun SensitiveProfileConsentDialog(
    profileName: String,
    actions: DiagnosticsScreenActions,
) {
    RipDpiDialog(
        onDismissRequest = actions.onDismissSensitiveProfileConsentDialog,
        title = stringResource(R.string.diagnostics_sensitive_profile_consent_title),
        dialogTestTag = RipDpiTestTags.DiagnosticsSensitiveProfileConsentDialog,
        dismissAction =
            RipDpiDialogAction(
                label = stringResource(R.string.diagnostics_sensitive_profile_consent_dismiss),
                onClick = actions.onDismissSensitiveProfileConsentDialog,
                testTag = RipDpiTestTags.DiagnosticsSensitiveProfileConsentDismiss,
            ),
        confirmAction =
            RipDpiDialogAction(
                label = stringResource(R.string.diagnostics_sensitive_profile_consent_confirm),
                onClick = actions.onConfirmSensitiveProfileRun,
                testTag = RipDpiTestTags.DiagnosticsSensitiveProfileConsentConfirm,
            ),
        visuals =
            RipDpiDialogVisuals(
                message = stringResource(R.string.diagnostics_sensitive_profile_consent_body_format, profileName),
                tone = RipDpiDialogTone.Info,
            ),
    )
}

@Preview(showBackground = true, name = "Dashboard — idle")
@Composable
private fun previewDiagnosticsScreenIdle() {
    RipDpiTheme {
        DiagnosticsScreen(
            uiState = DiagnosticsScreenUiState(),
            pagerState = rememberPagerState(pageCount = { DiagnosticsSection.entries.size }),
        )
    }
}

@Preview(showBackground = true, name = "Scan tab — idle")
@Composable
private fun previewDiagnosticsScreenScanTab() {
    RipDpiTheme {
        DiagnosticsScreen(
            uiState = DiagnosticsScreenUiState(selectedSection = DiagnosticsSection.Scan),
            pagerState =
                rememberPagerState(
                    initialPage = 1,
                    pageCount = { DiagnosticsSection.entries.size },
                ),
        )
    }
}
