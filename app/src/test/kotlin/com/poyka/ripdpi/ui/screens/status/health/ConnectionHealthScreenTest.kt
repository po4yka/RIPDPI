package com.poyka.ripdpi.ui.screens.status.health

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthDestinationClass
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS")
class ConnectionHealthScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lossOnlyKeepsFractionAndDoesNotClaimRttOrEmptyData() {
        composeRule.setContent {
            RipDpiTheme {
                ConnectionHealthScreen(
                    uiState = ConnectionHealthUiState(rows = persistentListOf(), qualityLossPercent = 0.25f),
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("Estimated loss: 0.25%.").assertIsDisplayed()
        composeRule.onNodeWithText("Waiting for classified traffic").assertDoesNotExist()
        // The destination window caption belongs to destination rows; without rows it must not linger.
        composeRule.onNodeWithText("Destination events", substring = true).assertDoesNotExist()
    }

    @Test
    fun rttOnlyShowsItsUnitAndNeverClaimsLoss() {
        composeRule.setContent {
            RipDpiTheme {
                ConnectionHealthScreen(
                    uiState = ConnectionHealthUiState(rows = persistentListOf(), qualityRttP50Ms = 18L),
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("p50 RTT: 18 ms.").assertIsDisplayed()
        composeRule.onNodeWithText("Waiting for quality measurements.").assertDoesNotExist()
        composeRule.onNodeWithText("Waiting for classified traffic").assertDoesNotExist()
    }

    @Test
    fun destinationsWithoutSamplesCollapseIntoOneEmptyState() {
        composeRule.setContent {
            RipDpiTheme {
                ConnectionHealthScreen(
                    uiState =
                        ConnectionHealthUiState(
                            rows =
                                ConnectionHealthDestinationClass.entries
                                    .map { ConnectionHealthRowUiState(destinationClass = it) }
                                    .toPersistentList(),
                        ),
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("Waiting for classified traffic").assertIsDisplayed()
        composeRule.onNodeWithText("Waiting for quality measurements.").assertDoesNotExist()
        composeRule.onNodeWithText("VK").assertDoesNotExist()
        composeRule.onNodeWithText("SAMPLES").assertDoesNotExist()
    }

    @Test
    fun onlyDestinationsWithSamplesGetACard() {
        composeRule.setContent {
            RipDpiTheme {
                ConnectionHealthScreen(
                    uiState =
                        ConnectionHealthUiState(
                            rows =
                                persistentListOf(
                                    ConnectionHealthRowUiState(
                                        destinationClass = ConnectionHealthDestinationClass.VK,
                                        successCount = 3,
                                        failureCount = 1,
                                    ),
                                    ConnectionHealthRowUiState(
                                        destinationClass = ConnectionHealthDestinationClass.TELEGRAM,
                                    ),
                                ),
                        ),
                    onBack = {},
                )
            }
        }
        composeRule.onNodeWithText("VK").assertIsDisplayed()
        composeRule.onNodeWithText("Telegram").assertDoesNotExist()
        composeRule.onNodeWithText("Waiting for classified traffic").assertDoesNotExist()
    }

    @Test
    fun maximumFontKeepsMetricLabelsOnWholeLines() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2.75f, fontScale = 2f)) {
                RipDpiTheme {
                    Box(modifier = Modifier.requiredSize(width = 411.dp, height = 891.dp)) {
                        ConnectionHealthScreen(
                            uiState =
                                ConnectionHealthUiState(
                                    rows =
                                        persistentListOf(
                                            ConnectionHealthRowUiState(
                                                destinationClass = ConnectionHealthDestinationClass.VK,
                                                successCount = 18,
                                                failureCount = 2,
                                            ),
                                        ),
                                ),
                            onBack = {},
                        )
                    }
                }
            }
        }

        listOf("SUCCESS", "FAILURE", "SAMPLES").forEach { label ->
            val layouts = mutableListOf<TextLayoutResult>()
            composeRule
                .onNodeWithText(label, useUnmergedTree = true)
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layouts) }
            val layout = layouts.single()
            assertEquals(1, layout.lineCount)
            assertFalse(layout.getLineRight(0) > layout.size.width + 1f)
            assertFalse(layout.isLineEllipsized(0))
        }
    }
}
