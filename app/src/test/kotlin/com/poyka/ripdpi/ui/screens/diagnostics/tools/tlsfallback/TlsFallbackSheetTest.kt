package com.poyka.ripdpi.ui.screens.diagnostics.tools.tlsfallback
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import com.poyka.ripdpi.service.check.tlsfallback.TlsAttemptOutcome
import com.poyka.ripdpi.service.check.tlsfallback.TlsAttemptResult
import com.poyka.ripdpi.service.check.tlsfallback.TlsFallbackReport
import com.poyka.ripdpi.service.check.tlsfallback.TlsRoundResult
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachMode
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachesUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsShareUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsShareActions
import com.poyka.ripdpi.ui.screens.diagnostics.sections.DiagnosticsToolsNavActions
import com.poyka.ripdpi.ui.screens.diagnostics.sections.ToolsSection
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TlsFallbackSheetTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(
        state: TlsFallbackUiState,
        onAction: () -> Unit = {},
    ) = composeRule.setContent {
        RipDpiTheme {
            TlsFallbackSheetContent(state, {}, {}, {}, onAction, {})
        }
    }

    @Test
    fun `opening a valid target waits for explicit start`() {
        var actions = 0
        show(TlsFallbackUiState(address = "192.0.2.10", serverName = "node.example.org")) { actions++ }
        val run = composeRule.onNodeWithText("Compare TLS with a backup after 250 ms")
        run.performScrollTo().assertIsEnabled()
        composeRule.runOnIdle { assertEquals(0, actions) }
        run.performClick()
        composeRule.runOnIdle { assertEquals(1, actions) }
    }

    @Test
    fun `successful comparison shows the winning attempt and signed differences`() {
        val baseline = TlsRoundResult(1_200, listOf(TlsAttemptResult(TlsAttemptOutcome.Success, 300, 900)), 0)
        val delayed =
            TlsRoundResult(
                450,
                listOf(
                    TlsAttemptResult(TlsAttemptOutcome.PeerAlert, 50, 10),
                    TlsAttemptResult(TlsAttemptOutcome.Success, 100, 300),
                ),
                1,
            )
        show(
            TlsFallbackUiState(
                address = "192.0.2.10",
                serverName = "node.example.org",
                fallback = TlsFallbackState.Complete(TlsFallbackReport(baseline, delayed)),
            ),
        )

        for (label in listOf(
            "Connections: 2",
            "TLS bytes: 150 sent, 310 received",
            "Handshake in 450 ms (attempt 2)",
            "Primary: TLS alert",
            "TLS bytes: 50 sent, 10 received",
            "Time change with backup: -750 ms",
            "TLS byte change with backup: -740",
        )) {
            composeRule.onNodeWithText(label).performScrollTo().assertExists()
        }
    }

    @Test
    fun `fast rounds identify that the backup never started`() {
        val single = TlsRoundResult(12, listOf(TlsAttemptResult(TlsAttemptOutcome.Success, 120, 160)), 0)
        show(TlsFallbackUiState(fallback = TlsFallbackState.Complete(TlsFallbackReport(single, single))))
        composeRule.onNodeWithText("Backup: Skipped").performScrollTo().assertExists()
    }

    @Test
    fun `timeouts have no success time difference and report extra traffic`() {
        val attempt = TlsAttemptResult(TlsAttemptOutcome.Timeout, 120, 0)
        val baseline = TlsRoundResult(null, listOf(attempt), null)
        val delayed = TlsRoundResult(null, listOf(attempt, attempt), null)
        show(
            TlsFallbackUiState(
                address = "192.0.2.10",
                serverName = "node.example.org",
                fallback = TlsFallbackState.Complete(TlsFallbackReport(baseline, delayed)),
            ),
        )

        composeRule.onNodeWithText("Backup: Timed out").performScrollTo().assertExists()
        composeRule.onNodeWithText("TLS byte change with backup: +120").performScrollTo().assertExists()
        composeRule.onNodeWithText("Time change with backup:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the tools section opens the TLS comparison`() {
        var opened = false
        composeRule.setContent {
            RipDpiTheme {
                ToolsSection(
                    approaches = DiagnosticsApproachesUiModel(selectedMode = DiagnosticsApproachMode.Profiles),
                    share = DiagnosticsShareUiModel(),
                    onSelectApproachMode = {},
                    onSelectApproach = {},
                    shareActions =
                        DiagnosticsShareActions(
                            onShareSummary = {},
                            onShareArchive = {},
                            onSaveArchive = {},
                            onSaveLogs = {},
                        ),
                    navActions = DiagnosticsToolsNavActions(onOpenTlsFallback = { opened = true }),
                )
            }
        }
        val entry = hasText("TLS backup comparison") and hasClickAction()
        val tools =
            hasScrollToKeyAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        composeRule.onNode(tools).performScrollToKey("tls_fallback")
        composeRule.onNode(entry).performClick()
        composeRule.runOnIdle { assertEquals(true, opened) }
    }
}
