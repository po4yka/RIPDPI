package com.poyka.ripdpi.ui.feature.connection

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.ui.feature.connection.relay.RelayProfileUiState
import com.poyka.ripdpi.ui.feature.connection.xray.ActiveExit
import com.poyka.ripdpi.ui.feature.connection.xray.ConnectionExternalProvider
import com.poyka.ripdpi.ui.screens.connection.ConnectionPath
import com.poyka.ripdpi.ui.screens.connection.ConnectionProfileActions
import com.poyka.ripdpi.ui.screens.connection.ConnectionScreen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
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
class ConnectionPathSelectionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val defaultDraft = AppSettingsSerializer.defaultValue.toConfigDraft()

    @Test
    fun `path control follows the active relay and switches the path`() {
        val selected = mutableListOf<String>()
        var directSelections = 0
        var relayActive by mutableStateOf(true)
        composeRule.setContent {
            RipDpiTheme {
                ConnectionScreen(
                    uiState =
                        ConnectionUiState(
                            activeRelayEnabled = relayActive,
                            activeRelayProfileId = "saved",
                            vpnProfiles =
                                persistentListOf(
                                    RelayProfileUiState(
                                        id = "saved",
                                        kind = "trojan",
                                        kindLabel = "Trojan",
                                        jurisdiction = "",
                                        operatorName = "",
                                    ),
                                ),
                        ),
                    onModeSelected = {},
                    onPresetSelected = {},
                    onOpenConfigEditor = {},
                    onRetestStrategies = {},
                    onPasteServerLink = {},
                    profileActions =
                        ConnectionProfileActions(
                            select = { selected += it },
                            selectDirect = { directSelections += 1 },
                        ),
                )
            }
        }
        val directTag = RipDpiTestTags.connectionPath(ConnectionPath.Direct.stableKey)
        val relayTag = RipDpiTestTags.connectionPath(ConnectionPath.Relay.stableKey)

        composeRule.onNodeWithTag(relayTag).assertIsSelected()
        composeRule.onNodeWithTag(directTag).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(1, directSelections)
            relayActive = false
        }
        composeRule.onNodeWithTag(directTag).assertIsSelected()

        composeRule.onNodeWithTag(relayTag).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf("saved"), selected) }
        composeRule.onNodeWithTag(directTag).assertIsSelected()
    }

    @Test
    fun `external provider shows as the active relay path and direct turns it off`() {
        var directSelections = 0
        composeRule.setContent {
            RipDpiTheme {
                ConnectionScreen(
                    uiState =
                        ConnectionUiState(
                            activeExternalProvider = ConnectionExternalProvider.AmneziaWg,
                            presets = buildConfigPresets(defaultDraft),
                            draft = defaultDraft,
                        ),
                    onModeSelected = {},
                    onPresetSelected = {},
                    onOpenConfigEditor = {},
                    onRetestStrategies = {},
                    onPasteServerLink = {},
                    profileActions = ConnectionProfileActions(selectDirect = { directSelections += 1 }),
                )
            }
        }

        assertEquals(2, composeRule.onAllNodesWithText("AmneziaWG", useUnmergedTree = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag(RipDpiTestTags.connectionPath("relay")).assertIsSelected()
        composeRule.onNodeWithTag(RipDpiTestTags.connectionPath("direct")).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, directSelections) }
    }

    @Test
    fun `active subscription member shows as the relay path with its name and kind`() {
        composeRule.setContent {
            RipDpiTheme {
                ConnectionScreen(
                    uiState =
                        ConnectionUiState(
                            activeExit = ActiveExit("Home Hysteria", "Hysteria2"),
                            presets = buildConfigPresets(defaultDraft),
                            draft = defaultDraft,
                        ),
                    onModeSelected = {},
                    onPresetSelected = {},
                    onOpenConfigEditor = {},
                    onRetestStrategies = {},
                    onPasteServerLink = {},
                    profileActions = ConnectionProfileActions(),
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.connectionPath("relay")).assertIsSelected()
        assertEquals(
            1,
            composeRule.onAllNodesWithText("Home Hysteria", useUnmergedTree = true).fetchSemanticsNodes().size,
        )
        assertEquals(1, composeRule.onAllNodesWithText("Hysteria2", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `relay without a saved profile stays on relay after choosing the recommended preset`() {
        val manualDraft = defaultDraft.copy(proxyPort = "1081")
        composeRule.setContent {
            RipDpiTheme {
                ConnectionScreen(
                    uiState = ConnectionUiState(presets = buildConfigPresets(manualDraft), draft = manualDraft),
                    onModeSelected = {},
                    onPresetSelected = {},
                    onOpenConfigEditor = {},
                    onRetestStrategies = {},
                    onPasteServerLink = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.connectionPath("relay")).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.connectionPath("relay")).assertIsSelected()

        composeRule.onNodeWithTag(RipDpiTestTags.ConnectionProfileChange).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.connectionPreset("recommended")).performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.ConnectionPresetResetConfirm).performClick()

        composeRule.onNodeWithTag(RipDpiTestTags.connectionPath("relay")).assertIsSelected()
    }

    @Test
    fun `strategy row shows auto only for an untouched guided chain`() {
        val default = AppSettingsSerializer.defaultValue.toConfigDraft()
        var uiPersona by mutableStateOf("simple")
        var draft by mutableStateOf(default)
        composeRule.setContent {
            RipDpiTheme {
                ConnectionScreen(
                    uiState =
                        ConnectionUiState(
                            uiPersona = uiPersona,
                            presets = buildConfigPresets(draft),
                            draft = draft,
                        ),
                    onModeSelected = {},
                    onPresetSelected = {},
                    onOpenConfigEditor = {},
                    onRetestStrategies = {},
                    onPasteServerLink = {},
                )
            }
        }

        fun assertStrategy(value: String) =
            composeRule
                .onNodeWithTag(RipDpiTestTags.ConnectionDirectDesync)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value))

        assertStrategy("Auto (recommended)")

        composeRule.runOnIdle { draft = default.withChainDsl("[tcp]\nfake host") }
        assertStrategy("tcp: fake(host)")

        composeRule.runOnIdle {
            draft = default
            uiPersona = "advanced"
        }
        assertStrategy(default.chainSummary)
    }

    @Test
    fun `command line override warning is visible without expanding anything`() {
        val cliDraft = AppSettingsSerializer.defaultValue.toConfigDraft().copy(useCommandLineSettings = true)
        composeRule.setContent {
            RipDpiTheme {
                ConnectionScreen(
                    uiState = ConnectionUiState(presets = buildConfigPresets(cliDraft), draft = cliDraft),
                    onModeSelected = {},
                    onPresetSelected = {},
                    onOpenConfigEditor = {},
                    onRetestStrategies = {},
                    onPasteServerLink = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.ConnectionCliOverrideBanner).assertExists()
    }
}
