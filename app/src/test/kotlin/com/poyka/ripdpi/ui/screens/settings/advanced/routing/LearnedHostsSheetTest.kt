package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.poyka.ripdpi.service.session.config.LearnedHostActionResult
import com.poyka.ripdpi.service.session.config.LearnedHostCursor
import com.poyka.ripdpi.service.session.config.LearnedHostEntry
import com.poyka.ripdpi.service.session.config.LearnedHostGroupStats
import com.poyka.ripdpi.service.session.config.LearnedHostList
import com.poyka.ripdpi.service.session.config.LearnedHostsController
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-w411dp-h891dp")
class LearnedHostsSheetTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `recheck reports a silent host and forgetting the other network preserves the current record`() {
        val viewModel = LearnedHostsViewModel(HostStore())
        compose.setContent { RipDpiTheme { LearnedHostsRoute({}, viewModel) } }
        compose.onNodeWithContentDescription("Current network wifi", substring = true).performClick()
        compose.onNodeWithText("Route 3 · 7 succeeded · 2 failed").assertIsDisplayed()
        compose.onNodeWithText("Recheck").performClick()
        compose.onNodeWithText("No response from example.org.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Network mobile", substring = true).performClick()
        compose.onNodeWithText("Recheck").assertIsNotEnabled()
        compose.onNodeWithText("Forget").performClick()
        compose.onNodeWithText("Forget example.org?").assertIsDisplayed()
        val confirmDialog = isDialog() and hasAnyDescendant(hasText("Forget example.org?"))
        compose.onNode(hasText("Network mobile") and hasAnyAncestor(confirmDialog)).assertIsDisplayed()
        compose.onNodeWithText("Cancel", ignoreCase = true).performClick()
        compose.onNodeWithText("Forget").performClick()
        compose.onNode(hasText("Forget") and hasAnyAncestor(confirmDialog)).performClick()
        compose.onNodeWithContentDescription("Network mobile", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Current network wifi", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Forgot example.org on this network.").assertIsDisplayed()
    }

    @Test
    fun `retrying a read error can reveal an empty store`() {
        val controller =
            object : LearnedHostsController by HostStore() {
                var failed = false

                override suspend fun list(
                    after: LearnedHostCursor?,
                    query: String,
                ): LearnedHostList {
                    if (failed) return LearnedHostList.Available(emptyList())
                    failed = true
                    return LearnedHostList.Failed
                }
            }
        val viewModel = LearnedHostsViewModel(controller)
        compose.setContent { RipDpiTheme { LearnedHostsRoute({}, viewModel) } }
        compose.onNodeWithText("Could not load learned hosts.").assertIsDisplayed()
        compose.onNodeWithText("No learned hosts yet.").assertDoesNotExist()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("No learned hosts yet.").assertIsDisplayed()
    }
}

private class HostStore : LearnedHostsController {
    private val wifi =
        LearnedHostEntry(
            scope = "wifi",
            host = "example.org",
            canRecheck = true,
            preferredGroups = listOf(3),
            groupStats = mapOf(3 to LearnedHostGroupStats(7, 2, 0, 0, 0)),
            updatedAtMs = 0,
            blockedUntilMs = null,
            lastBlockSignal = null,
            lastBlockProvider = null,
        )
    private val entries = mutableListOf(wifi, wifi.copy(scope = "mobile", canRecheck = false))

    override suspend fun list(
        after: LearnedHostCursor?,
        query: String,
    ): LearnedHostList = LearnedHostList.Available(entries.toList())

    override suspend fun recheck(host: LearnedHostEntry): LearnedHostActionResult =
        if (host == wifi) LearnedHostActionResult.NoReply else LearnedHostActionResult.Unavailable

    override suspend fun forget(host: LearnedHostEntry): LearnedHostActionResult =
        if (entries.remove(host)) LearnedHostActionResult.Forgotten else LearnedHostActionResult.Stale
}
