package com.poyka.ripdpi.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.ui.components.navigation.rememberListDetailTwoPane
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.SettingsGraph
import com.poyka.ripdpi.ui.navigation.distributionSettingsDetails
import com.poyka.ripdpi.ui.screens.settings.main.SettingsViewModel
import com.poyka.ripdpi.ui.screens.settings.preferences.LocalSelectedSettingsDetail
import com.poyka.ripdpi.ui.screens.settings.preferences.SettingsRoute
import com.poyka.ripdpi.ui.screens.status.MainViewModel

/** Settings destinations that open in the detail pane beside the Settings list on wide windows. */
internal val settingsDetailRoutes: List<Route> =
    listOf(
        Route.AdvancedSettings,
        Route.DomainBypassList,
        Route.Routes,
        Route.SplitTunnel,
        Route.DataTransparency,
        Route.AppCustomization,
        Route.DetectionCheck,
        Route.About,
        Route.BackupRestore,
    ) + distributionSettingsDetails.map { it.route }

/** The Settings list-detail pair on the back stack; [selected] is null while Settings itself is current. */
internal data class SettingsListDetail(
    val selected: Route?,
)

/**
 * Returns the list-detail pair when [current] is Settings, or a Settings detail opened from the
 * Settings list ([previous] is Settings). Deep links and launch routes that open a detail directly
 * have no Settings entry below them, so they keep the one-pane layout.
 */
internal fun settingsListDetail(
    current: NavDestination?,
    previous: NavDestination?,
): SettingsListDetail? =
    when {
        current == null -> null
        current.hasRoute<Route.Settings>() -> SettingsListDetail(selected = null)
        previous?.hasRoute<Route.Settings>() != true -> null
        else -> settingsDetailRoutes.firstOrNull { current.hasRoute(it::class) }?.let(::SettingsListDetail)
    }

/** The pair to lay out side by side for [entry]: only on expanded and wider windows, else null for one pane. */
@Composable
internal fun NavHostController.settingsListDetailFor(entry: NavBackStackEntry?): SettingsListDetail? {
    val previous = remember(entry) { previousBackStackEntry?.destination }
    val twoPane = rememberListDetailTwoPane()
    return settingsListDetail(entry?.destination, previous)
        ?.takeIf { twoPane }
}

/** Opens a Settings detail; selecting another item beside the list replaces the detail instead of stacking it. */
internal fun <T : Route> NavHostController.navigateSettingsDetail(route: T) {
    // The row of the open detail is a no-op; replacing it would recreate the detail and drop un-applied input.
    if (currentDestination?.hasRoute(route::class) == true) return
    navigate(route) {
        popUpTo<Route.Settings>()
        launchSingleTop = true
    }
}

/** The Settings list shown in the list pane beside a Settings detail. */
@Composable
internal fun SettingsListPane(
    navController: NavHostController,
    selected: Route?,
    actions: RipDpiNavHostActions,
    mainViewModel: MainViewModel,
    permissionSummary: PermissionSummaryUiState,
) {
    // The graph entry leaves the back stack before the pane finishes its exit; show nothing then.
    val settingsGraphEntry = runCatching { navController.getBackStackEntry<SettingsGraph>() }.getOrNull() ?: return
    CompositionLocalProvider(LocalSelectedSettingsDetail provides selected) {
        SettingsHomeRoute(navController, settingsGraphEntry, actions, mainViewModel, permissionSummary)
    }
}

@Composable
internal fun SettingsHomeRoute(
    navController: NavHostController,
    settingsGraphEntry: NavBackStackEntry,
    actions: RipDpiNavHostActions,
    mainViewModel: MainViewModel,
    permissionSummary: PermissionSummaryUiState,
) {
    val settingsViewModel: SettingsViewModel = hiltViewModel(settingsGraphEntry)
    SettingsRoute(
        onOpenAdvancedSettings = { navController.navigateSettingsDetail(Route.AdvancedSettings) },
        onOpenCustomization = { navController.navigateSettingsDetail(Route.AppCustomization) },
        onOpenAbout = { navController.navigateSettingsDetail(Route.About) },
        onOpenDataTransparency = { navController.navigateSettingsDetail(Route.DataTransparency) },
        onOpenDetectionCheck = { navController.navigateSettingsDetail(Route.DetectionCheck) },
        onOpenDomainBypass = { navController.navigateSettingsDetail(Route.DomainBypassList) },
        onOpenRoutingRules = { navController.navigateSettingsDetail(Route.Routes) },
        onOpenSplitTunnel = { navController.navigateSettingsDetail(Route.SplitTunnel) },
        onOpenDistributionSettingsDetail = { navController.navigateSettingsDetail(it) },
        onOpenBackupRestore = { navController.navigateSettingsDetail(Route.BackupRestore) },
        onOpenLogs = { navController.navigate(Route.Logs) { launchSingleTop = true } },
        onShareDebugBundle = actions.onShareDebugBundle,
        permissionSummary = permissionSummary,
        onRepairPermission = actions.onRepairPermission,
        onOpenVpnPermissionDialog = { mainViewModel.onRepairPermissionRequested(PermissionKind.VpnConsent) },
        onDismissBackgroundGuidance = mainViewModel::onDismissBackgroundGuidance,
        viewModel = settingsViewModel,
    )
}
