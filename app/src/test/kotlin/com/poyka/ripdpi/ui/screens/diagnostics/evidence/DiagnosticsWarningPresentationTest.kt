package com.poyka.ripdpi.ui.screens.diagnostics.evidence

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsLiveUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsOverviewUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsScanUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.screens.diagnostics.sections.OverviewSection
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w320dp-h760dp-mdpi")
class DiagnosticsWarningPresentationTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun guidedWatchlistExplainsUnavailableDnsComparisonAndPreservesTarget() {
        val warning = dnsWarning()
        renderOverview(warning, expertMode = false)
        assertVisibleWarning("DNS integrity", "example.org: Encrypted comparison unavailable")
        composeRule.onNodeWithText("Dns_integrity").assertDoesNotExist()
        composeRule.onNodeWithText("example.org: dns_oracle_unavailable").assertDoesNotExist()
        assertEquals("example.org: dns_oracle_unavailable", warning.message)
    }

    @Test
    @Config(qualifiers = "ru-w320dp-h760dp-mdpi")
    fun guidedWatchlistUsesLocalizedDnsLabels() {
        renderOverview(dnsWarning(), expertMode = false)
        assertVisibleWarning("Целостность DNS", "example.org: Зашифрованное сравнение недоступно")
        composeRule.onNodeWithText("Dns_integrity").assertDoesNotExist()
        composeRule.onNodeWithText("example.org: dns_oracle_unavailable").assertDoesNotExist()
    }

    @Test
    fun advancedWatchlistRetainsOriginalTechnicalEvidence() {
        renderOverview(dnsWarning(), expertMode = true)
        assertVisibleWarning("Dns_integrity", "example.org: dns_oracle_unavailable")
        composeRule.onNodeWithText("example.org: Encrypted comparison unavailable").assertDoesNotExist()
    }

    @Test
    fun guidedWatchlistKeepsHumanWrittenMessages() {
        renderOverview(dnsWarning().copy(message = "Comparison cancelled by the user."), expertMode = false)
        assertVisibleWarning("DNS integrity", "Comparison cancelled by the user.")
    }

    @Test
    fun guidedWatchlistDoesNotRewriteOtherEventSources() {
        renderOverview(dnsWarning().copy(source = "network", message = "Wi-Fi disconnected."), expertMode = false)
        assertVisibleWarning("network", "Wi-Fi disconnected.")
    }

    @Test
    fun guidedWatchlistShowsReadableProcessExitWithRepeatCount() {
        val warning = processExitWarning(reason = "crash").copy(occurrences = 3)
        renderOverview(warning, expertMode = false)
        assertVisibleWarning("App stopped", "The app closed unexpectedly while the VPN was on.")
        composeRule.onNodeWithText("×3").assertIsDisplayed()
        composeRule.onNodeWithText("Application_exit_correlation").assertDoesNotExist()
        composeRule.onNodeWithText(warning.message).assertDoesNotExist()
    }

    @Test
    fun guidedWatchlistExplainsResourcePressureExit() {
        renderOverview(processExitWarning(reason = "low_memory"), expertMode = false)
        assertVisibleWarning("App stopped", "Android closed the app to free resources while the VPN was on.")
        composeRule.onNodeWithText("×1").assertDoesNotExist()
    }

    @Test
    fun advancedWatchlistRetainsRawProcessExitEvidence() {
        val warning = processExitWarning(reason = "crash")
        renderOverview(warning, expertMode = true)
        assertVisibleWarning("Application_exit_correlation", warning.message)
    }

    @Test
    fun guidedWatchlistFoldsExitReasonsThatReadTheSame() {
        renderOverview(
            processExitWarning(reason = "crash", id = "exit-crash"),
            processExitWarning(reason = "anr", id = "exit-anr").copy(occurrences = 2),
            processExitWarning(reason = "crash_native", id = "exit-native"),
            processExitWarning(reason = "low_memory", id = "exit-pressure"),
            expertMode = false,
        )
        assertSingleWarningRow("The app closed unexpectedly while the VPN was on.")
        composeRule.onNodeWithText("×4").assertIsDisplayed()
        assertSingleWarningRow("Android closed the app to free resources while the VPN was on.")
        composeRule.onAllNodesWithText("App stopped").assertCountEquals(2)
    }

    @Test
    fun advancedWatchlistKeepsDistinctExitReasonsApart() {
        val crash = processExitWarning(reason = "crash", id = "exit-crash")
        val anr = processExitWarning(reason = "anr", id = "exit-anr")
        renderOverview(crash, anr, expertMode = true)
        assertSingleWarningRow(crash.message)
        assertSingleWarningRow(anr.message)
        composeRule.onAllNodesWithText("Application_exit_correlation").assertCountEquals(2)
    }

    private fun assertSingleWarningRow(message: String) {
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(message))
        composeRule.onAllNodesWithText(message).assertCountEquals(1)
        composeRule.onNodeWithText(message).assertIsDisplayed()
    }

    private fun processExitWarning(
        reason: String,
        id: String = "exit-warning",
    ) = DiagnosticsEventUiModel(
        id = id,
        source = "Application_exit_correlation",
        severity = "WARN",
        message =
            "event=process_exit_correlation verdict=inconclusive evidence=last_exit_inspector_v1 " +
                "reason=$reason subtype=none importance=foreground",
        createdAtLabel = "13:36",
        tone = DiagnosticsTone.Warning,
    )

    private fun renderOverview(
        vararg warnings: DiagnosticsEventUiModel,
        expertMode: Boolean,
    ) {
        composeRule.setContent {
            RipDpiTheme {
                OverviewSection(
                    overview = DiagnosticsOverviewUiModel(warnings = persistentListOf(*warnings)),
                    scan = DiagnosticsScanUiModel(),
                    live = DiagnosticsLiveUiModel(),
                    isActiveScan = false,
                    onSelectSection = {},
                    onRunScan = {},
                    onReviewRecommendedPath = {},
                    onSelectSession = {},
                    onOpenHistory = {},
                    expertMode = expertMode,
                )
            }
        }
    }

    private fun assertVisibleWarning(
        title: String,
        message: String,
    ) {
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(message))
        composeRule.onNodeWithText(title).assertIsDisplayed()
        composeRule.onNodeWithText(message).assertIsDisplayed()
    }

    private fun dnsWarning() =
        DiagnosticsEventUiModel(
            id = "dns-warning",
            source = "Dns_integrity",
            severity = "WARN",
            message = "example.org: dns_oracle_unavailable",
            createdAtLabel = "12:00",
            tone = DiagnosticsTone.Warning,
        )
}
