package com.poyka.ripdpi.ui.screens.connection.subscription

import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupType
import com.poyka.ripdpi.data.Subscription
import com.poyka.ripdpi.data.SubscriptionKind
import com.poyka.ripdpi.subscription.SubscriptionOptions
import com.poyka.ripdpi.subscription.SubscriptionUpdateOptions
import com.poyka.ripdpi.subscription.subscriptionDetailUiState
import com.poyka.ripdpi.subscription.subscriptionExpiryUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class SubscriptionStatusScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `subscription link is redacted until reveal is explicitly requested`() {
        var revealRequests = 0
        val uiState = mutableStateOf(state(expiry = Now + EightDaysMillis))
        composeRule.setContent {
            RipDpiTheme {
                SubscriptionStatusScreen(
                    uiState = uiState.value,
                    onBack = {},
                    onToggleSecrets = {
                        revealRequests++
                        uiState.value = state(expiry = Now + EightDaysMillis, revealSecrets = true)
                    },
                    onRefresh = {},
                    onDelete = {},
                    onAddSubscription = {},
                    migrationContent = {},
                )
            }
        }

        composeRule.onNodeWithText(FixtureLink).assertDoesNotExist()
        composeRule.onNodeWithText(FixtureToken, substring = true).assertDoesNotExist()
        composeRule
            .onNodeWithText("https://...", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.subscription_status_reveal_secrets))
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle { assertEquals(1, revealRequests) }

        composeRule
            .onNodeWithText(string(R.string.subscription_status_url_format, FixtureLink))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.subscription_status_token_format, FixtureToken))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `expired subscription offers manual refresh and replacement guidance`() {
        var refreshedGroup = ""
        render(uiState = state(expiry = Now), onRefresh = { refreshedGroup = it })

        composeRule
            .onNodeWithText(string(R.string.subscription_status_replacement_help))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.subscription_status_refresh_action))
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle { assertEquals(GroupId, refreshedGroup) }
    }

    @Test
    fun `expired bootstrap cannot be refreshed from the status screen`() {
        render(uiState = state(expiry = Now, kind = SubscriptionKind.BOOTSTRAP))

        composeRule
            .onNodeWithText(string(R.string.subscription_status_refresh_action))
            .assertDoesNotExist()
    }

    @Test
    fun `active subscription exposes shared refresh action`() {
        var refreshedGroup = ""
        render(
            uiState = state(expiry = Now + EightDaysMillis),
            onRefresh = { refreshedGroup = it },
        )

        composeRule
            .onNodeWithText(
                string(
                    R.string.subscription_status_refresh_format,
                    string(R.string.subscription_status_refresh_ready),
                ),
            ).performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.subscription_status_refresh_action))
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle { assertEquals(GroupId, refreshedGroup) }
    }

    @Test
    fun `update interval below the minimum cannot be saved`() {
        val update = SubscriptionUpdateOptions(automatic = true, intervalMinutes = 60, userAgent = "")
        var saved: SubscriptionOptions? = null
        render(
            uiState =
                state(expiry = Now + EightDaysMillis)
                    .copy(options = persistentMapOf(GroupId to SubscriptionOptions(update, check = null))),
            onSaveOptions = { _, options -> saved = options },
        )
        composeRule.onNodeWithText(string(R.string.relay_editor_advanced)).performScrollTo().performClick()
        val interval = composeRule.onNode(hasSetTextAction() and hasText("60"))
        val save = composeRule.onNodeWithText(string(R.string.config_save))

        interval.performScrollTo().performTextReplacement("14")
        save.performScrollTo().assertIsNotEnabled()

        composeRule.onNode(hasSetTextAction() and hasText("14")).performTextReplacement("15")
        save.performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(update.copy(intervalMinutes = 15), saved?.update) }
    }

    @Test
    fun `source editor reports an unusable link in a secure window`() {
        val opened = mutableListOf<String>()
        val edit = mutableStateOf<SubscriptionSourceEdit?>(null)
        composeRule.setContent {
            RipDpiTheme {
                SubscriptionStatusScreen(
                    uiState =
                        state(expiry = Now + EightDaysMillis)
                            .copy(
                                options = persistentMapOf(GroupId to SubscriptionOptions()),
                                sourceEdit = edit.value,
                            ),
                    onBack = {},
                    onToggleSecrets = {},
                    onRefresh = {},
                    onDelete = {},
                    onAddSubscription = {},
                    onOpenSource = {
                        opened += it
                        edit.value = SubscriptionSourceEdit(it, "Phone subscription", FixtureLink)
                    },
                    onEditSource = { edit.value = it },
                    migrationContent = {},
                )
            }
        }
        composeRule.onNodeWithText(string(R.string.relay_editor_advanced)).performScrollTo().performClick()
        composeRule.onNodeWithText(string(R.string.subscription_edit_title)).performScrollTo().performClick()

        composeRule
            .onNodeWithTag(
                RipDpiTestTags.SubscriptionEditLink,
            ).performTextReplacement("http://plain.example/sub")
        composeRule.onNodeWithText(string(R.string.subscription_add_url_invalid)).assertExists()
        composeRule.runOnIdle {
            assertEquals(listOf(GroupId), opened)
            val flags =
                ShadowDialog
                    .getLatestDialog()
                    .window!!
                    .attributes.flags
            assertTrue(flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
        composeRule
            .onNodeWithTag(RipDpiTestTags.SubscriptionEditLink)
            .performTextReplacement("https://moved.example/sub")
        composeRule.onNodeWithText(string(R.string.subscription_add_url_invalid)).assertDoesNotExist()
    }

    @Test
    fun `empty status offers adding a subscription`() {
        var addRequests = 0
        render(uiState = SubscriptionStatusUiState(), onAddSubscription = { addRequests++ })

        composeRule
            .onNodeWithText(string(R.string.import_subscription_confirm_title))
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle { assertEquals(1, addRequests) }
    }

    private fun render(
        uiState: SubscriptionStatusUiState,
        onToggleSecrets: () -> Unit = {},
        onRefresh: (String) -> Unit = {},
        onAddSubscription: () -> Unit = {},
        onSaveOptions: (String, SubscriptionOptions) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            RipDpiTheme {
                SubscriptionStatusScreen(
                    uiState = uiState,
                    onBack = {},
                    onToggleSecrets = onToggleSecrets,
                    onRefresh = onRefresh,
                    onDelete = {},
                    onAddSubscription = onAddSubscription,
                    onSaveOptions = onSaveOptions,
                    migrationContent = {},
                )
            }
        }
    }

    private fun state(
        expiry: Long,
        revealSecrets: Boolean = false,
        kind: SubscriptionKind = SubscriptionKind.LONG_LIVED,
    ): SubscriptionStatusUiState {
        val subscription =
            Subscription(
                link = FixtureLink,
                token = FixtureToken,
                tokenExpiresAtEpochMillis = expiry,
                kind = kind,
            )
        val group =
            ProxyGroup(
                id = GroupId,
                name = "Phone subscription",
                type = ProxyGroupType.SUBSCRIPTION,
                order = 0,
                isSelector = false,
                subscription = subscription,
            )
        val summary = subscriptionExpiryUiState(listOf(group), Now)
        return SubscriptionStatusUiState(
            summary =
                summary.copy(
                    items =
                        summary.items
                            .map { item ->
                                item.copy(
                                    details = subscriptionDetailUiState(subscription, revealSecrets),
                                )
                            }.toImmutableList(),
                ),
            secretsRevealed = revealSecrets,
        )
    }

    private fun string(
        id: Int,
        vararg arguments: Any,
    ): String = RuntimeEnvironment.getApplication().getString(id, *arguments)

    private companion object {
        const val GroupId = "subscription-group"
        const val FixtureLink = "https://subscription.example/sub/fixture-token"
        const val FixtureToken = "fixture-token"
        const val Now = 1_800_000_000_000L
        const val EightDaysMillis = 8L * 24L * 60L * 60L * 1_000L
    }
}
