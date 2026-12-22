package com.poyka.ripdpi.ui.screens.settings.dns

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolOdoh
import com.poyka.ripdpi.data.dns.LocalNetworkDnsState
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.DnsUiState
import com.poyka.ripdpi.ui.feature.settings.dns.OdohResolverFields
import com.poyka.ripdpi.ui.screens.settings.main.ValidOdohConfigsHex
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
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
class DnsSettingsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var customDotMode by mutableStateOf(DnsModeEncrypted)

    @Test
    fun localDnsShowsTheResolverAndDisablesTheRuleAfterLeavingWifi() {
        val rule =
            mutableStateOf(
                LocalNetworkDnsState(scopeKey = "home", enabled = true, resolver = "192.168.1.1", wifiAvailable = true),
            )
        val updates = mutableListOf<Pair<String, Boolean>>()
        composeRule.setContent {
            RipDpiTheme {
                LocalNetworkDnsCard(rule.value, null, false, {}, { key, enabled -> updates += key to enabled })
            }
        }
        val toggle = composeRule.onNode(isToggleable())
        toggle.assertIsOn().performClick()
        composeRule.onNode(hasContentDescription("192.168.1.1", substring = true)).assertExists()
        assertEquals(listOf("home" to false), updates)
        composeRule.runOnIdle { rule.value = LocalNetworkDnsState() }
        toggle.assertIsNotEnabled()
        composeRule.onNode(hasContentDescription("192.168.1.1", substring = true)).assertDoesNotExist()
    }

    @Test
    fun ipv6PlainDnsIsRejectedWhileIpv6IsOff() {
        setPlainDnsContent(ipv6Enable = false)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainAddress).performTextReplacement(Ipv6Dns)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainSave).performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText("Turn on IPv6 to use an IPv6 DNS address.").assertExists()
    }

    @Test
    fun ipv6PlainDnsIsAcceptedWhileIpv6IsOn() {
        setPlainDnsContent(ipv6Enable = true)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainAddress).performTextReplacement(Ipv6Dns)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainSave).performScrollTo().assertIsEnabled()
    }

    @Test
    fun ipv4MappedIpv6PlainDnsIsRejectedWhileIpv6IsOff() {
        setPlainDnsContent(ipv6Enable = false)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainAddress).performTextReplacement("::ffff:1.1.1.1")

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainSave).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun ipv6PlainDnsIsAcceptedInProxyMode() {
        setPlainDnsContent(ipv6Enable = false, isVpn = false)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainAddress).performTextReplacement(Ipv6Dns)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsPlainSave).performScrollTo().assertIsEnabled()
    }

    private fun setPlainDnsContent(
        ipv6Enable: Boolean,
        isVpn: Boolean = true,
    ) {
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            isVpn = isVpn,
                            ipv6Enable = ipv6Enable,
                            dns = DnsUiState(dnsMode = DnsModePlainUdp, dnsIp = "1.1.1.1"),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }
    }

    @Test
    fun builtInResolverCardIsRendered() {
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCloudflare,
                                    encryptedDnsProtocol = EncryptedDnsProtocolDoh,
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule
            .onNodeWithTag(RipDpiTestTags.dnsResolver("google"))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf("Google Public DNS"),
                ),
            )
    }

    @Test
    fun customDotFormEnablesSaveOnlyWhenValid() {
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCustom,
                                    encryptedDnsProtocol = EncryptedDnsProtocolDot,
                                    encryptedDnsHost = "",
                                    encryptedDnsPort = 0,
                                    encryptedDnsTlsServerName = "",
                                    encryptedDnsBootstrapIps = persistentListOf(),
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsNotEnabled()
        // A saved DoT resolver without a port uses the port the runtime falls back to.
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomPort).assert(hasEditableText("853"))

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).performTextInput("resolver.example")
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomBootstrap).performTextInput("1.1.1.1, 1.0.0.1")
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomTlsServerName).performTextInput("resolver.example")

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsEnabled()
    }

    @Test
    fun savedDotWithoutAPortIsNotAnUnsavedEdit() {
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCustom,
                                    encryptedDnsProtocol = EncryptedDnsProtocolDot,
                                    encryptedDnsHost = "resolver.example",
                                    encryptedDnsPort = 0,
                                    encryptedDnsTlsServerName = "resolver.example",
                                    encryptedDnsBootstrapIps = persistentListOf("1.1.1.1"),
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomPort).assert(hasEditableText("853"))
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsNotEnabled()
    }

    @Test
    fun switchingFromDohToDotSeedsTheDotPort() {
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCloudflare,
                                    encryptedDnsProtocol = EncryptedDnsProtocolDoh,
                                    encryptedDnsPort = 443,
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsAdvanced).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.dnsProtocol(EncryptedDnsProtocolDot)).performScrollTo().performClick()

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomPort).assert(hasEditableText("853"))
    }

    @Test
    fun savedDoqShowsTlsEditorButCannotReplaceRunningVpn() {
        var savedProtocol: String? = null
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            selectedMode = Mode.Proxy,
                            activeMode = Mode.VPN,
                            serviceStatus = AppStatus.Running,
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCustom,
                                    encryptedDnsProtocol = EncryptedDnsProtocolDoq,
                                    encryptedDnsHost = "quic.example",
                                    encryptedDnsPort = 853,
                                    encryptedDnsTlsServerName = "quic.example",
                                    encryptedDnsBootstrapIps = persistentListOf("1.1.1.1"),
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { protocol, _, _, _, _ -> savedProtocol = protocol },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomDohUrl).assertDoesNotExist()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).performTextReplacement("new.example")
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomTlsServerName).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsNotEnabled()
        composeRule.runOnIdle { assertEquals(null, savedProtocol) }
    }

    @Test
    fun savedDoqCanBeEditedAndSavedInProxyMode() {
        var savedProtocol: String? = null
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            selectedMode = Mode.Proxy,
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCustom,
                                    encryptedDnsProtocol = EncryptedDnsProtocolDoq,
                                    encryptedDnsHost = "quic.example",
                                    encryptedDnsPort = 853,
                                    encryptedDnsTlsServerName = "quic.example",
                                    encryptedDnsBootstrapIps = persistentListOf("1.1.1.1"),
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { protocol, _, _, _, _ -> savedProtocol = protocol },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).performTextReplacement("new.example")
        composeRule
            .onNodeWithTag(RipDpiTestTags.DnsCustomSave)
            .assertIsEnabled()
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle { assertEquals(EncryptedDnsProtocolDoq, savedProtocol) }
    }

    @Test
    fun selectingOdohAndDoqWhileRunningLeavesActiveResolverUnchanged() {
        var protocolCommits = 0
        var odohSaves = 0
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState = SettingsUiState(serviceStatus = AppStatus.Running),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = { protocolCommits++ },
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> odohSaves++ },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsAdvanced).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.dnsProtocol(EncryptedDnsProtocolOdoh)).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsOdohTargetHost).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsNotEnabled()
        composeRule.onNodeWithTag(RipDpiTestTags.dnsProtocol(EncryptedDnsProtocolDoq)).performScrollTo().performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomTlsServerName).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(0, protocolCommits)
            assertEquals(0, odohSaves)
        }
    }

    @Test
    fun savedOdohShowsTargetFieldsAndRequiresValidHex() {
        var saved: OdohResolverFields? = null
        val current =
            OdohResolverFields(
                proxyUrl = "https://proxy.example/dns-query",
                proxyOperatorId = "proxy",
                targetHost = "target.example",
                targetPath = "/dns-query",
                targetOperatorId = "target",
                configSource = "custom_bytes",
                configsHex = "0",
                configsRetrievedAtSecs = System.currentTimeMillis() / 1_000,
                configsTtlSecs = 86_400,
            )
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCustom,
                                    encryptedDnsProtocol = EncryptedDnsProtocolOdoh,
                                    encryptedDnsBootstrapIps = persistentListOf("1.1.1.1"),
                                    odoh = current,
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { fields, _ -> saved = fields },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomDohUrl).assertDoesNotExist()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsOdohTargetHost).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsNotEnabled()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsOdohConfigsHex).performTextReplacement(ValidOdohConfigsHex)
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsEnabled()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(ValidOdohConfigsHex, saved?.configsHex) }
    }

    @Test
    fun odohBootstrapOnlyEditCanBeSaved() {
        var savedBootstrap: List<String>? = null
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            dns =
                                DnsUiState(
                                    dnsMode = DnsModeEncrypted,
                                    dnsProviderId = DnsProviderCustom,
                                    encryptedDnsProtocol = EncryptedDnsProtocolOdoh,
                                    encryptedDnsBootstrapIps = persistentListOf("1.1.1.1"),
                                    odoh =
                                        OdohResolverFields(
                                            proxyUrl = "https://proxy.example/dns-query",
                                            proxyOperatorId = "proxy",
                                            targetHost = "target.example",
                                            targetPath = "/dns-query",
                                            targetOperatorId = "target",
                                            configSource = "custom_bytes",
                                            configsHex = ValidOdohConfigsHex,
                                            configsRetrievedAtSecs = System.currentTimeMillis() / 1_000,
                                            configsTtlSecs = 86_400,
                                        ),
                                ),
                        ),
                    onBack = {},
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, bootstrap -> savedBootstrap = bootstrap },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsNotEnabled()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomBootstrap).performTextReplacement("8.8.8.8")
        composeRule
            .onNodeWithTag(RipDpiTestTags.DnsCustomSave)
            .assertIsEnabled()
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle { assertEquals(listOf("8.8.8.8"), savedBootstrap) }
    }

    @Test
    fun `disabled Save names only the fields that need input`() {
        setCustomDotContent(host = "", tlsServerName = "dns.example")
        assertRequirements(R.string.dns_custom_host_label)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).performTextReplacement("dns.example")
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomPort).performTextReplacement("70000")
        assertRequirements(R.string.dns_custom_port_label)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomPort).performTextReplacement("853")
        composeRule.onNodeWithTag(RipDpiTestTags.DnsSaveRequirements).assertDoesNotExist()
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomSave).assertIsEnabled()
    }

    @Test
    fun `Back asks only while a custom DNS field differs from the saved resolver`() {
        var exits = 0
        setCustomDotContent(host = "dns.example", tlsServerName = "dns.example", onBack = { exits++ })
        val back = RuntimeEnvironment.getApplication().getString(R.string.navigation_back)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).performTextReplacement("other.example")
        composeRule.onNodeWithContentDescription(back).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(0, exits) }
        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesKeepEditing).performClick()

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).performTextReplacement("dns.example")
        composeRule.onNodeWithContentDescription(back).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(1, exits) }
    }

    @Test
    fun `Back asks while the private certificate field has unsaved text`() {
        var exits = 0
        setCustomDotContent(host = "dns.example", tlsServerName = "dns.example", onBack = { exits++ })
        val back = RuntimeEnvironment.getApplication().getString(R.string.navigation_back)

        composeRule.onNodeWithTag(RipDpiTestTags.DnsTlsRoots).performTextReplacement(TestCaPem)
        composeRule.onNodeWithContentDescription(back).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(0, exits) }
        composeRule.onNodeWithTag(RipDpiTestTags.UnsavedChangesKeepEditing).performClick()

        composeRule.onNodeWithTag(RipDpiTestTags.DnsTlsRoots).performTextReplacement("")
        composeRule.onNodeWithContentDescription(back).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(1, exits) }
    }

    @Test
    fun `a custom draft survives a look at another DNS mode`() {
        setCustomDotContent(host = "dns.example", tlsServerName = "dns.example")
        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).performTextReplacement("other.example")

        composeRule.runOnIdle { customDotMode = DnsModePlainUdp }
        composeRule.runOnIdle { customDotMode = DnsModeEncrypted }

        composeRule.onNodeWithTag(RipDpiTestTags.DnsCustomHost).assertTextContains("other.example")
    }

    private fun assertRequirements(vararg labels: Int) {
        val context = RuntimeEnvironment.getApplication()
        val names = labels.joinToString { context.getString(it) }
        composeRule
            .onNodeWithTag(RipDpiTestTags.DnsSaveRequirements)
            .assertTextEquals(context.getString(R.string.dns_custom_save_requirements_hint, names))
    }

    private fun setCustomDotContent(
        host: String,
        tlsServerName: String,
        onBack: () -> Unit = {},
    ) {
        composeRule.setContent {
            RipDpiTheme {
                DnsSettingsScreen(
                    uiState =
                        SettingsUiState(
                            dns =
                                DnsUiState(
                                    dnsMode = customDotMode,
                                    dnsProviderId = DnsProviderCustom,
                                    encryptedDnsProtocol = EncryptedDnsProtocolDot,
                                    encryptedDnsHost = host,
                                    encryptedDnsPort = 853,
                                    encryptedDnsTlsServerName = tlsServerName,
                                    encryptedDnsBootstrapIps = persistentListOf("1.1.1.1"),
                                ),
                        ),
                    onBack = onBack,
                    onModeSelected = {},
                    onProtocolSelected = {},
                    onResolverSelected = {},
                    onSaveCustomDoh = { _, _ -> },
                    onSaveCustomDot = { _, _, _, _, _ -> },
                    onSaveCustomDnsCrypt = { _, _, _, _, _ -> },
                    onSaveCustomOdoh = { _, _ -> },
                    onSavePlainDns = {},
                    onIpv6Changed = {},
                )
            }
        }
    }
}

private fun hasEditableText(text: String) =
    SemanticsMatcher.expectValue(
        SemanticsProperties.EditableText,
        androidx.compose.ui.text
            .AnnotatedString(text),
    )

private const val Ipv6Dns = "2606:4700:4700::1111"
