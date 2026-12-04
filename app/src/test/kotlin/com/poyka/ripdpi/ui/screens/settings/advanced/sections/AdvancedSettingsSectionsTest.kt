package com.poyka.ripdpi.ui.screens.settings.advanced.sections

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.ui.feature.settings.AdaptiveFallbackUiState
import com.poyka.ripdpi.ui.feature.settings.HostAutolearnUiState
import com.poyka.ripdpi.ui.feature.settings.ProxyNetworkUiState
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.WarpUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.desync.AdaptiveSplitPresetSelector
import com.poyka.ripdpi.ui.screens.settings.advanced.desync.AdaptiveSplitProfileCard
import com.poyka.ripdpi.ui.screens.settings.advanced.desync.rememberAdaptiveSplitPresetOptions
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.hostAutolearnSection
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.warpSection
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting
import com.poyka.ripdpi.ui.screens.settings.options.advancedInput
import com.poyka.ripdpi.ui.screens.settings.options.advancedSave
import com.poyka.ripdpi.ui.screens.settings.options.advancedToggle
import com.poyka.ripdpi.ui.screens.settings.providers.WarpEnrollmentUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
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
class AdvancedSettingsSectionsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `warp suggestion is recommended without claiming an applied profile`() {
        val uiState =
            SettingsUiState(
                warp =
                    WarpUiState(
                        enabled = true,
                        amneziaPreset = "off",
                        amneziaSuggestedPresetId = "quic_imitation",
                        amneziaSuggestedPresetLabel = "QUIC imitation",
                    ),
            )
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    warpSection(
                        uiState = uiState,
                        enrollmentState = WarpEnrollmentUiState(),
                        onRegisterProfile = {},
                        onImportProfile = {},
                        onCancelSetup = {},
                        visualEditorEnabled = true,
                        routeModeOptions = persistentListOf(),
                        endpointSelectionOptions = persistentListOf(),
                        amneziaPresetOptions = persistentListOf(),
                        onToggleChanged = { _, _ -> error("A suggestion must not change settings") },
                        onOptionSelected = { _, _ -> error("A suggestion must not select a preset") },
                        onTextConfirmed = { _, _ -> error("A suggestion must not edit settings") },
                    )
                }
            }
        }
        val app = RuntimeEnvironment.getApplication()
        composeRule
            .onNodeWithText(app.getString(R.string.config_preset_recommended_title))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(app.getString(R.string.warp_amnezia_profile_title)).assertDoesNotExist()
    }

    // -- Diagnostics History --

    @Test
    fun `diagnostics section renders monitor toggle and text fields`() {
        setDiagnosticsSection()

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("diagnostics_history")).assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DiagnosticsMonitorEnabled))
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.DiagnosticsSampleIntervalSeconds))
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.DiagnosticsHistoryRetentionDays))
            .assertExists()
    }

    @Test
    fun `diagnostics monitor toggle fires callback`() {
        val toggles = mutableListOf<Pair<AdvancedToggleSetting, Boolean>>()
        setDiagnosticsSection(
            uiState = SettingsUiState(diagnosticsMonitorEnabled = false),
            onToggleChanged = { s, v -> toggles.add(s to v) },
        )

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DiagnosticsMonitorEnabled))
            .performClick()
        assertEquals(AdvancedToggleSetting.DiagnosticsMonitorEnabled, toggles.single().first)
        assertTrue(toggles.single().second)
    }

    @Test
    fun `diagnostics export toggle renders`() {
        setDiagnosticsSection(
            uiState = SettingsUiState(diagnosticsExportIncludeHistory = true),
        )

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DiagnosticsExportIncludeHistory))
            .assertIsOn()
    }

    // -- Command-Line Overrides --

    @Test
    fun `overrides section renders toggle and text field`() {
        setOverridesSection()

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("overrides")).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.UseCommandLine)).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.CommandLineArgs)).assertExists()
    }

    @Test
    fun `unreachable group warning follows the command draft and permits save`() {
        val filtered = "nfqws2 --filter-tcp=443"
        val shadowed = "$filtered --new --new --filter-udp=443"
        var saved = ""
        setOverridesSection(
            uiState = SettingsUiState(enableCmdSettings = true, cmdArgs = filtered),
            onTextConfirmed = { _, value -> saved = value },
        )
        val input = composeRule.onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.CommandLineArgs))
        input.performTextReplacement(shadowed)
        composeRule.mainClock.advanceTimeBy(500)
        val warning = "Group 2 matches all traffic. Unreachable groups — 3."
        val isPlay = BuildConfig.DISTRIBUTION_CHANNEL == "play"
        val notice = if (isPlay) "Config did not validate" else warning
        composeRule.waitUntil { composeRule.onAllNodesWithText(notice).fetchSemanticsNodes().isNotEmpty() }
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedSave(AdvancedTextSetting.CommandLineArgs))
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.runOnIdle { assertEquals(shadowed, saved) }
        input.performTextReplacement("$filtered --new --filter-udp=443 --new")
        composeRule.onNodeWithText(warning).assertDoesNotExist()
    }

    @Test
    fun `overrides toggle on when enabled`() {
        setOverridesSection(uiState = SettingsUiState(enableCmdSettings = true))

        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.UseCommandLine)).assertIsOn()
    }

    @Test
    fun `overrides toggle off when disabled`() {
        setOverridesSection(uiState = SettingsUiState(enableCmdSettings = false))

        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.UseCommandLine)).assertIsOff()
    }

    // -- Proxy --

    @Test
    fun `proxy section renders header`() {
        setProxySection()

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("proxy")).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.ProxyIp)).assertExists()
    }

    @Test
    fun `proxy no domain toggle reflects state`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(noDomain = true)))
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.NoDomain)).assertIsOn()
    }

    @Test
    fun `proxy no domain and tcp fast open toggles explain what they do`() {
        setProxySection(uiState = SettingsUiState())
        val app = RuntimeEnvironment.getApplication()

        composeRule.onNodeWithText(app.getString(R.string.ripdpi_no_domain_body)).performScrollTo().assertExists()
        composeRule.onNodeWithText(app.getString(R.string.ripdpi_tcp_fast_open_body)).performScrollTo().assertExists()
    }

    @Test
    fun `adaptive split explainer stays behind learn more`() {
        composeRule.setContent {
            RipDpiTheme { AdaptiveSplitProfileCard(uiState = SettingsUiState(), onResetAdaptiveSplit = {}) }
        }
        val app = RuntimeEnvironment.getApplication()
        val targetLabel = app.getString(R.string.adaptive_split_summary_label_target)

        composeRule.onNodeWithText(targetLabel).assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(R.string.action_learn_more)).performClick()
        composeRule.onNodeWithText(targetLabel).assertExists()
    }

    @Test
    fun `split presets are radio cards without a selected tag`() {
        val uiState = SettingsUiState()
        composeRule.setContent {
            RipDpiTheme {
                AdaptiveSplitPresetSelector(
                    uiState = uiState,
                    presets = rememberAdaptiveSplitPresetOptions(uiState),
                    enabled = true,
                    onPresetSelected = {},
                )
            }
        }
        val app = RuntimeEnvironment.getApplication()

        composeRule.onNodeWithText(app.getString(R.string.adaptive_split_preset_selected)).assertDoesNotExist()
        composeRule
            .onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .filter(isSelected())
            .assertCountEquals(1)
    }

    @Test
    fun `proxy tcp fast open toggle reflects state`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(tcpFastOpen = true)))
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.TcpFastOpen)).assertIsOn()
    }

    @Test
    fun `proxy mixed inbound toggle reflects state`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(mixedInboundEnabled = true)))
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.MixedInbound)).assertIsOn()
    }

    @Test
    fun `proxy mixed inbound toggle fires callback`() {
        val toggles = mutableListOf<Pair<AdvancedToggleSetting, Boolean>>()
        setProxySection(
            uiState = SettingsUiState(proxy = ProxyNetworkUiState(mixedInboundEnabled = false)),
            onToggleChanged = { s, v -> toggles.add(s to v) },
        )
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.MixedInbound))
            .performScrollTo()
            .performClick()
        assertEquals(AdvancedToggleSetting.MixedInbound, toggles.single().first)
        assertTrue(toggles.single().second)
    }

    @Test
    fun `proxy append http proxy toggle reflects state on`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(appendHttpProxy = true)))
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.AppendHttpProxy))
            .performScrollTo()
            .assertIsOn()
    }

    @Test
    fun `proxy append http proxy toggle reflects state off`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(appendHttpProxy = false)))
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.AppendHttpProxy))
            .performScrollTo()
            .assertIsOff()
    }

    @Test
    fun `proxy append http proxy toggle fires callback`() {
        val toggles = mutableListOf<Pair<AdvancedToggleSetting, Boolean>>()
        setProxySection(
            uiState = SettingsUiState(proxy = ProxyNetworkUiState(appendHttpProxy = false)),
            onToggleChanged = { s, v -> toggles.add(s to v) },
        )
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.AppendHttpProxy))
            .performScrollTo()
            .performClick()
        assertEquals(AdvancedToggleSetting.AppendHttpProxy, toggles.single().first)
        assertTrue(toggles.single().second)
    }

    @Test
    fun `proxy controls disabled under command line mode`() {
        setProxySection(uiState = SettingsUiState(enableCmdSettings = true))

        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.NoDomain)).assertIsNotEnabled()
    }

    @Test
    fun `proxy allow-LAN toggle renders and reflects state`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(allowLan = true)))

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.ProxyAllowLan))
            .performScrollTo()
            .assertIsOn()
    }

    @Test
    fun `proxy allow-LAN toggle off does not show dialog`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(allowLan = false)))

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.ProxyAllowLan))
            .performScrollTo()
            .assertIsOff()
    }

    @Test
    fun `turning on allow-LAN shows warning dialog`() {
        setProxySection(uiState = SettingsUiState(proxy = ProxyNetworkUiState(allowLan = false)))

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.ProxyAllowLan))
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithText("Allow LAN access?").assertExists()
    }

    @Test
    fun `confirming allow-LAN warning fires toggle callback with true`() {
        val toggles = mutableListOf<Pair<AdvancedToggleSetting, Boolean>>()
        setProxySection(
            uiState = SettingsUiState(proxy = ProxyNetworkUiState(allowLan = false)),
            onToggleChanged = { s, v -> toggles.add(s to v) },
        )

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.ProxyAllowLan))
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Enable").performClick()

        assertEquals(AdvancedToggleSetting.ProxyAllowLan, toggles.single().first)
        assertTrue(toggles.single().second)
    }

    @Test
    fun `proxy LAN token row visible when allow-LAN is on with token`() {
        setProxySection(
            uiState =
                SettingsUiState(
                    proxy = ProxyNetworkUiState(allowLan = true, lanAuthToken = "lan1234"),
                ),
        )

        composeRule.onNodeWithText("lan1234").assertExists()
    }

    @Test
    fun `proxy LAN token row hidden when allow-LAN is off`() {
        setProxySection(
            uiState =
                SettingsUiState(
                    proxy = ProxyNetworkUiState(allowLan = false, lanAuthToken = "lan1234"),
                ),
        )

        composeRule.onNodeWithText("lan1234").assertDoesNotExist()
    }

    // -- Protocols --

    @Test
    fun `protocols section renders all three toggles`() {
        setProtocolsSection()

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("protocols")).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttp)).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttps)).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncUdp)).assertExists()
    }

    @Test
    fun `protocols toggles reflect state`() {
        setProtocolsSection(
            uiState = SettingsUiState(desyncHttp = true, desyncHttps = false, desyncUdp = true),
        )

        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttp)).assertIsOn()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttps)).assertIsOff()
        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncUdp)).assertIsOn()
    }

    @Test
    fun `protocols toggles disabled under command line mode`() {
        setProtocolsSection(uiState = SettingsUiState(enableCmdSettings = true))

        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttp)).assertIsNotEnabled()
    }

    @Test
    fun `protocols toggle fires callback`() {
        val toggles = mutableListOf<Pair<AdvancedToggleSetting, Boolean>>()
        setProtocolsSection(
            uiState = SettingsUiState(desyncHttp = false),
            onToggleChanged = { s, v -> toggles.add(s to v) },
        )

        composeRule.onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.DesyncHttp)).performClick()
        assertEquals(AdvancedToggleSetting.DesyncHttp, toggles.single().first)
    }

    // -- Network Strategy Memory --

    @Test
    fun `network strategy memory section renders toggle and clear button`() {
        setNetworkStrategyMemorySection()

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("network_strategy_memory")).assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.NetworkStrategyMemoryEnabled))
            .assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.AdvancedClearRememberedNetworks).assertExists()
    }

    @Test
    fun `network strategy memory toggle fires callback`() {
        val toggles = mutableListOf<Pair<AdvancedToggleSetting, Boolean>>()
        setNetworkStrategyMemorySection(
            uiState = SettingsUiState(autolearn = HostAutolearnUiState(networkStrategyMemoryEnabled = false)),
            onToggleChanged = { s, v -> toggles.add(s to v) },
        )

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.NetworkStrategyMemoryEnabled))
            .performClick()
        assertEquals(AdvancedToggleSetting.NetworkStrategyMemoryEnabled, toggles.single().first)
    }

    @Test
    fun `network strategy memory clear button fires callback`() {
        var cleared = false
        setNetworkStrategyMemorySection(
            uiState = SettingsUiState(autolearn = HostAutolearnUiState(rememberedNetworkCount = 1)),
            onClearRememberedNetworks = { cleared = true },
        )

        composeRule.onNodeWithTag(RipDpiTestTags.AdvancedClearRememberedNetworks).performClick()
        composeRule.onNodeWithText("Clear").performClick()
        assertTrue(cleared)
    }

    @Test
    fun `network strategy memory clear button disabled when not clearable`() {
        setNetworkStrategyMemorySection(
            uiState = SettingsUiState(autolearn = HostAutolearnUiState(rememberedNetworkCount = 0)),
        )

        composeRule.onNodeWithTag(RipDpiTestTags.AdvancedClearRememberedNetworks).assertIsNotEnabled()
    }

    @Test
    fun `network strategy memory toggle enabled when visual editing active`() {
        setNetworkStrategyMemorySection(
            uiState = SettingsUiState(enableCmdSettings = false),
        )

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.NetworkStrategyMemoryEnabled))
            .assertIsEnabled()
    }

    @Test
    fun `adaptive fallback section renders controls`() {
        setAdaptiveFallbackSection()

        composeRule.onNodeWithTag(RipDpiTestTags.advancedSection("adaptive_fallback")).assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.AdaptiveFallbackEnabled))
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.AdaptiveFallbackCacheTtlSeconds))
            .assertExists()
        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedInput(AdvancedTextSetting.AdaptiveFallbackCachePrefixV4))
            .assertExists()
    }

    @Test
    fun `adaptive fallback trigger toggles are disabled when feature is off`() {
        setAdaptiveFallbackSection(
            uiState =
                SettingsUiState(
                    adaptiveFallback = AdaptiveFallbackUiState(enabled = false),
                ),
        )

        composeRule
            .onNodeWithTag(RipDpiTestTags.advancedToggle(AdvancedToggleSetting.AdaptiveFallbackTorst))
            .assertIsNotEnabled()
    }

    @Test
    fun `host autolearn status keeps block detail visible after later non block event`() {
        setHostAutolearnSection(
            uiState =
                SettingsUiState(
                    serviceStatus = AppStatus.Running,
                    autolearn =
                        HostAutolearnUiState(
                            hostAutolearnEnabled = true,
                            hostAutolearnRuntimeEnabled = true,
                            hostAutolearnLearnedHostCount = 3,
                            hostAutolearnPenalizedHostCount = 1,
                            hostAutolearnBlockedHostCount = 1,
                            hostAutolearnLastHost = "example.org",
                            hostAutolearnLastGroup = 2,
                            hostAutolearnLastAction = "host_promoted",
                            hostAutolearnLastBlockSignal = "tcp_reset",
                            hostAutolearnLastBlockProvider = "rkn",
                        ),
                ),
        )

        composeRule.onNodeWithText("Promoted best route · example.org · Route 2 · TCP reset · RKN").assertExists()
    }

    // -- Helpers --

    private fun setDiagnosticsSection(
        uiState: SettingsUiState = SettingsUiState(),
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
        onTextConfirmed: (AdvancedTextSetting, String) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    diagnosticsHistorySection(
                        uiState = uiState,
                        onToggleChanged = onToggleChanged,
                        onTextConfirmed = onTextConfirmed,
                    )
                }
            }
        }
    }

    private fun setOverridesSection(
        uiState: SettingsUiState = SettingsUiState(),
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
        onTextConfirmed: (AdvancedTextSetting, String) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    commandLineOverridesSection(
                        uiState = uiState,
                        onToggleChanged = onToggleChanged,
                        onTextConfirmed = onTextConfirmed,
                    )
                }
            }
        }
    }

    private fun setProxySection(
        uiState: SettingsUiState = SettingsUiState(),
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
        onTextConfirmed: (AdvancedTextSetting, String) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    proxySection(
                        uiState = uiState,
                        visualEditorEnabled = !uiState.enableCmdSettings,
                        onToggleChanged = onToggleChanged,
                        onTextConfirmed = onTextConfirmed,
                    )
                }
            }
        }
    }

    private fun setProtocolsSection(
        uiState: SettingsUiState = SettingsUiState(),
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    protocolsSection(
                        uiState = uiState,
                        visualEditorEnabled = !uiState.enableCmdSettings,
                        onToggleChanged = onToggleChanged,
                    )
                }
            }
        }
    }

    private fun setNetworkStrategyMemorySection(
        uiState: SettingsUiState = SettingsUiState(),
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
        onClearRememberedNetworks: () -> Unit = {},
    ) {
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    networkStrategyMemorySection(
                        uiState = uiState,
                        visualEditorEnabled = !uiState.enableCmdSettings,
                        onToggleChanged = onToggleChanged,
                        onClearRememberedNetworks = onClearRememberedNetworks,
                        onOpenRememberedNetworks = {},
                    )
                }
            }
        }
    }

    private fun setHostAutolearnSection(
        uiState: SettingsUiState = SettingsUiState(),
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
        onTextConfirmed: (AdvancedTextSetting, String) -> Unit = { _, _ -> },
        onForgetLearnedHosts: () -> Unit = {},
    ) {
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    hostAutolearnSection(
                        uiState = uiState,
                        visualEditorEnabled = !uiState.enableCmdSettings,
                        onToggleChanged = onToggleChanged,
                        onTextConfirmed = onTextConfirmed,
                        onForgetLearnedHosts = onForgetLearnedHosts,
                    )
                }
            }
        }
    }

    private fun setAdaptiveFallbackSection(
        uiState: SettingsUiState = SettingsUiState(),
        onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit = { _, _ -> },
        onTextConfirmed: (AdvancedTextSetting, String) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            RipDpiTheme {
                LazyColumn(modifier = Modifier.height(TALL_VIEWPORT)) {
                    adaptiveFallbackSection(
                        uiState = uiState,
                        visualEditorEnabled = !uiState.enableCmdSettings,
                        onToggleChanged = onToggleChanged,
                        onTextConfirmed = onTextConfirmed,
                    )
                }
            }
        }
    }

    companion object {
        private val TALL_VIEWPORT = 2000.dp
    }
}
