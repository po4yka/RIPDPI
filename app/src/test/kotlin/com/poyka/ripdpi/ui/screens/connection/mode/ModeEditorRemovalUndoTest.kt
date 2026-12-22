package com.poyka.ripdpi.ui.screens.connection.mode

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.ui.components.feedback.RipDpiSnackbarHost
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.relay.relayChainHopProfileIds
import com.poyka.ripdpi.ui.feature.connection.relay.withRelayChainHopProfileIds
import com.poyka.ripdpi.ui.feature.connection.toConfigDraft
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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
class ModeEditorRemovalUndoTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val drafts =
        MutableStateFlow(
            AppSettingsSerializer.defaultValue
                .toConfigDraft()
                .withChainDsl("[tcp]\nfake host\nsplit midsld")
                .withRelayChainHopProfileIds(listOf("entry", "middle", "exit")),
        )
    private lateinit var actions: ModeEditorActions

    @Test
    fun `undo restores a removed step and keeps a later edit of another field`() {
        render()
        composeRule.runOnIdle { actions.onChainStepRemoved("[tcp]\nsplit midsld") }
        composeRule.onNodeWithTag(RipDpiTestTags.ModeEditorUndoRemoval).assertExists()
        composeRule.runOnIdle { drafts.update { it.copy(proxyPort = "2080") } }

        composeRule.onNodeWithTag(RipDpiTestTags.ModeEditorUndoRemoval).performClick()

        composeRule.runOnIdle {
            assertEquals("[tcp]\nfake host\nsplit midsld", drafts.value.chainDsl)
            assertEquals("2080", drafts.value.proxyPort)
        }
    }

    @Test
    fun `undo puts a removed relay hop back in its place`() {
        render()
        composeRule.runOnIdle { actions.onRelayChainHopRemoved(1) }
        composeRule.runOnIdle { assertEquals(listOf("entry", "exit"), drafts.value.relayChainHopProfileIds()) }

        composeRule.onNodeWithTag(RipDpiTestTags.ModeEditorUndoRemoval).performClick()

        composeRule.runOnIdle {
            assertEquals(listOf("entry", "middle", "exit"), drafts.value.relayChainHopProfileIds())
        }
    }

    @Test
    fun `a new edit of the same chain withdraws the undo offer`() {
        render()
        composeRule.runOnIdle { actions.onChainStepRemoved("[tcp]\nsplit midsld") }
        composeRule.onNodeWithTag(RipDpiTestTags.ModeEditorUndoRemoval).assertExists()

        composeRule.runOnIdle { drafts.update { it.withChainDsl("[tcp]\nsplit host") } }

        composeRule.onNodeWithTag(RipDpiTestTags.ModeEditorUndoRemoval).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals("[tcp]\nsplit host", drafts.value.chainDsl) }
    }

    private fun render() {
        val snackbars = SnackbarHostState()
        val updateDraft: (ConnectionDraft.() -> ConnectionDraft) -> Unit = { edit -> drafts.update { it.edit() } }
        composeRule.setContent {
            RipDpiTheme {
                actions = NoOpModeEditorActions.withRemovalUndo(drafts, updateDraft, snackbars)
                RipDpiSnackbarHost(snackbars)
            }
        }
    }
}
