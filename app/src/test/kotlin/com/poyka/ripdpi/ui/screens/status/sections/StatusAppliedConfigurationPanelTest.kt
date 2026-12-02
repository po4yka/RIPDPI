package com.poyka.ripdpi.ui.screens.status.sections

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.feature.home.StatusAppliedConfigurationUiState
import com.poyka.ripdpi.ui.feature.home.applied.ReconnectSettingsIdentity
import com.poyka.ripdpi.ui.feature.home.applied.StatusReconnectComparisonUiState
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
class StatusAppliedConfigurationPanelTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun `pending saved edits require explicit reconnect confirmation and dismiss preserves connection`() {
        var reconnects = 0
        render(
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Pending",
                pending = true,
                confirmation = confirmation,
            ),
            {
                reconnects++
            },
        )
        composeRule.onNodeWithTag("home_runtime_reconnect").performClick()
        composeRule.onNodeWithText(text(R.string.runtime_config_confirm_body)).assertExists()
        assertEquals(0, reconnects)
        composeRule.onNodeWithText(text(R.string.config_cancel)).performScrollTo().performClick()
        assertEquals(0, reconnects)
        composeRule.onNodeWithTag("home_runtime_confirm").assertDoesNotExist()
        composeRule.onNodeWithTag("home_runtime_reconnect").performClick()
        composeRule.onNodeWithTag("home_runtime_confirm").performScrollTo().performClick()
        assertEquals(1, reconnects)
    }

    @Test
    fun `reconnect confirmation shows current confirmed configuration for comparison`() {
        val current = "RIPDPI · Plain DNS"
        render(
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Pending",
                confirmedSummary = current,
                pending = true,
                confirmation = confirmation,
            ),
        )
        composeRule.onNodeWithTag("home_runtime_reconnect").performClick()
        // One copy belongs to the panel; the confirmation must also show the current configuration.
        composeRule.onAllNodesWithText(current).assertCountEquals(2)
    }

    @Test
    fun `applying offers cancellation without offering another replacement`() {
        var cancellations = 0
        render(
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Applying",
                pending = true,
                reconnecting = true,
            ),
            onCancel = {
                cancellations++
            },
        )
        composeRule.onNodeWithTag("home_runtime_reconnect").assertDoesNotExist()
        composeRule.onNodeWithTag("home_runtime_cancel").performClick()
        assertEquals(1, cancellations)
    }

    @Test
    fun `failed replacement labels previous facets as last confirmed`() {
        render(
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Failed",
                confirmedSummary = "Xray · WS · DoH",
                previous = true,
            ),
        )
        composeRule.onNodeWithText(text(R.string.runtime_config_last_confirmed)).assertExists()
        composeRule.onNodeWithText("Xray · WS · DoH").assertExists()
    }

    @Test
    fun `unknown runtime cannot show confirmed facets or reconnect promise`() {
        render(StatusAppliedConfigurationUiState(visible = true, status = "Unknown"))
        composeRule.onNodeWithText(text(R.string.runtime_config_last_confirmed)).assertDoesNotExist()
        composeRule.onNodeWithTag("home_runtime_reconnect").assertDoesNotExist()
    }

    @Test fun `confirmation closes when pending changes disappear`() =
        assertConfirmationInvalidated {
            it.copy(pending = false, confirmation = null)
        }

    @Test fun `confirmation closes when another entry point starts reconnecting`() =
        assertConfirmationInvalidated {
            it.copy(reconnecting = true)
        }

    @Test fun `confirmation closes when mode or runtime ownership changes`() =
        assertConfirmationInvalidated {
            it.copy(
                confirmation =
                    com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest.ConfirmedRuntime(
                        com.poyka.ripdpi.data.status.Mode.Proxy,
                        "new-runtime",
                        2,
                    ),
            )
        }

    @Test fun `confirmation closes when hidden saved settings change with identical visible summary`() =
        assertConfirmationInvalidated {
            it.copy(reconnectSettingsIdentity = ReconnectSettingsIdentity())
        }

    @Test
    fun `saved intent comparison appears only after explicit review and confirm still reconnects once`() {
        var reconnects = 0
        render(
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Pending",
                confirmedSummary = "RIPDPI · DoT",
                pending = true,
                confirmation = confirmation,
                reconnectComparison = StatusReconnectComparisonUiState("RIPDPI · DoT", "ODoH", "Custom"),
            ),
            { reconnects++ },
        )
        composeRule.onNodeWithTag("home_runtime_reconnect_dialog").assertDoesNotExist()
        composeRule.onNodeWithText("ODoH").assertDoesNotExist()
        composeRule.onNodeWithTag("home_runtime_reconnect").performClick()
        composeRule.onNodeWithTag("home_runtime_reconnect_current").assertExists()
        composeRule.onNodeWithTag("home_runtime_reconnect_saved").assertExists()
        composeRule.onNodeWithText("ODoH").assertExists()
        composeRule.onNodeWithText("Custom").assertExists()
        composeRule.onNodeWithText(text(R.string.runtime_config_preview_route_unresolved)).assertExists()
        composeRule.onNodeWithText(text(R.string.runtime_config_preview_note)).assertExists()
        assertEquals(0, reconnects)
        composeRule.onNodeWithTag("home_runtime_confirm").performScrollTo().performClick()
        assertEquals(1, reconnects)
    }

    @Test
    fun `queued confirm from cancelled review keeps current connection`() {
        var reconnects = 0
        render(
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Pending",
                pending = true,
                confirmation = confirmation,
            ),
            { reconnects++ },
        )
        composeRule.onNodeWithTag("home_runtime_reconnect").performClick()
        val staleConfirm =
            composeRule
                .onNodeWithTag("home_runtime_confirm")
                .performScrollTo()
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        val cancel =
            composeRule
                .onNodeWithText(text(R.string.config_cancel))
                .performScrollTo()
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        // Both actions run while Foundation's nodes are attached, before recomposition removes the review.
        composeRule.runOnUiThread {
            cancel()
            staleConfirm()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_runtime_confirm").assertDoesNotExist()
        assertEquals(0, reconnects)
    }

    @Test
    fun `same review consumes two queued confirms only once`() {
        var reconnects = 0
        render(
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Pending",
                pending = true,
                confirmation = confirmation,
            ),
            { reconnects++ },
        )
        composeRule.onNodeWithTag("home_runtime_reconnect").performClick()
        val confirm =
            composeRule
                .onNodeWithTag("home_runtime_confirm")
                .performScrollTo()
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        composeRule.runOnUiThread {
            confirm()
            confirm()
        }
        composeRule.waitForIdle()
        assertEquals(1, reconnects)
        composeRule.onNodeWithTag("home_runtime_confirm").assertDoesNotExist()
    }

    @Test fun `confirmation closes when runtime panel becomes hidden`() =
        assertConfirmationInvalidated {
            it.copy(visible = false)
        }

    private fun assertConfirmationInvalidated(
        transform: (StatusAppliedConfigurationUiState) -> StatusAppliedConfigurationUiState,
    ) {
        val initial =
            StatusAppliedConfigurationUiState(
                visible = true,
                status = "Pending",
                pending = true,
                confirmation = confirmation,
            )
        var state by mutableStateOf(initial)
        var reconnects = 0
        composeRule.setContent { RipDpiTheme { StatusAppliedConfigurationPanel(state, { reconnects++ }, {}) } }
        composeRule.onNodeWithTag("home_runtime_reconnect").performClick()
        composeRule.onNodeWithTag("home_runtime_confirm").assertExists()
        composeRule.runOnIdle { state = transform(state) }
        composeRule.onNodeWithTag("home_runtime_confirm").assertDoesNotExist()
        composeRule.runOnIdle { state = initial }
        composeRule.onNodeWithTag("home_runtime_confirm").assertDoesNotExist()
        assertEquals(0, reconnects)
    }

    @Test fun `maximum font LTR keeps complete labels within panel`() = assertMaximumFont(LayoutDirection.Ltr)

    @Test
    @Config(qualifiers = "ar-rEG")
    fun `maximum font Arabic RTL keeps complete labels within panel`() = assertMaximumFont(LayoutDirection.Rtl)

    private fun assertMaximumFont(direction: LayoutDirection) {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f), LocalLayoutDirection provides direction) {
                RipDpiTheme {
                    Box(Modifier.requiredSize(411.dp, 839.dp)) {
                        StatusAppliedConfigurationPanel(
                            StatusAppliedConfigurationUiState(
                                visible = true,
                                status = text(R.string.runtime_config_pending),
                                pending = true,
                                confirmation = confirmation,
                            ),
                            {},
                            {},
                        )
                    }
                }
            }
        }
        val panel = composeRule.onNodeWithTag("home_runtime_configuration").fetchSemanticsNode().boundsInRoot
        listOf(
            R.string.runtime_config_title,
            R.string.runtime_config_pending_body,
            R.string.oom_recovery_action_reconnect,
        ).forEach { key ->
            val layouts = mutableListOf<TextLayoutResult>()
            val node =
                composeRule
                    .onNodeWithText(text(key), useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    .fetchSemanticsNode()
            val layout = layouts.single()
            val diagnostic =
                "${text(key)} size=${layout.size} width=${layout.didOverflowWidth} " +
                    "height=${layout.didOverflowHeight} lines=${layout.lineCount} " +
                    "node=${node.boundsInRoot} panel=$panel"
            assertFalse(diagnostic, layout.hasVisualOverflow)
            assertTrue(node.boundsInRoot.height + 1f >= layouts.single().size.height)
            assertTrue(node.boundsInRoot.top >= panel.top)
            assertTrue(node.boundsInRoot.bottom <= panel.bottom)
            assertTrue(node.boundsInRoot.left >= panel.left)
            assertTrue(node.boundsInRoot.right <= panel.right)
        }
    }

    @Test fun `failed halted pending configuration keeps information without noop reconnect`() {
        render(StatusAppliedConfigurationUiState(visible = true, status = "Failed", previous = true, pending = true))
        composeRule.onNodeWithText(text(R.string.runtime_config_pending_body)).assertExists()
        composeRule.onNodeWithTag("home_runtime_reconnect").assertDoesNotExist()
    }

    @Test fun `ordinary DNS applying with pending transport offers no competing reconnect`() {
        render(StatusAppliedConfigurationUiState(visible = true, status = "Applying", pending = true))
        composeRule.onNodeWithText(text(R.string.runtime_config_pending_body)).assertExists()
        composeRule.onNodeWithTag("home_runtime_reconnect").assertDoesNotExist()
    }

    private val confirmation =
        com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest.ConfirmedRuntime(
            com.poyka.ripdpi.data.status.Mode.VPN,
            "runtime",
            1,
        )

    private fun render(
        state: StatusAppliedConfigurationUiState,
        onReconnect: (
            com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest.ConfirmedRuntime,
        ) -> Unit = {},
        onCancel: () -> Unit = {},
    ) {
        composeRule.setContent {
            RipDpiTheme {
                StatusAppliedConfigurationPanel(
                    state,
                    onReconnect,
                    onCancel,
                )
            }
        }
    }

    private fun text(key: Int) = RuntimeEnvironment.getApplication().getString(key)
}
