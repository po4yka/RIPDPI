package com.poyka.ripdpi.ui.screens.diagnostics.cards

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiProbeKind
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteProbeDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteProbeRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DpiProbeSuiteCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun titleNamesDpiChComprehensiveSurface() {
        composeRule.setContent {
            RipDpiTheme {
                DpiProbeSuiteCard(
                    tool = DiagnosticsDpiSuiteToolUiModel(),
                    onProbeEnabledChange = { _, _ -> },
                    onCustomDomainsChange = {},
                    onConcurrencyDelta = {},
                    onRun = {},
                    onCancel = {},
                )
            }
        }

        composeRule.onNodeWithText("DPI-CH Comprehensive").assertIsDisplayed()
    }

    @Test
    fun quicMatrixRowsAreDisplayed() {
        composeRule.setContent {
            RipDpiTheme {
                DpiProbeSuiteCard(
                    tool =
                        DiagnosticsDpiSuiteToolUiModel(
                            rows =
                                persistentListOf(
                                    DiagnosticsDpiSuiteProbeRowUiModel(
                                        kind = DpiProbeKind.QUIC_H3,
                                        label = "QUIC Initial/VN",
                                        status = "partial",
                                        detail = "Targets with complete Initial/VN replies: 0/1",
                                        tone = DiagnosticsTone.Warning,
                                        detailRows =
                                            persistentListOf(
                                                DiagnosticsDpiSuiteProbeDetailUiModel(
                                                    label = "cloudflare.com",
                                                    detail = QuicTargetDetail,
                                                    tone = DiagnosticsTone.Warning,
                                                ),
                                            ),
                                    ),
                                ),
                        ),
                    onProbeEnabledChange = { _, _ -> },
                    onCustomDomainsChange = {},
                    onConcurrencyDelta = {},
                    onRun = {},
                    onCancel = {},
                )
            }
        }

        composeRule.onNodeWithText("cloudflare.com").assertIsDisplayed()
        composeRule
            .onNodeWithText(
                QuicTargetDetail,
            ).assertIsDisplayed()
    }
}

private const val QuicTargetDetail =
    "Template A Timed out | Template B Initial + CRYPTO (42 ms) | Generic Retry | VN Observed"
