package com.poyka.ripdpi.ui.screens.status

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.poyka.ripdpi.platform.permissions.BackgroundGuidanceUiState
import com.poyka.ripdpi.platform.permissions.PermissionIssueUiState
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionRecovery
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.home.HardKillSwitchUiState
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.feature.home.StatusMode
import com.poyka.ripdpi.ui.feature.home.StatusModeCardUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.toImmutableList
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
class StatusScreenSetupHealthTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `retry prompt repairs the requested permission without opening vpn consent`() {
        var kind by mutableStateOf(PermissionKind.Notifications)
        val repairedKinds = mutableListOf<PermissionKind>()
        var vpnDialogs = 0
        composeRule.setContent {
            RipDpiTheme {
                StatusScreen(
                    uiState =
                        MainUiState(
                            permissionSummary =
                                PermissionSummaryUiState(
                                    issue =
                                        PermissionIssueUiState(
                                            kind = kind,
                                            title = "Permission needed",
                                            message = "Allow this permission before continuing.",
                                            recovery = PermissionRecovery.RetryPrompt,
                                            actionLabel = "Allow",
                                            blocking = true,
                                        ),
                                ),
                        ),
                    onToggleConnection = {},
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onRepairPermission = { repairedKinds += it },
                    onOpenVpnPermissionDialog = { vpnDialogs++ },
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.StatusAdvisoryPrimaryAction).performClick()
        composeRule.runOnIdle { kind = PermissionKind.LocalNetwork }
        composeRule.onNodeWithTag(RipDpiTestTags.StatusAdvisoryPrimaryAction).performClick()

        assertEquals(listOf(PermissionKind.Notifications, PermissionKind.LocalNetwork), repairedKinds)
        assertEquals(0, vpnDialogs)
    }

    @Test
    fun `lockdown setup health only appears when vpn is active and opens vpn settings`() {
        var repairedKind: PermissionKind? = null
        composeRule.setContent {
            RipDpiTheme {
                StatusScreen(
                    uiState =
                        MainUiState(
                            modeCards = modeCards(activeMode = StatusMode.RemoteVpn),
                            hardKillSwitch = hardKillSwitchWarning(),
                        ),
                    onToggleConnection = {},
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onRepairPermission = { repairedKind = it },
                    onOpenVpnPermissionDialog = {},
                )
            }
        }

        composeRule.onAllNodesWithTag(RipDpiTestTags.StatusHardKillSwitchBanner).assertCountEquals(0)
        composeRule
            .onNodeWithTag(RipDpiTestTags.StatusAdvisoryPrimaryAction)
            .performScrollTo()
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()

        assertEquals(PermissionKind.VpnLockdown, repairedKind)
    }

    /**
     * An inactive VPN is when this advisory is most actionable: the user can
     * still turn lockdown on before bringing the tunnel up. Gating it on an
     * active VPN card withheld it there, and in the post-failure state too.
     */
    @Test
    fun `lockdown setup health stays reachable while vpn is inactive`() {
        var repairedKind: PermissionKind? = null
        composeRule.setContent {
            RipDpiTheme {
                StatusScreen(
                    uiState = MainUiState(hardKillSwitch = hardKillSwitchWarning()),
                    onToggleConnection = {},
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onRepairPermission = { repairedKind = it },
                    onOpenVpnPermissionDialog = {},
                )
            }
        }

        composeRule.onAllNodesWithTag(RipDpiTestTags.StatusHardKillSwitchBanner).assertCountEquals(0)
        composeRule
            .onNodeWithTag(RipDpiTestTags.StatusAdvisoryPrimaryAction)
            .performScrollTo()
            .assertIsDisplayed()
            .assertHasClickAction()
            .performClick()

        assertEquals(PermissionKind.VpnLockdown, repairedKind)
    }

    @Test
    fun backgroundGuidanceAndBatteryRecommendationUseSetupHealthRow() {
        composeRule.setContent {
            RipDpiTheme {
                StatusScreen(
                    uiState = uiStateWithBothBanners(),
                    onToggleConnection = {},
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onRepairPermission = {},
                    onOpenVpnPermissionDialog = {},
                )
            }
        }

        composeRule.onAllNodesWithTag(RipDpiTestTags.StatusPermissionRecommendationBanner).assertCountEquals(0)
        composeRule.onAllNodesWithTag(RipDpiTestTags.StatusBackgroundGuidanceBanner).assertCountEquals(0)
        composeRule
            .onNodeWithTag(RipDpiTestTags.StatusAdvisoryMore)
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.StatusSetupHealthDetails).assertIsDisplayed()
        // Both items offer a "Review" action once the card is expanded.
        composeRule.onAllNodesWithText("Review").assertCountEquals(2)
        composeRule.onAllNodesWithText("Review the Doze exemption.").assertCountEquals(0)
    }

