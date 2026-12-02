package com.poyka.ripdpi.ui.screens.diagnostics.history

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.poyka.ripdpi.diagnostics.model.Diagnosis
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionFiltersUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.diagnostics.history.cards.FilterCard
import com.poyka.ripdpi.ui.screens.diagnostics.history.cards.HistoryFilterChipsConfig
import com.poyka.ripdpi.ui.screens.diagnostics.history.detail.DiagnosticsDetailContent
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsSessionDetailUiFactory
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class HistoryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h839dp-mdpi")
    fun diagnosticsHistoryShowsControlStatesAndQuicScope() {
        val input = historyDiagnosticsDetail("partial-controls")
        val history =
            input.copy(
                session =
                    input.session.copy(
                        report =
                            DiagnosticsSessionProjection(
                                completionKind = ScanCompletionKind.TERMINATED,
                                diagnoses =
                                    listOf(
                                        Diagnosis("verified", "Control result", controlValidated = true),
                                        Diagnosis("failed", "Control result", controlValidated = false),
                                        Diagnosis("legacy", "Control result"),
                                    ),
                            ),
                    ),
                results = listOf(historyProbeResult("quic_initial_response").copy(probeType = "quic_reachability")),
            )
        val factory =
            DiagnosticsSessionDetailUiFactory(DiagnosticsUiFactorySupport(RuntimeEnvironment.getApplication()))
        val ui = factory.toSessionDetailUiModel(history, showSensitiveDetails = false)

        composeRule.setContent {
            RipDpiTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DiagnosticsDetailContent(ui, matrixPairing = null, onCompareMatrixSession = {})
                }
            }
        }

        listOf(
            "Control check passed",
            "Control check failed",
            "Control check: no data",
            "QUIC Initial exchange only. This probe does not test a complete HTTP/3 request.",
        ).forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h839dp-mdpi")
    fun diagnosticsHistoryShowsTelegramEndpointAndOpeningRoutes() {
        val result =
            historyProbeResult("telegram_availability").copy(
                probeType = "telegram_availability",
                outcome = "partial",
                details =
                    listOf(
                        ProbeDetail(
                            "dcResults",
                            "DC1:ok:42ms:address=192.0.2.10:443;family=ipv4;path=direct|" +
                                "DC1:fail::address=192.0.2.10:80;family=ipv4;path=direct;stage=tcp_connect|" +
                                "DC2:reachable=false:medianRttMs=:ports=443:fail",
                        ),
                        ProbeDetail("wsTunnelStatus", "ok"),
                        ProbeDetail("wsTunnelPath", "socks5"),
                        ProbeDetail("wsTunnelOpenMs", "123"),
                    ),
            )
        val history = historyDiagnosticsDetail("telegram").copy(results = listOf(result))
        val factory =
            DiagnosticsSessionDetailUiFactory(DiagnosticsUiFactorySupport(RuntimeEnvironment.getApplication()))
        val ui = factory.toSessionDetailUiModel(history, showSensitiveDetails = false)

        composeRule.setContent {
            RipDpiTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DiagnosticsDetailContent(ui, matrixPairing = null, onCompareMatrixSession = {})
                }
            }
        }

        listOf(
            "192.0.2.10:443 · 42 ms · Route: Direct",
            "192.0.2.10:80 · Route: Direct · Failure stage: TCP connection",
            "443:fail · Route: Unknown",
            "WebSocket handshake",
            "123 ms · Route: SOCKS5",
        ).forEach { text ->
            composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun historyDiagnosticsCardShowsAutomaticProbeBadge() {
        val session =
            DiagnosticsSessionRowUiModel(
                id = "scan-auto",
                profileId = "automatic-probing",
                title = "Automatic probe summary",
                subtitle = "RAW_PATH · VPN · Mar 27",
                pathMode = "RAW_PATH",
                serviceMode = "VPN",
                status = "completed",
                completionLabel = "Частичные результаты",
                startedAtLabel = "Mar 27",
                summary = "Automatic probe summary",
                metrics = persistentListOf(),
                tone = DiagnosticsTone.Warning,
                launchOrigin = DiagnosticsScanLaunchOrigin.AUTOMATIC_BACKGROUND,
                triggerClassification = "transport_switch",
            )
        composeRule.setContent {
            RipDpiTheme {
                HistoryScreen(
                    uiState =
                        HistoryUiState(
                            selectedSection = HistorySection.Diagnostics,
                            diagnostics =
                                DiagnosticsSessionsUiModel(
                                    filters = DiagnosticsSessionFiltersUiModel(),
                                    sessions = persistentListOf(session),
                                    pathModes = persistentListOf("RAW_PATH"),
                                    statuses = persistentListOf("completed"),
                                ),
                            selectedDiagnosticsDetail =
                                DiagnosticsSessionDetailUiModel(
                                    session = session,
                                    probeGroups = persistentListOf(),
                                    snapshots = persistentListOf(),
                                    events = persistentListOf(),
                                    contextGroups = persistentListOf(),
                                    hasSensitiveDetails = false,
                                    sensitiveDetailsVisible = false,
                                ),
                        ),
                    onBack = {},
                    onRefresh = {},
                    onSelectSection = {},
                    onConnectionModeFilter = {},
                    onConnectionStatusFilter = {},
                    onConnectionSearch = {},
                    onClearConnectionFilters = {},
                    onDiagnosticsPathFilter = {},
                    onDiagnosticsStatusFilter = {},
                    onDiagnosticsSearch = {},
                    onClearDiagnosticsFilters = {},
                    onToggleEventFilter = { _, _ -> },
                    onEventSearch = {},
                    onClearEventFilters = {},
                    onEventAutoScroll = {},
                    onSelectConnection = {},
                    onDismissConnectionDetail = {},
                    onSelectDiagnosticsSession = {},
                    onDismissDiagnosticsDetail = {},
                    onSelectEvent = {},
                    onDismissEventDetail = {},
                )
            }
        }

        composeRule
            .onNodeWithTag(
                RipDpiTestTags.historyDiagnosticsAutomaticBadge("scan-auto"),
                useUnmergedTree = true,
            ).assertIsDisplayed()
        composeRule.onAllNodesWithText("Частичные результаты").assertCountEquals(2)
    }

    @Test
    @Config(qualifiers = "w1300dp-h900dp")
    fun expandedWindowShowsTheSelectedSessionBesideTheList() {
        showSelectableDiagnosticsHistory()

        composeRule.onNodeWithTag(RipDpiTestTags.screen(Route.History)).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.HistoryDetailPlaceholder).assertExists()

        composeRule.onNodeWithTag(RipDpiTestTags.historyDiagnosticsSession(PANE_SESSION_ID)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(RipDpiTestTags.screen(Route.History)).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.HistoryDetailPane).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.historyDiagnosticsSession(PANE_SESSION_ID)).assertIsSelected()
        composeRule.onNodeWithTag(RipDpiTestTags.HistoryDiagnosticsDetailSheet).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun compactWindowOpensTheSelectedSessionInASheet() {
        showSelectableDiagnosticsHistory()

        composeRule.onNodeWithTag(RipDpiTestTags.HistoryDetailPlaceholder).assertDoesNotExist()

        composeRule.onNodeWithTag(RipDpiTestTags.historyDiagnosticsSession(PANE_SESSION_ID)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(RipDpiTestTags.HistoryDiagnosticsDetailSheet).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.HistoryDetailPane).assertDoesNotExist()
    }

    private fun showSelectableDiagnosticsHistory() {
        val session =
            DiagnosticsSessionRowUiModel(
                id = PANE_SESSION_ID,
                profileId = "default",
                title = "Manual scan",
                subtitle = "RAW_PATH · VPN · Mar 27",
                pathMode = "RAW_PATH",
                serviceMode = "VPN",
                status = "completed",
                startedAtLabel = "Mar 27",
                summary = "Manual scan",
                metrics = persistentListOf(),
                tone = DiagnosticsTone.Positive,
            )
        val detail =
            DiagnosticsSessionDetailUiModel(
                session = session,
                probeGroups = persistentListOf(),
                snapshots = persistentListOf(),
                events = persistentListOf(),
                contextGroups = persistentListOf(),
                hasSensitiveDetails = false,
                sensitiveDetailsVisible = false,
            )
        composeRule.setContent {
            var selected by remember { mutableStateOf<DiagnosticsSessionDetailUiModel?>(null) }
            RipDpiTheme {
                HistoryScreen(
                    uiState =
                        HistoryUiState(
                            selectedSection = HistorySection.Diagnostics,
                            diagnostics =
                                DiagnosticsSessionsUiModel(
                                    filters = DiagnosticsSessionFiltersUiModel(),
                                    sessions = persistentListOf(session),
                                    pathModes = persistentListOf("RAW_PATH"),
                                    statuses = persistentListOf("completed"),
                                ),
                            selectedDiagnosticsDetail = selected,
                        ),
                    onBack = {},
                    onRefresh = {},
                    onSelectSection = {},
                    onConnectionModeFilter = {},
                    onConnectionStatusFilter = {},
                    onConnectionSearch = {},
                    onClearConnectionFilters = {},
                    onDiagnosticsPathFilter = {},
                    onDiagnosticsStatusFilter = {},
                    onDiagnosticsSearch = {},
                    onClearDiagnosticsFilters = {},
                    onToggleEventFilter = { _, _ -> },
                    onEventSearch = {},
                    onClearEventFilters = {},
                    onEventAutoScroll = {},
                    onSelectConnection = {},
                    onDismissConnectionDetail = {},
                    onSelectDiagnosticsSession = { selected = detail },
                    onDismissDiagnosticsDetail = { selected = null },
                    onSelectEvent = {},
                    onDismissEventDetail = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun historyPathFiltersDisplayLocalizedScopeAndPreserveMachineSelection() {
        var selectedPath: String? = null
        composeRule.setContent {
            RipDpiTheme {
                FilterCard(
                    title = "Diagnostics",
                    searchValue = "",
                    searchLabel = "Search",
                    onSearch = {},
                    searchTestTag = RipDpiTestTags.HistoryDiagnosticsSearch,
                    primaryFilter =
                        HistoryFilterChipsConfig(
                            options = listOf("RAW_PATH", "IN_PATH"),
                            selected = null,
                            onSelect = { selectedPath = it },
                            tagForOption = { RipDpiTestTags.historyDiagnosticsPathFilter(it) },
                        ),
                    secondaryFilter =
                        HistoryFilterChipsConfig(
                            options = emptyList(),
                            selected = null,
                            onSelect = {},
                            tagForOption = { it },
                        ),
                    onClearFilters = {},
                )
            }
        }
        composeRule
            .onNodeWithTag(
                RipDpiTestTags.historyFilterDisclosure(RipDpiTestTags.HistoryDiagnosticsSearch),
            ).performClick()
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        listOf(
            "RAW_PATH" to com.poyka.ripdpi.R.string.diagnostics_scope_direct_label,
            "IN_PATH" to com.poyka.ripdpi.R.string.diagnostics_scope_active_label,
        ).forEach { (machineValue, labelResource) ->
            composeRule
                .onNodeWithTag(RipDpiTestTags.historyDiagnosticsPathFilter(machineValue))
                .assertTextEquals(context.getString(labelResource))
                .performClick()
            org.junit.Assert.assertEquals(machineValue, selectedPath)
        }
    }

    @Test
    fun historyConnectionCardShowsRememberedPolicyBadge() {
        composeRule.setContent {
            RipDpiTheme {
                HistoryScreen(
                    uiState =
                        HistoryUiState(
                            selectedSection = HistorySection.Connections,
                            connections =
                                HistoryConnectionsUiModel(
                                    sessions =
                                        persistentListOf(
                                            HistoryConnectionRowUiModel(
                                                id = "connection-remembered",
                                                title = "VPN running",
                                                subtitle = "wifi · Mar 27",
                                                serviceMode = "VPN",
                                                connectionState = "Running",
                                                networkType = "wifi",
                                                startedAtLabel = "Mar 27",
                                                summary = "Remembered policy reused",
                                                rememberedPolicyBadge = "Remembered policy",
                                                metrics = persistentListOf(),
                                                tone = DiagnosticsTone.Positive,
                                            ),
                                        ),
                                    modes = persistentListOf("VPN"),
                                    statuses = persistentListOf("Running"),
                                ),
                        ),
                    onBack = {},
                    onRefresh = {},
                    onSelectSection = {},
                    onConnectionModeFilter = {},
                    onConnectionStatusFilter = {},
                    onConnectionSearch = {},
                    onClearConnectionFilters = {},
                    onDiagnosticsPathFilter = {},
                    onDiagnosticsStatusFilter = {},
                    onDiagnosticsSearch = {},
                    onClearDiagnosticsFilters = {},
                    onToggleEventFilter = { _, _ -> },
                    onEventSearch = {},
                    onClearEventFilters = {},
                    onEventAutoScroll = {},
                    onSelectConnection = {},
                    onDismissConnectionDetail = {},
                    onSelectDiagnosticsSession = {},
                    onDismissDiagnosticsDetail = {},
                    onSelectEvent = {},
                    onDismissEventDetail = {},
                )
            }
        }

        composeRule
            .onNodeWithTag(
                RipDpiTestTags.historyConnectionRememberedBadge("connection-remembered"),
                useUnmergedTree = true,
            ).assertIsDisplayed()
    }

    private companion object {
        const val PANE_SESSION_ID = "scan-pane"
    }
}
