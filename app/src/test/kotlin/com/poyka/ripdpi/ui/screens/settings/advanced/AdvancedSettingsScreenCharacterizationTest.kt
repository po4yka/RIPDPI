package com.poyka.ripdpi.ui.screens.settings.advanced

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import com.poyka.ripdpi.data.HostPackCatalog
import com.poyka.ripdpi.data.HostPackCatalogSnapshot
import com.poyka.ripdpi.data.HostPackPreset
import com.poyka.ripdpi.service.session.config.ProfileAddressResult
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.StrategyPackCatalogUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedNotice
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsActions
import com.poyka.ripdpi.ui.screens.settings.main.ProfileAddressInput
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting
import com.poyka.ripdpi.ui.screens.settings.options.advancedInput
import com.poyka.ripdpi.ui.screens.settings.options.advancedSave
import com.poyka.ripdpi.ui.screens.settings.options.advancedToggle
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AdvancedSettingsScreenCharacterizationTest {
    @get:Rule
    val composeRule = createComposeRule()

    // -- Section presence --

    @Test
    fun `diagnostics section renders`() {
        setScreen()

        scrollToKey("advanced_diagnostics_history")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("diagnostics_history")).assertExists()
    }

    @Test
    fun `overrides section renders`() {
        setScreen()

        scrollToKey("advanced_overrides")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("overrides")).assertExists()
    }

    @Test
    fun `proxy section renders`() {
        setScreen()

        scrollToKey("advanced_proxy")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("proxy")).assertExists()
    }

    @Test
    fun `desync section renders`() {
        setScreen()

        scrollToKey("advanced_desync")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("bypass_strategy")).assertExists()
    }

    @Test
    fun `protocols section renders`() {
        setScreen()

        scrollToKey("advanced_protocols")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("protocols")).assertExists()
    }

    @Test
    fun `host learning section renders`() {
        setScreen()

        scrollToKey("advanced_host_autolearn")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("host_autolearn")).assertExists()
    }

    @Test
    fun `network strategy memory section renders`() {
        setScreen()

        scrollToKey("advanced_network_strategy_memory")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("network_strategy_memory")).assertExists()
    }

    @Test
    fun `strategy packs section renders`() {
        setScreen()

        scrollToKey("advanced_strategy_packs")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("strategy_packs")).assertExists()
    }

    @Test
    fun `strategy config entry is reachable from advanced settings`() {
        var opened = false
        setScreen(onOpenStrategyConfig = { opened = true })

        scrollToKey("advanced_tools")
        composeRule.onNodeWithTag(RipDpiTestTags.SettingsStrategyConfig).assertExists().performClick()

        assertTrue(opened)
    }

    @Test
    fun `raw bypass strategy links to the strategy config editor`() {
        var opened = false
        setScreen(onOpenStrategyConfig = { opened = true })

        scrollToKey("advanced_desync")
        composeRule.onNodeWithText("Bypass strategy: ", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Bypass strategy").performScrollTo().performClick()

        assertTrue(opened)
    }

    // -- Command-line override banner --

    @Test
    fun `command line enabled shows restricted banner`() {
        setScreen(uiState = SettingsUiState(enableCmdSettings = true))

        scrollToKey("advanced_settings_warning")
        composeRule.onNodeWithTag(RipDpiTestTags.AdvancedCommandLineWarning).assertExists()
    }

    @Test
    fun `command line disabled hides restricted banner`() {
        setScreen(uiState = SettingsUiState(enableCmdSettings = false))

        composeRule.onNodeWithTag(RipDpiTestTags.AdvancedCommandLineWarning).assertDoesNotExist()
    }

    // -- Toggle callback --

    @Test
    fun `diagnostics toggle fires callback`() {
        val toggles = mutableListOf<Pair<AdvancedToggleSetting, Boolean>>()

        setScreen(
            uiState = SettingsUiState(diagnosticsMonitorEnabled = false),
            onToggleChanged = { setting, value -> toggles.add(setting to value) },
        )

        scrollToKey("advanced_diagnostics_history")
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DiagnosticsMonitorEnabled))
            .performClick()

        assertEquals(1, toggles.size)
        assertEquals(AdvancedToggleSetting.DiagnosticsMonitorEnabled, toggles[0].first)
        assertTrue(toggles[0].second)
    }

    // -- Diagnostics monitor toggle reflects state --

    @Test
    fun `diagnostics monitor on state`() {
        setScreen(uiState = SettingsUiState(diagnosticsMonitorEnabled = true))

        scrollToKey("advanced_diagnostics_history")
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DiagnosticsMonitorEnabled))
            .assertIsOn()
    }

    @Test
    fun `diagnostics monitor off state`() {
        setScreen(uiState = SettingsUiState(diagnosticsMonitorEnabled = false))

        scrollToKey("advanced_diagnostics_history")
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DiagnosticsMonitorEnabled))
            .assertIsOff()
    }

    // -- Command-line toggle state --

    @Test
    fun `command line toggle is on when enabled`() {
        setScreen(uiState = SettingsUiState(enableCmdSettings = true))

        scrollToKey("advanced_overrides")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.UseCommandLine)).assertIsOn()
    }

    // -- Protocol toggles --

    @Test
    fun `protocol toggle state reflects ui state`() {
        setScreen(
            uiState = SettingsUiState(desyncHttp = true, desyncHttps = false, desyncUdp = false),
        )

        scrollToKey("advanced_protocols")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttp)).assertIsOn()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttps)).assertIsOff()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncUdp)).assertIsOff()
    }

    @Test
    fun `protocol toggles enabled when visual editing active`() {
        setScreen(
            uiState = SettingsUiState(enableCmdSettings = false, desyncHttp = true),
        )

        scrollToKey("advanced_protocols")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttp)).assertIsEnabled()
    }

    @Test
    fun `protocol toggles disabled under command line mode`() {
        setScreen(
            uiState = SettingsUiState(enableCmdSettings = true, desyncHttp = true),
        )

        scrollToKey("advanced_protocols")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttp)).assertIsNotEnabled()
    }

    // -- Host editors show based on mode --

    @Test
    fun `blacklist editor saves domain and network rules together`() {
        val rules = "example.com\n^login.test\n!private.example.com\n!^www.test\n192.0.2.0/24\n!2001:db8::/32"
        var confirmed: Pair<AdvancedTextSetting, String>? = null
        setScreen(
            uiState = SettingsUiState(hostsMode = "blacklist"),
            onTextConfirmed = { setting, value -> confirmed = setting to value },
        )

        scrollToKey("advanced_hosts")
        val setting = AdvancedTextSetting.HostsBlacklist
        composeRule.onNodeWithTag(RipDpiTestTags.advancedInput(setting)).performTextReplacement(rules)
        composeRule.onNodeWithTag(RipDpiTestTags.advancedSave(setting)).performScrollTo().performClick()
        assertEquals(setting to rules, confirmed)
    }

    @Test
    fun `whitelist editor shown when mode is whitelist`() {
        setScreen(
            uiState = SettingsUiState(hostsMode = "whitelist", hostsWhitelist = "example.com"),
        )

        scrollToKey("advanced_hosts")
        composeRule.onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.HostsWhitelist)).assertExists()
    }

    // -- Notice banner --

    @Test
    fun `notice banner shown when present`() {
        setScreen(
            notice =
                AdvancedNotice(
                    title = com.poyka.ripdpi.R.string.notice_fake_tls_reset_title,
                    message = com.poyka.ripdpi.R.string.notice_fake_tls_reset_message,
                    tone = com.poyka.ripdpi.ui.theme.state.WarningBannerTone.Info,
                ),
        )

        scrollToKey("advanced_settings_notice")
        composeRule.onNodeWithTag(RipDpiTestTags.AdvancedNoticeBanner).assertExists()
    }

    @Test
    fun `notice banner hidden when null`() {
        setScreen(notice = null)

        composeRule.onNodeWithTag(RipDpiTestTags.AdvancedNoticeBanner).assertDoesNotExist()
    }

    @Test
    fun `proxy mode shows browser native tls warning in detection resistance section`() {
        setScreen(uiState = SettingsUiState(isVpn = false))

        scrollToKey("advanced_detection_resistance")
        composeRule.onNodeWithText("Proxy mode limits browser-native TLS shaping").assertExists()
    }

    @Test
    fun `address lookup shows the selected and excluded groups and clears stale answers`() {
        setScreen(
            onLookupAddress = { input ->
                if (input.host == "private.example.test") {
                    ProfileAddressResult(
                        groupIndex = 1,
                        reason = "default",
                        excludedGroupIndex = 0,
                        excludedReason = "excludedHost",
                        excludedRule = "private.example.test",
                    )
                } else if (input.host.isBlank()) {
                    ProfileAddressResult(reason = "invalidTarget")
                } else {
                    ProfileAddressResult(reason = "noMatch")
                }
            },
        )
        scrollToKey("advanced_profile_address_lookup")
        composeRule.onNodeWithText("Which group matches this address?").performClick()
        val host = composeRule.onNodeWithContentDescription("Host name")
        host.performTextReplacement("private.example.test")
        composeRule.onNodeWithText("Check").performClick()
        composeRule.onNodeWithText("Group 2", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Group 1 excluded", substring = true).assertExists()
        host.performTextReplacement("other.example.test")
        composeRule.onNodeWithText("Group 2", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Check").performClick()
        composeRule.onNodeWithText("No matching group").assertExists()
        host.performTextReplacement("")
        composeRule.onNodeWithText("Check").performClick()
        composeRule.onNodeWithText("Enter a valid host name", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("No matching group").assertDoesNotExist()
    }

    @Test
    fun `terminal subnet exclusion explains the missing match once`() {
        setScreen(
            onLookupAddress = {
                ProfileAddressResult(
                    reason = "excludedSubnet",
                    rule = "!192.0.2.0/24",
                    excludedGroupIndex = 1,
                    excludedReason = "excludedSubnet",
                    excludedRule = "!192.0.2.0/24",
                )
            },
        )
        scrollToKey("advanced_profile_address_lookup")
        composeRule.onNodeWithText("Which group matches this address?").performClick()
        composeRule.onNodeWithContentDescription("IP address").performTextReplacement("192.0.2.1")
        composeRule.onNodeWithText("Check").performClick()
        composeRule.onNodeWithText("No matching group\nGroup 2 excluded\nExcluded subnet\n!192.0.2.0/24").assertExists()
    }

    @Test
    fun `host pack preview follows list and action and cancel preserves the exact rule`() {
        fun awaitText(text: String) {
            composeRule.waitUntil { composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }

        val preset = HostPackPreset("fixture", "Fixture", "", 1, listOf("example.test"))
        val state =
            SettingsUiState(hostsMode = "blacklist", hostsBlacklist = "^example.test", hostsWhitelist = "other.test")
        var applied: Pair<String, String>? = null
        setScreen(
            uiState = state,
            hostPackCatalog =
                HostPackCatalogUiState(
                    snapshot = HostPackCatalogSnapshot(catalog = HostPackCatalog(packs = listOf(preset))),
                ),
            onApplyHostPackPreset = { _, target, action -> applied = target to action },
        )
        scrollToKey("advanced_hosts")
        val trigger = composeRule.onNodeWithTag(RipDpiTestTags.hostPackPreset(preset.id))
        trigger.performScrollTo().performClick()
        awaitText("No rule changes in this list")
        composeRule.onNodeWithTag(RipDpiTestTags.HostPackApplyModeDropdown).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.hostPackApplyModeOption("replace")).performClick()
        awaitText("Now also match subdomains (1)")
        composeRule.onNodeWithText("Now also match subdomains (1)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("example.test").assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.HostPackTargetDropdown).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.hostPackTargetOption("whitelist")).performClick()
        awaitText("Removed rules (1)")
        composeRule.onNodeWithText("other.test").assertExists()
        composeRule.onNodeWithText("Active list: Blacklist → Whitelist").assertExists()
        composeRule.onNodeWithText("Now also match subdomains (1)").assertDoesNotExist()
        composeRule.onNodeWithTag(RipDpiTestTags.HostPackApplyDismiss).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.HostPackApplyDialog).assertDoesNotExist()
        assertEquals(null, applied)
        trigger.performScrollTo().performClick()
        awaitText("No rule changes in this list")
        composeRule.onNodeWithTag(RipDpiTestTags.HostPackApplyConfirm).performScrollTo().performClick()
        assertEquals("blacklist" to "merge", applied)
    }

    // -- Helper --

    private fun scrollToKey(key: String) {
        composeRule
            .onNode(hasScrollToKeyAction())
            .performScrollToKey(key)
    }

    private fun setScreen(
        uiState: SettingsUiState = SettingsUiState(),
        onLookupAddress: suspend (
            ProfileAddressInput,
        ) -> ProfileAddressResult = { ProfileAddressResult(reason = "unavailable") },
        hostPackCatalog: HostPackCatalogUiState = HostPackCatalogUiState(),
        strategyPackCatalog: StrategyPackCatalogUiState = StrategyPackCatalogUiState(),
        notice: AdvancedNotice? = null,
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
        onTextConfirmed: (AdvancedTextSetting, String) -> Unit = { _, _ -> },
        onOptionSelected: (AdvancedOptionSetting, String) -> Unit = { _, _ -> },
        onOpenStrategyConfig: () -> Unit = {},
        onApplyHostPackPreset: (HostPackPreset, String, String) -> Unit = { _, _, _ -> },
    ) {
        composeRule.setContent {
            RipDpiTheme {
                AdvancedSettingsScreen(
                    uiState = uiState,
                    hostPackCatalog = hostPackCatalog,
                    strategyPackCatalog = strategyPackCatalog,
                    notice = notice,
                    actions =
                        AdvancedSettingsActions(
                            onBack = {},
                            onOpenStrategyConfig = onOpenStrategyConfig,
                            onOpenBlockcheck = {},
                            onOpenAssetProvider = {},
                            onOpenRememberedNetworks = {},
                            onLookupAddress = onLookupAddress,
                            onToggleChanged = onToggleChanged,
                            onTextConfirmed = onTextConfirmed,
                            onOptionSelected = onOptionSelected,
                            onApplyHostPackPreset = onApplyHostPackPreset,
                            onRefreshHostPackCatalog = {},
                            onRefreshStrategyPackCatalog = {},
                            onForgetLearnedHosts = {},
                            onClearRememberedNetworks = {},
                            onWsTunnelModeChanged = {},
                            onSaveWsTunnelWorkerTransport = { _, _, _ -> },
                            onClearWsTunnelWorkerTransport = {},
                            onRotateSalt = {},
                            onSaveActivationRange = { _, _, _ -> },
                            onResetAdaptiveSplit = {},
                            onResetAdaptiveFakeTtlProfile = {},
                            onResetActivationWindow = {},
                            onResetHttpParserEvasions = {},
                            onResetFakePayloadLibrary = {},
                            onResetFakeTlsProfile = {},
                            onRoutingPolicyModeSelected = {},
                            onDhtMitigationModeSelected = {},
                            onAntiCorrelationEnabledChanged = {},
                            onAppRoutingPresetEnabledChanged = { _, _ -> },
                        ),
                )
            }
        }
    }
}