    @Test
    fun `setup health has no warning banner dismiss button`() {
        composeRule.setContent {
            RipDpiTheme {
                StatusScreen(
                    uiState = uiStateWithBothBanners(),
                    onToggleConnection = {},
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onRepairPermission = {},
                    onOpenVpnPermissionDialog = {},
                    onDismissBatteryBanner = {},
                    onDismissBackgroundGuidance = {},
                )
            }
        }

        composeRule.onAllNodesWithTag(RipDpiTestTags.StatusPermissionRecommendationBanner).assertCountEquals(0)
        composeRule.onAllNodesWithTag(RipDpiTestTags.WarningBannerDismiss).assertCountEquals(0)
        composeRule.onNodeWithTag(RipDpiTestTags.StatusAdvisoryCard).assertIsDisplayed()
    }

    @Test
    fun `clicking battery setup health action invokes callback`() {
        var dismissed = false
        composeRule.setContent {
            RipDpiTheme {
                StatusScreen(
                    uiState =
                        MainUiState(
                            permissionSummary =
                                PermissionSummaryUiState(
                                    recommendedIssue = batteryOptimizationIssue(),
                                ),
                        ),
                    onToggleConnection = {},
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onRepairPermission = {},
                    onOpenVpnPermissionDialog = {},
                    onDismissBatteryBanner = { dismissed = true },
                    onDismissBackgroundGuidance = {},
                )
            }
        }

        composeRule.onAllNodesWithTag(RipDpiTestTags.StatusAdvisoryCard).assertCountEquals(0)
        composeRule.onNodeWithText("Battery optimization").assertIsDisplayed()
        composeRule.onNodeWithText("Review").assertIsDisplayed()
        composeRule.onAllNodesWithText("Review the Doze exemption.").assertCountEquals(0)
        composeRule
            .onNodeWithTag(RipDpiTestTags.StatusSetupHealthAction)
            .assertIsDisplayed()
            .performClick()
        assertTrue("Expected battery dismiss callback to fire", dismissed)
    }

    @Test
    fun `primary actuator remains above setup health`() {
        composeRule.setContent {
            RipDpiTheme {
                StatusScreen(
                    uiState = uiStateWithBothBanners().copy(modeCards = modeCards()),
                    onToggleConnection = {},
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onRepairPermission = {},
                    onOpenVpnPermissionDialog = {},
                )
            }
        }

        val warningTop =
            composeRule
                .onNodeWithTag(RipDpiTestTags.StatusAdvisoryCard)
                .fetchSemanticsNode()
                .boundsInRoot
                .top
        val actuatorBottom =
            composeRule
                .onNodeWithTag(RipDpiTestTags.ConnectionActuatorButton)
                .fetchSemanticsNode()
                .boundsInRoot
                .bottom
        assertTrue(actuatorBottom <= warningTop)
    }

    private fun hardKillSwitchWarning(): HardKillSwitchUiState =
        HardKillSwitchUiState(
            status = AndroidHardKillSwitchStatus.NOT_ENABLED,
            label = "System lockdown not enabled",
            summary = "Android is not blocking traffic outside the VPN.",
            actionLabel = "Open VPN settings",
            visible = true,
        )

    private fun uiStateWithBothBanners(): MainUiState =
        MainUiState(
            permissionSummary =
                PermissionSummaryUiState(
                    recommendedIssue = batteryOptimizationIssue(),
                    backgroundGuidance =
                        BackgroundGuidanceUiState(
                            title = "Background activity restricted",
                            message = "Allow background service restarts.",
                        ),
                ),
        )

    private fun batteryOptimizationIssue(): PermissionIssueUiState =
        PermissionIssueUiState(
            kind = PermissionKind.BatteryOptimization,
            title = "Battery optimization",
            message = "Review the Doze exemption.",
            recovery = PermissionRecovery.OpenBatteryOptimizationSettings,
            actionLabel = "Review",
            blocking = false,
        )

    private fun modeCards(activeMode: StatusMode? = null) =
        StatusMode.entries
            .map { mode ->
                StatusModeCardUiState(mode = mode, isActive = mode == activeMode)
            }.toImmutableList()
}
