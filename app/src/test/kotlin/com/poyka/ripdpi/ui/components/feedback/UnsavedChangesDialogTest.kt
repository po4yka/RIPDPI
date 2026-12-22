package com.poyka.ripdpi.ui.components.feedback

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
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
class UnsavedChangesDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var dirty by mutableStateOf(false)
    private val exits = mutableListOf<String>()
    private lateinit var backDispatcher: OnBackPressedDispatcher

    @Test
    fun `keep editing dismisses without discarding`() {
        var keepCalls = 0
        var discardCalls = 0
        render(
            onKeepEditing = { keepCalls += 1 },
            onDiscard = { discardCalls += 1 },
        )

        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesDialog).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesKeepEditing).performClick()

        assertEquals(1, keepCalls)
        assertEquals(0, discardCalls)
    }

    @Test
    fun `discard invokes destructive exit`() {
        var discardCalls = 0
        render(onKeepEditing = {}, onDiscard = { discardCalls += 1 })

        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesDiscard).performClick()

        assertEquals(1, discardCalls)
    }

    @Test
    fun `top bar and system Back leave at once when nothing changed`() {
        renderGuard()

        topBarBack()
        systemBack()

        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesDialog).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(listOf("editor", "host"), exits) }
    }

    @Test
    fun `top bar and system Back ask first and keep editing stays`() {
        renderGuard()
        composeRule.runOnIdle { dirty = true }

        listOf(::topBarBack, ::systemBack).forEach { back ->
            back()
            composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesKeepEditing).performClick()
            composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesDialog).assertDoesNotExist()
        }

        composeRule.runOnIdle { assertEquals(emptyList<String>(), exits) }
    }

    @Test
    fun `discard after top bar or system Back leaves the editor once`() {
        renderGuard()
        composeRule.runOnIdle { dirty = true }

        listOf(::topBarBack, ::systemBack).forEach { back ->
            exits.clear()
            back()
            composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesDiscard).performClick()
            composeRule.runOnIdle { assertEquals(listOf("editor"), exits) }
        }
    }

    @Test
    fun `top bar and system Back leave at once after a save`() {
        renderGuard()
        composeRule.runOnIdle { dirty = true }
        composeRule.runOnIdle { dirty = false }

        topBarBack()
        systemBack()

        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesDialog).assertDoesNotExist()
        composeRule.runOnIdle { assertEquals(listOf("editor", "host"), exits) }
    }

    private fun topBarBack() {
        composeRule.onNodeWithTag("top-bar-back").performClick()
    }

    private fun systemBack() {
        composeRule.runOnIdle { backDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun renderGuard() {
        composeRule.setContent {
            RipDpiTheme {
                backDispatcher = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                BackHandler { exits += "host" }
                val requestBack = unsavedChangesBack(dirty) { exits += "editor" }
                Box(Modifier.testTag("top-bar-back").size(48.dp).clickable(onClick = requestBack))
            }
        }
    }

    private fun render(
        onKeepEditing: () -> Unit,
        onDiscard: () -> Unit,
    ) {
        composeRule.setContent {
            RipDpiTheme {
                UnsavedChangesDialog(
                    onKeepEditing = onKeepEditing,
                    onDiscard = onDiscard,
                )
            }
        }
    }
}
