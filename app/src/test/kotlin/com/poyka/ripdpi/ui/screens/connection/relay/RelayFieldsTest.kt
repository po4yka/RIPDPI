package com.poyka.ripdpi.ui.screens.connection.relay

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import com.poyka.ripdpi.data.RelayCloudflareTunnelModePublishLocalOrigin
import com.poyka.ripdpi.data.RelayKindAnyTls
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindShadowTlsV3
import com.poyka.ripdpi.data.RelayKindShadowsocks
import com.poyka.ripdpi.data.RelayKindSnell
import com.poyka.ripdpi.data.RelayKindTor
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayKindTuicV5
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayMasqueAuthModeBearer
import com.poyka.ripdpi.data.RelayMasqueAuthModeCloudflareMtls
import com.poyka.ripdpi.data.relay.RelayTrustDomainWarning
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassBuildStatus
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayChain
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayNaivePath
import com.poyka.ripdpi.ui.feature.connection.ConnectionUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayChainHopStatusUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayChainHopUiState
import com.poyka.ripdpi.ui.feature.connection.relay.RelayProfileUiState
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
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
class RelayFieldsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun everyRelaySecretFieldIsMaskedByDefault() {
        // One draft per editor, with every secret that editor shows set to the same marker.
        val marker = "masked-fixture-value"
        val editors =
            listOf(
                ConnectionDraft(relayKind = RelayKindHysteria2, relayHysteriaPassword = marker) to 2,
                ConnectionDraft(relayKind = RelayKindHysteria2, relayHysteriaSalamanderKey = marker) to 2,
                ConnectionDraft(relayKind = RelayKindTuicV5, relayTuicUuid = marker, relayTuicPassword = marker) to 2,
                ConnectionDraft(relayKind = RelayKindShadowTlsV3, relayShadowTlsPassword = marker) to 1,
                ConnectionDraft(relayKind = RelayKindMasque, relayMasqueAuthToken = marker) to 1,
                ConnectionDraft(
                    relayKind = RelayKindMasque,
                    relayMasqueAuthMode = RelayMasqueAuthModeCloudflareMtls,
                    relayMasqueClientPrivateKeyPem = marker,
                ) to 1,
                ConnectionDraft(relayKind = RelayKindCloudflareTunnel, relayVlessUuid = marker) to 1,
                ConnectionDraft(
                    relayKind = RelayKindCloudflareTunnel,
                    relayCloudflareTunnelMode = RelayCloudflareTunnelModePublishLocalOrigin,
                    relayCloudflareTunnelToken = marker,
                    relayCloudflareTunnelCredentialsJson = marker,
                    relayVlessUuid = marker,
                ) to 3,
                ConnectionDraft(relayKind = RelayKindVlessReality, relayVlessUuid = marker) to 1,
                ConnectionDraft(relayKind = RelayKindVless, relayVlessUuid = marker) to 1,
                ConnectionDraft(relayKind = RelayKindTrojan, relayTrojanPassword = marker) to 1,
                ConnectionDraft(relayKind = RelayKindShadowsocks, relayShadowsocksPassword = marker) to 1,
                ConnectionDraft(relayKind = RelayKindGoogleAppsScript, relayAppsScriptAuthKey = marker) to 1,
                ConnectionDraft(relayKind = RelayKindSnell, relaySnellPsk = marker, relaySnellUserKey = marker) to 2,
                ConnectionDraft(relayKind = RelayKindAnyTls, relayAnyTlsPassword = marker) to 1,
                ConnectionDraft(relayKind = RelayKindNaiveProxy, relayNaivePassword = marker) to 1,
            )
        var draft by mutableStateOf(editors.first().first)
        composeRule.setContent {
            RipDpiTheme { RelayFieldsWithAdvanced(draft = draft, uiState = ConnectionUiState()) }
        }
        val leaks =
            SemanticsMatcher("exposes the marker") { node ->
                node.config
                    .getOrElseNullable(
                        SemanticsProperties.EditableText,
                    ) { null }
                    ?.text
                    ?.contains(marker) == true ||
                    node.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { marker in it.text } == true
            }

