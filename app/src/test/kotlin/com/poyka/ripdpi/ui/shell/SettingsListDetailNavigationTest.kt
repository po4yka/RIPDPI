package com.poyka.ripdpi.ui.shell

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.createGraph
import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.ui.components.navigation.LocalShownBesideList
import com.poyka.ripdpi.ui.components.navigation.RipDpiListDetailLayout
import com.poyka.ripdpi.ui.components.navigation.RipDpiTopAppBar
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.SettingsGraph
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.settings.preferences.LocalSelectedSettingsDetail
import com.poyka.ripdpi.ui.screens.settings.preferences.SettingsDetailPlaceholder
import com.poyka.ripdpi.ui.screens.settings.preferences.SettingsScreen
import com.poyka.ripdpi.ui.screens.settings.preferences.SettingsScreenActions
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SettingsListDetailNavigationTest {
    @get:Rule val composeRule = createComposeRule()

    private lateinit var navController: NavHostController
    private lateinit var backDispatcher: OnBackPressedDispatcher

    private val settingsScreen = RipDpiTestTags.screen(Route.Settings)

    @Test
    @Config(qualifiers = "w1300dp-h900dp")
    fun expandedWindowShowsTheListBesideTheSelectedDetail() {
        showSettingsGraph()

        composeRule.onNodeWithTag(settingsScreen).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.SettingsDetailPlaceholder).assertExists()

        clickSettingsRow(RipDpiTestTags.SettingsCustomization)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(settingsScreen).assertExists()
        composeRule.onNodeWithTag(DNS_TAG).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.SettingsCustomization).assertIsSelected()
        composeRule.onNode(hasContentDescription(BACK_LABEL)).assertDoesNotExist()

        // Another item replaces the detail; back then leaves the detail, not the previous item.
        clickSettingsRow(RipDpiTestTags.SettingsDataTransparency)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(STATUS_TAG).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.SettingsDataTransparency).assertIsSelected()

        composeRule.runOnIdle { backDispatcher.onBackPressed() }
        composeRule.runOnIdle { assertTrue(currentIs<Route.Settings>()) }
        composeRule.onNodeWithTag(settingsScreen).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.SettingsDetailPlaceholder).assertExists()
    }

    @Test
    @Config(qualifiers = "w1300dp-h900dp")
    fun selectingTheOpenDetailAgainKeepsTheSameEntry() {
        showSettingsGraph()
        clickSettingsRow(RipDpiTestTags.SettingsCustomization)
        composeRule.waitForIdle()
        val openEntryId = composeRule.runOnIdle { requireNotNull(navController.currentBackStackEntry).id }

        clickSettingsRow(RipDpiTestTags.SettingsCustomization)
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(openEntryId, requireNotNull(navController.currentBackStackEntry).id)
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun compactWindowShowsOnePaneAndSelectingNavigates() {
        showSettingsGraph()

        composeRule.onNodeWithTag(settingsScreen).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.SettingsDetailPlaceholder).assertDoesNotExist()

        clickSettingsRow(RipDpiTestTags.SettingsCustomization)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(DNS_TAG).assertExists()
        composeRule.onNodeWithTag(settingsScreen).assertDoesNotExist()
        composeRule.onNode(hasContentDescription(BACK_LABEL)).assertExists()

        composeRule.runOnIdle { backDispatcher.onBackPressed() }
        composeRule.runOnIdle { assertTrue(currentIs<Route.Settings>()) }
        composeRule.onNodeWithTag(settingsScreen).assertExists()
        composeRule.onNodeWithTag(DNS_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1300dp-h900dp")
    fun detailOpenedDirectlyKeepsOnePaneOnExpandedWindows() {
        showSettingsGraph()

        // A launch route or deep link has no Settings entry below the detail.
        composeRule.runOnIdle {
            navController.navigate(Route.AppCustomization) { popUpTo<Route.Settings> { inclusive = true } }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(DNS_TAG).assertExists()
        composeRule.onNodeWithTag(settingsScreen).assertDoesNotExist()
        composeRule.onNode(hasContentDescription(BACK_LABEL)).assertExists()
    }

    @Test
    fun rootSettingsDestinationIsAvailableInExtendedDistributions() {
        showSettingsGraph()

        composeRule.runOnIdle {
            val graph =
                navController.createGraph(startDestination = Route.Settings) {
                    composable<Route.Settings> {}
                    addDistributionSettingsRoutes(navController)
                }
            val destination = graph.findNode("com.poyka.ripdpi.ui.navigation.Route.RootModeStrategies")
            val extendedDistribution = BuildConfig.DISTRIBUTION_CHANNEL != "play"
            val expected = "root_mode_strategies".takeIf { extendedDistribution }

            assertEquals(extendedDistribution, destination != null)
            assertEquals(expected, destination?.stableRouteKey())
            assertEquals(
                expected,
                settingsListDetail(destination, graph.findNode(Route.Settings::class))?.selected?.stableRoute,
            )
        }
    }

    private inline fun <reified T : Any> currentIs(): Boolean =
        requireNotNull(navController.currentDestination).hasRoute<T>()

    private fun showSettingsGraph() {
        composeRule.setContent {
            RipDpiTheme {
                backDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                navController = rememberNavController()
                val entry by navController.currentBackStackEntryAsState()
                val listDetail = navController.settingsListDetailFor(entry)
                // Same wiring as RipDpiNavHost, with the Settings list and details as plain screens.
                RipDpiListDetailLayout(
                    showList = listDetail != null,
                    listPane = {
                        CompositionLocalProvider(LocalSelectedSettingsDetail provides listDetail?.selected) {
                            SettingsList(navController)
                        }
                    },
                    detailPane = {
                        NavHost(navController = navController, startDestination = SettingsGraph) {
                            navigation<SettingsGraph>(startDestination = Route.Settings) {
                                composable<Route.Settings> {
                                    if (LocalShownBesideList.current) {
                                        SettingsDetailPlaceholder()
                                    } else {
                                        SettingsList(navController)
                                    }
                                }
                                composable<Route.AppCustomization> { DetailScreen(DNS_TAG, navController) }
                                composable<Route.DataTransparency> { DetailScreen(STATUS_TAG, navController) }
                            }
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun SettingsList(navController: NavHostController) {
        SettingsScreen(
            uiState = SettingsUiState(),
            actions = listActions(navController),
            permissionSummary = PermissionSummaryUiState(),
        )
    }

    @Composable
    private fun DetailScreen(
        tag: String,
        navController: NavHostController,
    ) {
        Column(Modifier.fillMaxSize().testTag(tag)) {
            RipDpiTopAppBar(
                title = tag,
                navigationIcon = RipDpiIcons.Back,
                onNavigationClick = { navController.popBackStack() },
                navigationContentDescription = BACK_LABEL,
            )
        }
    }

    private fun listActions(navController: NavHostController): SettingsScreenActions =
        SettingsScreenActions(
            onOpenAdvancedSettings = {},
            onOpenCustomization = { navController.navigateSettingsDetail(Route.AppCustomization) },
            onOpenAbout = {},
            onOpenDataTransparency = { navController.navigateSettingsDetail(Route.DataTransparency) },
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

    private companion object {
        const val DNS_TAG = "settings-detail-dns"
        const val STATUS_TAG = "settings-detail-status"
        const val BACK_LABEL = "test-back"
    }

    private fun clickSettingsRow(tag: String) {
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
        composeRule.onNodeWithTag(tag).performClick()
    }
}
