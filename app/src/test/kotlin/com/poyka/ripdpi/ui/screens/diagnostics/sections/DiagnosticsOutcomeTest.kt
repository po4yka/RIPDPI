package com.poyka.ripdpi.ui.screens.diagnostics.sections

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsActionUiState
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsLatestAuditUiState
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsUiState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsLiveUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsOverviewUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsScanUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.screens.diagnostics.DiagnosticsScreen
import com.poyka.ripdpi.ui.screens.diagnostics.DiagnosticsScreenActions
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsScreenUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w500dp-h1800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiagnosticsOutcomeTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun `overview presents the completed audit outcome once`() {
        composeRule.setContent {
            RipDpiTheme {
                OverviewSection(
                    overview = DiagnosticsOverviewUiModel(headline = "Measured audit", body = "Audit result"),
                    scan = DiagnosticsScanUiModel(),
                    live = DiagnosticsLiveUiModel(),
                    isActiveScan = false,
                    onSelectSection = {},
                    onRunScan = {},
                    onReviewRecommendedPath = {},
                    onSelectSession = {},
                    onOpenHistory = {},
                    homeDiagnostics =
                        StatusDiagnosticsUiState(
                            latestAudit =
                                StatusDiagnosticsLatestAuditUiState(
                                    headline = "Measured audit",
                                    summary = "Audit result",
                                ),
                        ),
                )
            }
        }

        composeRule.onAllNodesWithText("Measured audit").assertCountEquals(1)
    }

    @Test
    fun `guided tools list each tool with its purpose and one technical details control`() {
        val selectedProfiles = mutableListOf<String>()
        val selectedSections = mutableListOf<DiagnosticsSection>()
        composeRule.setContent {
            RipDpiTheme {
                DiagnosticsScreen(
                    uiState =
                        DiagnosticsScreenUiState(
                            uiPersona = "simple",
                            selectedSection = DiagnosticsSection.Tools,
                            scan =
                                DiagnosticsScanUiModel(
                                    profiles =
                                        persistentListOf(
                                            DiagnosticsProfileOptionUiModel("default", "Default", "bundled"),
                                            DiagnosticsProfileOptionUiModel(
                                                "ru-throttling",
                                                "Throttling tool",
                                                "bundled",
                                            ),
                                        ),
                                ),
                        ),
                    pagerState =
                        rememberPagerState(initialPage = DiagnosticsSection.Tools.ordinal) {
                            DiagnosticsSection.entries.size
                        },
                    actions =
                        DiagnosticsScreenActions(
                            onSelectProfile = { selectedProfiles += it },
                            onSelectSection = { selectedSections += it },
                        ),
                )
            }
        }

        composeRule.onAllNodesWithText("Technical details").assertCountEquals(1)
        composeRule.onAllNodesWithText("Default").assertCountEquals(0)
        composeRule
            .onNodeWithText("Measures HTTPS download speed from neutral servers. Provider comparison is unavailable.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Throttling tool").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("ru-throttling"), selectedProfiles)
            assertEquals(listOf(DiagnosticsSection.Scan), selectedSections)
        }
    }

    @Test
    fun `technical disclosure keeps simple persona label and callback aligned`() {
        assertPrimaryOperation("simple", "Check network")
    }

    @Test
    fun `technical disclosure keeps advanced persona label and callback aligned`() {
        assertPrimaryOperation("advanced", "Check network")
    }

    @Test
    fun `unavailable network check remains disabled after disclosure`() {
        composeRule.setContent {
            RipDpiTheme {
                DiagnosticsScreen(
                    uiState = DiagnosticsScreenUiState(uiPersona = "simple"),
                    pagerState = rememberPagerState { DiagnosticsSection.entries.size },
                    actions = DiagnosticsScreenActions(),
                )
            }
        }
        val button = composeRule.onNodeWithTag(RipDpiTestTags.DiagnosticsOverviewRunScanAction)
        button.assertIsNotEnabled()
        composeRule.onNodeWithTag(RipDpiTestTags.DiagnosticsExpertToggle).performClick()
        button.assertIsNotEnabled()
    }

    private fun assertPrimaryOperation(
        persona: String,
        label: String,
    ) {
        var checks = 0
        var scans = 0
        composeRule.setContent {
            RipDpiTheme {
                DiagnosticsScreen(
                    uiState =
                        DiagnosticsScreenUiState(
                            uiPersona = persona,
                            homeDiagnostics =
                                StatusDiagnosticsUiState(
                                    analysisAction = StatusDiagnosticsActionUiState(enabled = true),
                                ),
                        ),
                    pagerState = rememberPagerState { DiagnosticsSection.entries.size },
                    actions =
                        DiagnosticsScreenActions(
                            onCheckNetwork = { checks++ },
                            onRunScan = { scans++ },
                        ),
                )
            }
        }
        composeRule.onNodeWithText(label).assertIsDisplayed()
        composeRule.onNodeWithTag(RipDpiTestTags.DiagnosticsExpertToggle).performClick()
        composeRule.onNodeWithText(label).assertIsDisplayed()
        composeRule.onNodeWithTag(RipDpiTestTags.DiagnosticsOverviewRunScanAction).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(if (persona == "simple") 1 else 0, checks)
            assertEquals(if (persona == "simple") 0 else 1, scans)
        }
    }
}