        editors.forEach { (editorDraft, secretFields) ->
            composeRule.runOnIdle { draft = editorDraft }
            composeRule.onAllNodes(leaks, useUnmergedTree = true).assertCountEquals(0)
            composeRule
                .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password), useUnmergedTree = true)
                .assertCountEquals(secretFields)
        }
    }

    @Test
    fun anyTlsFieldsRenderEndpointSniAndPassword() {
        var editedPassword: String? = null
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft = ConnectionDraft(relayKind = RelayKindAnyTls),
                    uiState = ConnectionUiState(),
                    actions = RelayKindFieldActions(onAnyTlsPasswordChanged = { editedPassword = it }),
                )
            }
        }

        composeRule.onNodeWithText("Relay server").assertExists()
        composeRule.onNodeWithText("Relay port").assertExists()
        composeRule.onNodeWithText("TLS server name").assertExists()
        composeRule.onNodeWithText("Password").assertExists()
        composeRule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            .performTextReplacement("owned-password-fixture")
        assertEquals("owned-password-fixture", editedPassword)
    }

    @Test
    fun naiveProxyFieldsRenderEndpointCredentialsAndPathInputs() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft = ConnectionDraft(relayKind = RelayKindNaiveProxy),
                    uiState = ConnectionUiState(),
                )
            }
        }

        composeRule.onNodeWithText("Relay server").assertExists()
        composeRule.onNodeWithText("Relay port").assertExists()
        composeRule.onNodeWithText("TLS server name").assertExists()
        composeRule.onNodeWithText("NaiveProxy username").assertExists()
        composeRule.onNodeWithText("Used for upstream HTTP Basic authentication.").assertExists()
        composeRule.onNodeWithText("NaiveProxy password").assertExists()
        composeRule.onNodeWithText("Stored in the secure relay credential store.").assertExists()
        composeRule.onNodeWithText("HTTP path (optional)").assertExists()
        composeRule
            .onNodeWithText(
                "Leave blank for the default CONNECT endpoint, or use an absolute path such as /proxy.",
            ).assertExists()
    }

    @Test
    fun naiveProxyPasswordHelperIsNotExposedAsFieldLabel() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft = ConnectionDraft(relayKind = RelayKindNaiveProxy),
                    uiState = ConnectionUiState(),
                )
            }
        }

        composeRule.onNodeWithText("NaiveProxy password").assertExists()
        composeRule
            .onAllNodesWithContentDescription(
                "Stored in the secure relay credential store.",
            ).assertCountEquals(0)
    }

    @Test
    fun naiveProxyInvalidPathShowsPathError() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft =
                        ConnectionDraft(
                            relayKind = RelayKindNaiveProxy,
                            relayNaivePath = "proxy",
                        ),
                    uiState =
                        ConnectionUiState(
                            validationErrors = persistentMapOf(ConnectionFieldRelayNaivePath to "absolute_path"),
                        ),
                )
            }
        }

        composeRule.onNodeWithText("Path must start with /.").assertExists()
    }

    @Test
    fun naiveProxyPathNoticeShowsOnlyWithoutPin() {
        val notice = "This path is not sent without a certificate pin. Set a pin below to use the path."
        var draft by mutableStateOf(ConnectionDraft(relayKind = RelayKindNaiveProxy, relayNaivePath = "/proxy"))
        composeRule.setContent {
            RipDpiTheme { RelayFieldsWithAdvanced(draft = draft, uiState = ConnectionUiState()) }
        }

        composeRule.onNodeWithText(notice).assertExists()
        draft = draft.copy(relayNaiveServerPinSha256 = "ab".repeat(32))
        composeRule.onNodeWithText(notice).assertDoesNotExist()
        draft = draft.copy(relayNaiveServerPinSha256 = "", relayNaivePath = "")
        composeRule.onNodeWithText(notice).assertDoesNotExist()
    }

    @Test
    fun torFieldsRenderBridgeLineAndAnonymityLatencyCaveat() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft = ConnectionDraft(relayKind = RelayKindTor),
                    uiState = ConnectionUiState(),
                )
            }
        }

        composeRule.onNodeWithText("Bridge line").assertExists()
        composeRule
            .onNodeWithText(
                "Paste an obfs4 bridge line. Tor bootstraps only through this pluggable transport, " +
                    "never a direct connection.",
            ).assertExists()
        composeRule.onNodeWithText("Tor is slower and anonymizes traffic differently").assertExists()
        composeRule
            .onNodeWithText(
                "Traffic is relayed through the volunteer Tor network, so expect higher latency than a direct relay. " +
                    "Anonymity is provided by Tor, not by RIPDPI. Tor carries TCP and DNS only; UDP is not supported.",
            ).assertExists()
    }

    @Test
    fun masqueFieldsRenderCloudflareDirectChipAndMtlsInputs() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft =
                        ConnectionDraft(
                            relayKind = RelayKindMasque,
                            relayMasqueAuthMode = RelayMasqueAuthModeCloudflareMtls,
                        ),
                    uiState =
                        ConnectionUiState(
                            supportsMasquePrivacyPass = true,
                            masquePrivacyPassBuildStatus = MasquePrivacyPassBuildStatus.Available,
                        ),
                )
            }
        }

        composeRule.onNodeWithText("Cloudflare Direct").assertExists()
        composeRule.onNodeWithText("Client certificate chain (PEM)").assertExists()
        composeRule.onNodeWithText("Client private key (PEM)").assertExists()
        composeRule.onNodeWithText("Import certificate").assertExists()
        composeRule.onNodeWithText("Import private key").assertExists()
        composeRule.onNodeWithText("Import PKCS#12 bundle").assertExists()
        composeRule.onNodeWithText("MASQUE auth token").assertDoesNotExist()
    }

    @Test
    fun masqueBearerModeKeepsTokenInputAndHidesMtlsInputs() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft =
                        ConnectionDraft(
                            relayKind = RelayKindMasque,
                            relayMasqueAuthMode = RelayMasqueAuthModeBearer,
                        ),
                    uiState =
                        ConnectionUiState(
                            supportsMasquePrivacyPass = true,
                            masquePrivacyPassBuildStatus = MasquePrivacyPassBuildStatus.Available,
                        ),
                )
            }
        }

        composeRule.onNodeWithText("MASQUE auth token").assertExists()
        composeRule.onNodeWithText("Client certificate chain (PEM)").assertDoesNotExist()
        composeRule.onNodeWithText("Client private key (PEM)").assertDoesNotExist()
    }

    @Test
    fun chainRelayFieldsRenderOrderedHopsTrustWarningAndAddControl() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft =
                        ConnectionDraft(
                            relayKind = RelayKindChainRelay,
                            relayChainEntryProfileId = "entry",
                            relayChainExitProfileId = "exit",
                        ),
                    uiState =
                        ConnectionUiState(
                            relayProfiles =
                                persistentListOf(
                                    RelayProfileUiState(
                                        id = "entry",
                                        kind = RelayKindVlessReality,
                                        kindLabel = "VLESS + Reality",
                                        jurisdiction = "RU",
                                        operatorName = "Entry Transit",
                                    ),
                                    RelayProfileUiState(
                                        id = "exit",
                                        kind = RelayKindMasque,
                                        kindLabel = "MASQUE",
                                        jurisdiction = "ru",
                                        operatorName = "Exit Transit",
                                    ),
                                ),
                            relayChainHopStatus =
                                RelayChainHopStatusUiState(
                                    entry = RelayChainHopUiState(statusLabel = "Connected", latencyMs = 24L),
                                    exit = RelayChainHopUiState(statusLabel = "Connecting", latencyMs = 61L),
                                ),
                            relayChainTrustWarning = RelayTrustDomainWarning(sharedJurisdiction = "RU"),
                        ),
                )
            }
        }

        composeRule.onNodeWithText("Hop 1 · Entry").assertExists()
        composeRule.onNodeWithText("Hop 2 · Exit").assertExists()
        composeRule.onNodeWithText("entry · VLESS + Reality", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Exit Transit · ru").assertExists()
        composeRule.onNodeWithText("Connected · 24 ms").assertExists()
        composeRule.onNodeWithText("Connecting · 61 ms").assertExists()
        composeRule.onNodeWithText("Shared trust domain").assertExists()
        composeRule.onNodeWithText("Each hop adds latency").assertExists()
        composeRule.onNodeWithText("Add hop").assertExists()
    }

    @Test
    fun chainRelayFieldsShowsValidationError() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft = ConnectionDraft(relayKind = RelayKindChainRelay),
                    uiState =
                        ConnectionUiState(
                            validationErrors = persistentMapOf(ConnectionFieldRelayChain to "required"),
                        ),
                )
            }
        }

        composeRule.onNodeWithText("Select both entry and exit servers.").assertExists()
    }

    @Test
    fun chainRelayFieldsWarnWhenTrustMetadataIsMissing() {
        composeRule.setContent {
            RipDpiTheme {
                RelayKindFields(
                    draft =
                        ConnectionDraft(
                            relayKind = RelayKindChainRelay,
                            relayChainEntryProfileId = "entry",
                            relayChainExitProfileId = "exit",
                        ),
                    uiState =
                        ConnectionUiState(
                            relayChainTrustWarning =
                                RelayTrustDomainWarning(
                                    missingEntryTrustDomain = true,
                                ),
                        ),
                )
            }
        }

        composeRule.onNodeWithText("Missing trust metadata").assertExists()
        composeRule.onNodeWithText("Entry hop is missing jurisdiction or operator metadata.").assertExists()
    }
}
