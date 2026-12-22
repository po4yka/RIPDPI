package com.poyka.ripdpi.ui.screens.connection.editors

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screens.connection.imports.SubscriptionAddScreen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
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
class RelayEditorScaffoldTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var exits = 0

    @Test
    fun `an editor with changed input asks before its top bar closes it`() {
        composeRule.setContent { RipDpiTheme { Editor(dirty = true) } }
        assertBackAsks()
    }

    @Test
    fun `an unchanged editor closes at once`() {
        composeRule.setContent { RipDpiTheme { Editor(dirty = false) } }
        assertBackLeaves()
    }

    @Test
    fun `a typed subscription link is not dropped without asking`() {
        composeRule.setContent { RipDpiTheme { Subscription("https://example.com/sub") } }
        assertBackAsks()
    }

    @Test
    fun `an empty subscription form closes at once`() {
        composeRule.setContent { RipDpiTheme { Subscription("") } }
        assertBackLeaves()
    }

    @Composable
    private fun Editor(dirty: Boolean) {
        RelayEditorScaffold(
            actionTag = "save",
            route = Route.AnyTlsProfile,
            title = "Editor",
            saveLabel = "Save",
            status = RelayEditorStatus(complete = true, saving = false, dirty = dirty, failed = false),
            onBack = { exits++ },
            onSave = {},
        ) {}
    }

    @Composable
    private fun Subscription(url: String) {
        SubscriptionAddScreen(url = url, onUrlChange = {}, onBack = { exits++ }, onContinue = {})
    }

    private fun assertBackAsks() {
        back()
        composeRule.runOnIdle { assertEquals(0, exits) }
        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesDiscard).performClick()
        composeRule.runOnIdle { assertEquals(1, exits) }
    }

    private fun assertBackLeaves() {
        back()
        composeRule.runOnIdle { assertEquals(1, exits) }
    }

    private fun back() {
        val label = RuntimeEnvironment.getApplication().getString(R.string.navigation_back)
        composeRule.onNodeWithContentDescription(label).performClick()
    }
}
