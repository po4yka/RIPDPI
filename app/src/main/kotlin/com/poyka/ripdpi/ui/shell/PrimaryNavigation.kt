package com.poyka.ripdpi.ui.shell

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.navDeepLink
import androidx.navigation.toRoute
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screens.connection.profiles.ProfileUtilityRoute
import com.poyka.ripdpi.ui.screens.connection.subscription.SubscriptionFailoverRoute
import com.poyka.ripdpi.ui.screens.connection.subscription.SubscriptionStatusRoute
import com.poyka.ripdpi.ui.screens.diagnostics.DiagnosticsRoute
import com.poyka.ripdpi.ui.screens.diagnostics.DiagnosticsRouteCallbacks
import com.poyka.ripdpi.ui.screens.diagnostics.history.HistoryRoute
import com.poyka.ripdpi.ui.screens.diagnostics.logs.LogsRoute
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsViewModel
import com.poyka.ripdpi.ui.screens.diagnostics.tools.pcap.PcapCaptureViewModel
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tuner.StrategyTunerRoute
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tuner.StrategyTunerTopBarAction
import com.poyka.ripdpi.ui.screens.onboarding.OnboardingRoute
import com.poyka.ripdpi.ui.screens.settings.permissions.BiometricPromptRoute
import com.poyka.ripdpi.ui.screens.status.MainViewModel
import com.poyka.ripdpi.ui.screens.status.StatusRoute
import com.poyka.ripdpi.ui.screens.status.health.ConnectionHealthRoute
import com.poyka.ripdpi.ui.screens.status.pause.StatusPauseViewModel

internal fun NavGraphBuilder.addPrimaryRoutes(
    navController: NavHostController,
    actions: RipDpiNavHostActions,
    mainViewModel: MainViewModel,
    pauseViewModel: StatusPauseViewModel,
    diagnosticsInitialSection: DiagnosticsSection?,
    onDiagnosticsInitialSectionChanged: (DiagnosticsSection?) -> Unit,
) {
    composable<Route.Onboarding> {
        OnboardingRoute(
            // Completion sets the first-launch flag, which changes the start destination, and the activity then
            // replaces this whole host under the hand-off veil. A navigation here would show the main screen's
            // bar, and with app lock the main screen itself, before that replacement.
            onComplete = {},
            onOpenAdvancedDns = { navController.navigate(Route.DnsSettings) },
            onOpenRoute = { destination -> navController.navigate(destination) },
            onImport = navController::navigateImport,
            savedServers = LocalSavedServerCount.current ?: 0,
        )
    }
    addHomeRoute(navController, mainViewModel, pauseViewModel, onDiagnosticsInitialSectionChanged)
    composable<Route.Diagnostics>(
        deepLinks = listOf(navDeepLink { uriPattern = "$DeepLinkScheme://diagnostics" }),
    ) { backStackEntry ->
        val route = backStackEntry.toRoute<Route.Diagnostics>()
        val diagnosticsViewModel: DiagnosticsViewModel = hiltViewModel()
        val pcapCaptureViewModel: PcapCaptureViewModel = hiltViewModel()
        val diagnosticsHomeState by mainViewModel.uiState.collectAsStateWithLifecycle()
        DiagnosticsRoute(
            callbacks =
                diagnosticsRouteCallbacks(
                    navController = navController,
                    actions = actions,
                    mainViewModel = mainViewModel,
                    onDiagnosticsInitialSectionChanged = onDiagnosticsInitialSectionChanged,
                ),
            initialSection = diagnosticsInitialSection ?: DiagnosticsSection.Scan.takeIf { route.autoStartScan },
            viewModel = diagnosticsViewModel,
            pcapCaptureViewModel = pcapCaptureViewModel,
            homeDiagnostics = diagnosticsHomeState.homeDiagnostics,
            topBarExtraActions = {
                StrategyTunerTopBarAction(
                    onOpen = { navController.navigate(Route.StrategyTuner) { launchSingleTop = true } },
                )
            },
        )
    }
    composable<Route.History> {
        HistoryRoute(
            onBack = { navController.popBackStack() },
            onOpenConnection = {
                navController.navigateToConnectionFromHistory()
            },
            onOpenDiagnostics = {
                onDiagnosticsInitialSectionChanged(DiagnosticsSection.Scan)
                navController.navigateToDiagnosticsFromHistory()
            },
        )
    }
    composable<Route.Logs> {
        LogsRoute(
            onBack = { navController.popBackStack() },
            onSaveLogs = actions.onSaveLogs,
            onShareSupportBundle = actions.onShareDebugBundle,
        )
    }
    composable<Route.ConnectionHealth> {
        ConnectionHealthRoute(onBack = { navController.popBackStack() })
    }
    addSubscriptionFailoverRoute(navController)
    addSubscriptionStatusRoute(navController)
    addProfileUtilityRoute(navController)
    composable<Route.StrategyTuner> {
        StrategyTunerRoute(onBack = { navController.popBackStack() })
    }
    composable<Route.BiometricPrompt> {
        BiometricPromptRoute(
            onAuthenticated = {
                mainViewModel.appLock.onAuthenticated()
                navController.navigate(Route.Status) {
                    popUpTo<Route.BiometricPrompt> { inclusive = true }
                    launchSingleTop = true
                }
            },
        )
    }
}

