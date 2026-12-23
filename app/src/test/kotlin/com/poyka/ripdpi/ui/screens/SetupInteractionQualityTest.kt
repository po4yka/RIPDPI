package com.poyka.ripdpi.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.profile.xray.XrayServiceModeOption
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.xray.XrayCapability
import com.poyka.ripdpi.subscription.SubscriptionDetailUiState
import com.poyka.ripdpi.subscription.SubscriptionExpiryItemUiState
import com.poyka.ripdpi.subscription.SubscriptionExpiryStatus
import com.poyka.ripdpi.subscription.SubscriptionExpirySummaryUiState
import com.poyka.ripdpi.ui.feature.connection.xray.XrayImportRestoreStatus
import com.poyka.ripdpi.ui.feature.connection.xray.XrayImportUiState
import com.poyka.ripdpi.ui.feature.settings.RememberedNetworksUiState
import com.poyka.ripdpi.ui.screens.connection.imports.SubscriptionImportConfirmScreen
import com.poyka.ripdpi.ui.screens.connection.imports.SubscriptionImportConfirmUiState
import com.poyka.ripdpi.ui.screens.connection.imports.XrayProfileImportScreen
import com.poyka.ripdpi.ui.screens.connection.imports.stringIdFor
import com.poyka.ripdpi.ui.screens.connection.subscription.SubscriptionStatusScreen
import com.poyka.ripdpi.ui.screens.connection.subscription.SubscriptionStatusUiState
import com.poyka.ripdpi.ui.screens.settings.routes.AppPickerSheet
import com.poyka.ripdpi.ui.screens.settings.routes.InstalledAppItem
import com.poyka.ripdpi.ui.screens.settings.routes.RoutesScreen
import com.poyka.ripdpi.ui.screens.settings.routes.RoutesUiState
import com.poyka.ripdpi.ui.screens.settings.routes.RuleEditorFailure
import com.poyka.ripdpi.ui.screens.settings.routes.RuleEditorPersistenceActions
import com.poyka.ripdpi.ui.screens.settings.routes.RuleEditorScreen
import com.poyka.ripdpi.ui.screens.settings.routes.RuleEditorUiState
import com.poyka.ripdpi.ui.screens.settings.routes.RuleRow
import com.poyka.ripdpi.ui.screens.settings.routes.networks.RememberedNetworksScreen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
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
@Config(sdk = [35], qualifiers = "w411dp-h1200dp")
class SetupInteractionQualityTest {
    @get:Rule val composeRule = createComposeRule()

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `routing switch names the rule and does not edit it`() {
        var toggles = 0
        var edits = 0
        composeRule.setContent {
            RipDpiTheme {
                RoutesScreen(
                    state =
                        RoutesUiState(
                            rows = persistentListOf(RuleRow(RuleEntity(id = 1, name = "Video"), "Proxy")),
                        ),
                    onBack = {},
                    onAddRule = {},
                    onEditRule = { edits++ },
                    onToggleEnabled = { toggles++ },
                    onDelete = {},
                    onReorder = {},
                )
            }
        }
        composeRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch) and hasContentDescription("Video"),
            ).performClick()
        assertEquals(1, toggles)
        assertEquals(0, edits)

        composeRule.onNodeWithText(text(R.string.routes_edit_rule)).performClick()
        assertEquals(1, edits)
    }

    @Test
    fun `stored rule with an app shows why it cannot be applied until the app is cleared`() {
        val stored = RuleEntity(id = 7, domains = "a.example", packages = setOf("com.example.app"))
        var state by mutableStateOf(
            RuleEditorUiState(
                ruleId = stored.id,
                domains = stored.domains,
                packages = persistentSetOf("com.example.app"),
                loaded = true,
                loadedRule = stored,
            ),
        )
        var saves = 0
        composeRule.setContent {
            RipDpiTheme {
                RuleEditorScreen(
                    state = state,
                    onBack = {},
                    onNameChange = {},
                    onEnabledChange = {},
                    onDomainsChange = {},
                    onIpCidrsChange = {},
                    onPortsChange = {},
                    onSourcePortsChange = {},
                    onNetworkChange = {},
                    onProcessNameChange = {},
                    onPackagesChange = {},
                    onOutboundChange = {},
                    persistenceActions = RuleEditorPersistenceActions(save = { saves++ }),
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.rule_error_unsupported)).assertIsDisplayed()
        composeRule.onNodeWithTag(RipDpiTestTags.RuleEditorSave).performClick()
        composeRule.runOnIdle { assertEquals(0, saves) }

        state = state.copy(packages = persistentSetOf())
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.rule_error_unsupported)).assertDoesNotExist()
        composeRule.onNodeWithTag(RipDpiTestTags.RuleEditorSave).performClick()
        composeRule.runOnIdle { assertEquals(1, saves) }
    }

    @Test
    fun `rule list marks only the enabled rule that blocks the start`() {
        val broken = RuleEntity(id = 1, name = "Broken", domains = "domain_regex:^a$")
        composeRule.setContent {
            RipDpiTheme {
                RoutesScreen(
                    state =
                        RoutesUiState(
                            rows =
                                persistentListOf(
                                    RuleRow(broken, "Proxy"),
                                    RuleRow(broken.copy(id = 2, name = "Off", enabled = false), "Proxy"),
                                    RuleRow(RuleEntity(id = 3, name = "Good", domains = "a.example"), "Proxy"),
                                ),
                        ),
                    onBack = {},
                    onAddRule = {},
                    onEditRule = {},
                    onToggleEnabled = {},
                    onDelete = {},
                    onReorder = {},
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.routes_rule_blocks_start)).assertIsDisplayed()
    }

    @Test
    fun `routing rule delete waits for confirmation`() {
        val deleted = mutableListOf<RuleEntity>()
        val rule = RuleEntity(id = 7, name = "Video")
        composeRule.setContent {
            RipDpiTheme {
                RoutesScreen(
                    state = RoutesUiState(rows = persistentListOf(RuleRow(rule, "Proxy"))),
                    onBack = {},
                    onAddRule = {},
                    onEditRule = {},
                    onToggleEnabled = {},
                    onDelete = { deleted += it },
                    onReorder = {},
                )
            }
        }
        val deleteLabel = text(R.string.rule_editor_delete)
        composeRule.onNodeWithText(deleteLabel).performClick()
        composeRule.onNodeWithText(text(R.string.routes_delete_confirm_title)).assertExists()
        assertEquals(emptyList<RuleEntity>(), deleted)

        composeRule.onNode(hasText(deleteLabel) and hasAnyAncestor(isDialog())).performClick()
        composeRule.runOnIdle { assertEquals(listOf(rule), deleted) }
    }

    @Test
    fun `capability information has no action`() {
        val capability = XrayCapability.entries.first()
        composeRule.setContent {
            RipDpiTheme {
                XrayProfileImportScreen(
                    uiState =
                        XrayImportUiState(
                            selectedOption = XrayServiceModeOption.XrayVpn,
                            restoreStatus = XrayImportRestoreStatus.Ready,
                            acceptedConfigReady = true,
                            capabilities = persistentListOf(capability),
                        ),
                    onBack = {},
                    onSelectOption = {},
                    onRawInputChange = {},
                    onValidate = {},
                    onRetryRestore = {},
                    onConfirm = {},
                )
            }
        }
        composeRule.onNodeWithText(text(stringIdFor(capability.titleKey))).performScrollTo().assertHasNoClickAction()
    }

    @Test
    fun `remembered networks shows progress before data arrives`() {
        composeRule.setContent {
            RipDpiTheme {
                RememberedNetworksScreen(RememberedNetworksUiState(), {}, {}, {})
            }
        }
        composeRule.onNode(hasContentDescription(text(R.string.cd_loading))).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.RememberedNetworksEmpty).assertDoesNotExist()
    }

    @Test
    fun `app picker explains an unmatched query and clears it without losing selection`() {
        var picked: Set<String>? = null
        composeRule.setContent {
            RipDpiTheme {
                AppPickerSheet(
                    apps = listOf(InstalledAppItem("video.app", "Video")),
                    initialSelection = setOf("video.app"),
                    onConfirm = { picked = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.onNodeWithTag(RipDpiTestTags.AppPickerSearch).performTextReplacement("unmatched")
        composeRule.onNodeWithText(text(R.string.ui_app_picker_no_matches)).assertExists()
        composeRule.onNodeWithText(text(R.string.ui_app_picker_clear_search)).performClick()
        composeRule.onNodeWithText("Video").assertExists()
        composeRule.onNodeWithText(text(R.string.app_picker_done)).performClick()
        assertEquals(setOf("video.app"), picked)
    }

    @Test
    fun `rule load failure offers a named retry action`() {
        var retries = 0
        composeRule.setContent {
            RipDpiTheme {
                RuleEditorScreen(
                    state = RuleEditorUiState(failure = RuleEditorFailure.Load),
                    onBack = {},
                    onNameChange = {},
                    onEnabledChange = {},
                    onDomainsChange = {},
                    onIpCidrsChange = {},
                    onPortsChange = {},
                    onSourcePortsChange = {},
                    onNetworkChange = {},
                    onProcessNameChange = {},
                    onPackagesChange = {},
                    onOutboundChange = {},
                    persistenceActions = RuleEditorPersistenceActions(save = {}, retryLoad = { retries++ }),
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.ui_rule_load_failed_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.startup_recovery_retry)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `saving an empty rule shows the warning at the top`() {
        composeRule.setContent {
            RipDpiTheme {
                RuleEditorScreen(
                    state = RuleEditorUiState(loaded = true),
                    onBack = {},
                    onNameChange = {},
                    onEnabledChange = {},
                    onDomainsChange = {},
                    onIpCidrsChange = {},
                    onPortsChange = {},
                    onSourcePortsChange = {},
                    onNetworkChange = {},
                    onProcessNameChange = {},
                    onPackagesChange = {},
                    onOutboundChange = {},
                    persistenceActions = RuleEditorPersistenceActions(save = {}),
                )
            }
        }
        composeRule.onNodeWithTag(RipDpiTestTags.RuleEditorSave).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.rule_editor_empty_error_title)).assertIsDisplayed()
    }

    @Test
    fun `rule save failure retains the editable form`() {
        composeRule.setContent {
            RipDpiTheme {
                RuleEditorScreen(
                    state =
                        RuleEditorUiState(
                            loaded = true,
                            domains = "retained.example",
                            failure = RuleEditorFailure.Save,
                        ),
                    onBack = {},
                    onNameChange = {},
                    onEnabledChange = {},
                    onDomainsChange = {},
                    onIpCidrsChange = {},
                    onPortsChange = {},
                    onSourcePortsChange = {},
                    onNetworkChange = {},
                    onProcessNameChange = {},
                    onPackagesChange = {},
                    onOutboundChange = {},
                    persistenceActions = RuleEditorPersistenceActions(save = {}),
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.ui_rule_save_failed_title)).assertExists()
        composeRule.onNodeWithText("retained.example").performScrollTo().assertExists()
    }

    @Test
    fun `new empty rule is titled new and warns only after a save attempt`() {
        var saves = 0
        composeRule.setContent {
            RipDpiTheme {
                RuleEditorScreen(
                    state = RuleEditorUiState(loaded = true),
                    onBack = {},
                    onNameChange = {},
                    onEnabledChange = {},
                    onDomainsChange = {},
                    onIpCidrsChange = {},
                    onPortsChange = {},
                    onSourcePortsChange = {},
                    onNetworkChange = {},
                    onProcessNameChange = {},
                    onPackagesChange = {},
                    onOutboundChange = {},
                    persistenceActions = RuleEditorPersistenceActions(save = { saves++ }),
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.title_rule_editor_new)).assertExists()
        composeRule.onNodeWithText(text(R.string.rule_editor_empty_error_title)).assertDoesNotExist()

        composeRule.onNode(hasScrollToKeyAction()).performScrollToKey("rule_editor_actions")
        composeRule.onNodeWithTag(RipDpiTestTags.RuleEditorSave).performClick()

        composeRule.onNode(hasScrollToKeyAction()).performScrollToKey("rule_editor_empty_warning")
        composeRule.onNodeWithText(text(R.string.rule_editor_empty_error_title)).assertExists()
        assertEquals(0, saves)
    }

    @Test
    fun `subscription link without a url shows the empty import state`() {
        composeRule.setContent {
            RipDpiTheme {
                SubscriptionImportConfirmScreen(
                    uiState = SubscriptionImportConfirmUiState(url = ""),
                    onBack = {},
                    onConfirm = {},
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.import_profile_confirm_empty_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.import_confirm_add_action)).assertDoesNotExist()
    }

    @Test
    fun `failed subscription check names the HTTP status and then offers Add`() {
        composeRule.setContent {
            RipDpiTheme {
                SubscriptionImportConfirmScreen(
                    uiState =
                        SubscriptionImportConfirmUiState(
                            url = "https://sub.example/feed",
                            importFailed = true,
                            refreshFailure = com.poyka.ripdpi.data.SubscriptionRefreshFailure.UNREACHABLE,
                            httpStatus = 404,
                            checked = true,
                        ),
                    onBack = {},
                    onConfirm = {},
                )
            }
        }
        val message =
            RuntimeEnvironment.getApplication().getString(R.string.import_subscription_failed_http, 404)
        composeRule.onNodeWithText(message).assertExists()
        composeRule.onNodeWithText(text(R.string.import_confirm_add_action)).assertExists()
    }

    @Test
    fun `checked subscription shows its title and server count before Add`() {
        var checks = 0
        var state by mutableStateOf(SubscriptionImportConfirmUiState(url = "https://sub.example/feed"))
        composeRule.setContent {
            RipDpiTheme {
                SubscriptionImportConfirmScreen(
                    uiState = state,
                    onBack = {},
                    onConfirm = {},
                    onCheck = { checks++ },
                )
            }
        }
        composeRule.onNodeWithText("sub.example").assertExists()
        composeRule.onNodeWithText(text(R.string.import_confirm_add_action)).assertDoesNotExist()
        composeRule.onNodeWithTag(RipDpiTestTags.SubscriptionImportCheck).performClick()
        assertEquals(1, checks)

        state = state.copy(fetchedTitle = "Fleet", serverCount = 3, checked = true)
        val servers =
            RuntimeEnvironment.getApplication().resources.getQuantityString(R.plurals.import_subscription_servers, 3, 3)
        composeRule.onNodeWithText("Fleet").assertExists()
        composeRule.onNodeWithText(servers, substring = true).assertExists()
        composeRule.onNodeWithText(text(R.string.import_confirm_add_action)).assertExists()
    }

    @Test
    fun `all subscription refresh actions are disabled while one group refreshes`() {
        val details =
            SubscriptionDetailUiState(
                "redacted",
                "redacted",
                false,
                false,
                true,
                null,
                0,
                null,
                null,
            )
        val summary =
            SubscriptionExpirySummaryUiState(
                items =
                    persistentListOf(
                        SubscriptionExpiryItemUiState(
                            "first",
                            "First",
                            0,
                            SubscriptionExpiryStatus.UNKNOWN,
                            null,
                            details,
                            null,
                        ),
                        SubscriptionExpiryItemUiState(
                            "second",
                            "Second",
                            0,
                            SubscriptionExpiryStatus.UNKNOWN,
                            null,
                            details,
                            null,
                        ),
                    ),
            )
        composeRule.setContent {
            RipDpiTheme {
                SubscriptionStatusScreen(
                    SubscriptionStatusUiState(summary, refreshingGroupId = "first"),
                    {},
                    {},
                    {},
                    {},
                    {},
                    {},
                )
            }
        }
        val nodes = composeRule.onAllNodesWithText(text(R.string.subscription_status_refresh_action))
        nodes[0].assertIsNotEnabled()
        nodes[1].assertIsNotEnabled()
    }
}
