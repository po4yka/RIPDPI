package com.poyka.ripdpi.ui.screens.status

import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.activities.MainViewModel
import com.poyka.ripdpi.platform.launchSettingsIntents

@Composable
fun StatusRoute(
    modifier: Modifier = Modifier,
    onOpenDiagnostics: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenConnectionHealth: () -> Unit,
    onOpenLogs: () -> Unit = {},
    onOpenSubscriptionStatus: () -> Unit = {},
    onOpenAdvancedSettings: () -> Unit,
    onOpenModeEditor: () -> Unit,
    onOpenOwnedStackBrowser: (String) -> Unit,
    onOpenLocalBypassConfig: () -> Unit,
    onOpenVpnConfig: () -> Unit,
    viewModel: MainViewModel,
    onAddServer: (() -> Unit)? = null,
    pauseViewModel: com.poyka.ripdpi.ui.screens.status.StatusPauseViewModel =
        androidx.hilt.lifecycle.viewmodel.compose
            .hiltViewModel(),
) {
    val context = LocalContext.current
    val pause = pauseViewModel.uiState.collectAsStateWithLifecycle().value
    val uiState = viewModel.uiState.collectAsStateWithLifecycle().value
    val homeDiagnostics = viewModel.homeDiagnosticsUiState.collectAsStateWithLifecycle().value
    val homeDiagnosticCard = viewModel.homeDiagnosticCard.collectAsStateWithLifecycle().value
    val subscriptionExpiry = viewModel.subscriptionExpiryUiState.collectAsStateWithLifecycle().value
    val modesDisclosure = viewModel.statusModesDisclosure
    val modesExpanded = modesDisclosure.expanded.collectAsStateWithLifecycle().value
    StatusScreen(
        uiState = uiState,
        pause = pause,
        onPause = pauseViewModel::pause,
        onResumePause = pauseViewModel::resume,
        onStopPause = pauseViewModel::stop,
        initialModesExpanded = modesExpanded,
        onModesExpandedChange = remember(viewModel) { modesDisclosure::onExpandedChange },
        homeDiagnostics = homeDiagnostics,
        diagnosticCard = homeDiagnosticCard,
        subscriptionExpiry = subscriptionExpiry,
        modifier = modifier,
        onToggleConnection = remember(viewModel) { { viewModel.onPrimaryConnectionAction() } },
        onDiagnosticRun = remember(viewModel) { viewModel::onRunHomeQuickAnalysis },
        onRunFullDiagnosticRun = remember(viewModel) { viewModel::onRunHomeFullAnalysis },
        onCancelDiagnosticRun = remember(viewModel) { viewModel::onCancelHomeAnalysis },
        onBypassCardClick = onOpenLocalBypassConfig,
        onVpnCardClick = onOpenVpnConfig,
        onDiagnosticCardClick = onOpenDiagnostics,
        onReconnectConfiguration = viewModel.onReconnectSavedConfiguration,
        onCancelConfigurationReconnect = viewModel.onCancelConfigurationReconnect,
        onOpenDiagnostics = onOpenDiagnostics,
        onOpenHistory = onOpenHistory,
        onOpenLogs = onOpenLogs,
        onOpenConnectionHealth = onOpenConnectionHealth,
        onOpenSubscriptionStatus = onOpenSubscriptionStatus,
        onOpenAdvancedSettings = onOpenAdvancedSettings,
        onOpenModeEditor = onOpenModeEditor,
        onOpenOwnedStackBrowser = onOpenOwnedStackBrowser,
        onRepairPermission = { kind -> viewModel.onRepairPermissionRequested(kind, resumeLocalNetworkAction = true) },
        onOpenVpnPermissionDialog = remember(viewModel) { viewModel::onOpenVpnPermissionRequested },
        onAddServer = onAddServer,
        onCaptivePortalSignIn = {
            launchSettingsIntents(
                context,
                listOf(Intent(Settings.ACTION_WIRELESS_SETTINGS), Intent(Settings.ACTION_SETTINGS)),
            )
        },
        onTogglePcapRecording = remember(viewModel) { viewModel::onToggleHomePcapRecording },
        onDismissBatteryBanner = remember(viewModel) { viewModel::onDismissBatteryBanner },
        onDismissBackgroundGuidance = remember(viewModel) { viewModel::onDismissBackgroundGuidance },
        onShareAnalysis = remember(viewModel) { viewModel.onShareHomeAnalysis },
        onDismissAnalysisSheet = remember(viewModel) { viewModel.dismissHomeAnalysisSheet },
        onDismissVerificationSheet = remember(viewModel) { viewModel.dismissHomeVerificationSheet },
    )
}