private fun NavGraphBuilder.addHomeRoute(
    navController: NavHostController,
    mainViewModel: MainViewModel,
    pauseViewModel: StatusPauseViewModel,
    onDiagnosticsInitialSectionChanged: (DiagnosticsSection?) -> Unit,
) {
    composable<Route.Status>(
        deepLinks = listOf(navDeepLink { uriPattern = "$DeepLinkScheme://connect" }),
    ) {
        StatusRoute(
            onAddServer =
                { navController.navigateConnectionSubRoute(Route.ConnectionAddServer) }
                    .takeIf { LocalSavedServerCount.current == 0 },
            onOpenDiagnostics = {
                onDiagnosticsInitialSectionChanged(DiagnosticsSection.Scan)
                navController.navigate(Route.Diagnostics()) {
                    launchSingleTop = true
                    restoreState = true
                }
            },
            onOpenHistory = { navController.navigate(Route.History) { launchSingleTop = true } },
            onOpenLogs = { navController.navigate(Route.Logs) { launchSingleTop = true } },
            onOpenConnectionHealth = { navController.navigate(Route.ConnectionHealth) { launchSingleTop = true } },
            onOpenSubscriptionStatus = { navController.navigate(Route.SubscriptionStatus) { launchSingleTop = true } },
            onOpenAdvancedSettings = { navController.navigate(Route.AdvancedSettings) },
            onOpenModeEditor = { navController.navigate(Route.ModeEditor) },
            onOpenOwnedStackBrowser = { url -> navController.navigate(Route.OwnedStackBrowser(initialUrl = url)) },
            onOpenLocalBypassConfig = { navController.navigateConnectionSubRoute(Route.ConnectionDirect) },
            onOpenVpnConfig = { navController.navigateConnectionSubRoute(Route.ConnectionRelay) },
            viewModel = mainViewModel,
            pauseViewModel = pauseViewModel,
        )
    }
}

private fun NavGraphBuilder.addSubscriptionFailoverRoute(navController: NavHostController) {
    composable<Route.SubscriptionFailover>(
        deepLinks = listOf(navDeepLink { uriPattern = "$DeepLinkScheme://subscription-failover" }),
    ) {
        SubscriptionFailoverRoute(
            onBack = { navController.popBackStack() },
            onAddSubscription = { navController.navigate(Route.SubscriptionAdd) { launchSingleTop = true } },
        )
    }
}

private fun NavGraphBuilder.addSubscriptionStatusRoute(navController: NavHostController) {
    composable<Route.SubscriptionStatus> {
        SubscriptionStatusRoute(
            onBack = { navController.popBackStack() },
            onAddSubscription = { navController.navigate(Route.SubscriptionAdd) { launchSingleTop = true } },
        )
    }
}

private fun NavGraphBuilder.addProfileUtilityRoute(navController: NavHostController) {
    composable<Route.ProfileUtility> {
        ProfileUtilityRoute(
            onBack = { navController.popBackStack() },
            onImportProfile = { navController.navigateConnectionSubRoute(Route.ConnectionAddServer) },
        )
    }
}

private fun diagnosticsRouteCallbacks(
    navController: NavHostController,
    actions: RipDpiNavHostActions,
    mainViewModel: MainViewModel,
    onDiagnosticsInitialSectionChanged: (DiagnosticsSection?) -> Unit,
): DiagnosticsRouteCallbacks =
    DiagnosticsRouteCallbacks(
        onPrepareExport = actions.onPrepareDiagnosticsExport,
        onShareText = actions.onShareText,
        onSaveLogs = actions.onSaveLogs,
        onOpenLogs = { navController.navigate(Route.Logs) { launchSingleTop = true } },
        onOpenConnectionHealth = { navController.navigate(Route.ConnectionHealth) { launchSingleTop = true } },
        onOpenAdvancedSettings = { navController.navigate(Route.AdvancedSettings) },
        onOpenDnsSettings = { navController.navigate(Route.DnsSettings) },
        onOpenDetectionCheck = { navController.navigate(Route.DetectionCheck) },
        onRequestVpnPermission = { mainViewModel.onRepairPermissionRequested(PermissionKind.VpnConsent) },
        onRequestLocalNetworkPermission = { mainViewModel.onRepairPermissionRequested(PermissionKind.LocalNetwork) },
        onOpenHistory = { navController.navigate(Route.History) { launchSingleTop = true } },
        onOpenModeEditor = { navController.navigate(Route.ModeEditor) },
        onOpenOwnedStackBrowser = { url -> navController.navigate(Route.OwnedStackBrowser(initialUrl = url)) },
        onOpenPcapCaptureList = { navController.navigate(Route.PcapCaptureList) },
        onOpenNodeAddressCheck = { navController.navigate(Route.NodeAddressCheck) },
        onOpenPastReplays = { navController.navigate(Route.ReplayHistory) },
        onReplayProbe = { route -> navController.navigate(route) },
        onInitialSectionHandled = { onDiagnosticsInitialSectionChanged(null) },
        onCancelHomeAnalysis = mainViewModel::onCancelHomeAnalysis,
        onCheckNetwork = mainViewModel::onRunHomeQuickAnalysis,
        onStartVerifiedVpn = mainViewModel::onStartVerifiedVpn,
        onDismissVerification = mainViewModel.dismissHomeVerificationSheet,
    )

internal val LocalSavedServerCount = compositionLocalOf<Int?> { null }
