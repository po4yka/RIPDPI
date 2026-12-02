package com.poyka.ripdpi.ui.screens

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.R
import com.poyka.ripdpi.backup.BackupRestoreUiState
import com.poyka.ripdpi.data.ProxyProfile
import com.poyka.ripdpi.data.RelayMieruMultiplexingHigh
import com.poyka.ripdpi.data.RelayMieruProtocolUdp
import com.poyka.ripdpi.data.RelaySshAuthTypePassword
import com.poyka.ripdpi.data.awg.AwgProfileForm
import com.poyka.ripdpi.service.check.ownedstack.OwnedStackBrowserSupport
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingCompletionPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingPages
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingTestPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingUiState
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.localization.assertNoClippedText
import com.poyka.ripdpi.ui.screens.connection.editors.anytls.AnyTlsEditorField
import com.poyka.ripdpi.ui.screens.connection.editors.anytls.AnyTlsProfileEditorState
import com.poyka.ripdpi.ui.screens.connection.editors.anytls.AnyTlsProfileScreen
import com.poyka.ripdpi.ui.screens.connection.editors.anytls.AnyTlsProfileUiState
import com.poyka.ripdpi.ui.screens.connection.editors.awg.AmneziaWgEditorState
import com.poyka.ripdpi.ui.screens.connection.editors.awg.AmneziaWgProfileScreen
import com.poyka.ripdpi.ui.screens.connection.editors.awg.AmneziaWgProfileUiState
import com.poyka.ripdpi.ui.screens.connection.editors.awg.AwgCohortOption
import com.poyka.ripdpi.ui.screens.connection.editors.mieru.MieruEditorField
import com.poyka.ripdpi.ui.screens.connection.editors.mieru.MieruProfileEditorState
import com.poyka.ripdpi.ui.screens.connection.editors.mieru.MieruProfileScreen
import com.poyka.ripdpi.ui.screens.connection.editors.mieru.MieruProfileUiState
import com.poyka.ripdpi.ui.screens.connection.editors.ssh.SshEditorField
import com.poyka.ripdpi.ui.screens.connection.editors.ssh.SshProfileEditorState
import com.poyka.ripdpi.ui.screens.connection.editors.ssh.SshProfileScreen
import com.poyka.ripdpi.ui.screens.connection.editors.ssh.SshProfileUiState
import com.poyka.ripdpi.ui.screens.connection.imports.ProfileImportConfirmScreen
import com.poyka.ripdpi.ui.screens.connection.imports.ProfileImportConfirmUiState
import com.poyka.ripdpi.ui.screens.connection.imports.ProfileShareRouteUiState
import com.poyka.ripdpi.ui.screens.connection.imports.ProfileShareScreen
import com.poyka.ripdpi.ui.screens.connection.imports.scanner.QrScannerScreen
import com.poyka.ripdpi.ui.screens.connection.imports.scanner.QrScannerUiState
import com.poyka.ripdpi.ui.screens.connection.imports.scanner.ScannerCameraState
import com.poyka.ripdpi.ui.screens.connection.subscription.SubscriptionStatusScreen
import com.poyka.ripdpi.ui.screens.connection.subscription.SubscriptionStatusUiState
import com.poyka.ripdpi.ui.screens.detection.check.DetectionCheckScreen
import com.poyka.ripdpi.ui.screens.detection.check.DetectionCheckUiState
import com.poyka.ripdpi.ui.screens.diagnostics.tools.browser.OwnedStackBrowserScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.browser.OwnedStackBrowserUiState
import com.poyka.ripdpi.ui.screens.diagnostics.tools.pcap.PcapCaptureListScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.pcap.PcapViewerScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.replay.ReplayHistoryScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tuner.StrategyTunerScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tuner.StrategyTunerUiState
import com.poyka.ripdpi.ui.screens.onboarding.OnboardingScreen
import com.poyka.ripdpi.ui.screens.onboarding.OnboardingScreenActions
import com.poyka.ripdpi.ui.screens.settings.backup.BackupRestoreScreen
import com.poyka.ripdpi.ui.screens.settings.backup.DataTransparencyScreen
import com.poyka.ripdpi.ui.screens.settings.customization.AboutScreen
import com.poyka.ripdpi.ui.screens.settings.customization.AppCustomizationScreen
import com.poyka.ripdpi.ui.screens.settings.dns.DnsSettingsScreen
import com.poyka.ripdpi.ui.screens.settings.permissions.BiometricPromptScreen
import com.poyka.ripdpi.ui.screens.settings.permissions.BiometricPromptStage
import com.poyka.ripdpi.ui.screens.settings.routes.RuleEditorPersistenceActions
import com.poyka.ripdpi.ui.screens.settings.routes.RuleEditorScreen
import com.poyka.ripdpi.ui.screens.settings.routes.RuleEditorUiState
import com.poyka.ripdpi.ui.screens.status.health.ConnectionHealthScreen
import com.poyka.ripdpi.ui.screens.status.health.ConnectionHealthUiState
import com.poyka.ripdpi.ui.testing.AwgTestTags
import com.poyka.ripdpi.ui.testing.BackupTestTags
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** REQ-UIX-M3L-REMAINING: the remaining screen families keep every text and primary action in Arabic at 200% font. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h900dp")
class ArabicLargeFontScreensTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun onboardingPagesKeepTheirTextAndContinueAction() {
        OnboardingPages.indices.forEach { page ->
            render {
                OnboardingScreen(
                    uiState = OnboardingUiState(currentPage = page, totalPages = OnboardingPages.size),
                    actions = OnboardingScreenActions(),
                )
            }
            composeRule.assertNoClippedText("onboarding page $page")
            val primary =
                when (page) {
                    OnboardingTestPageIndex -> RipDpiTestTags.OnboardingValidateAction
                    OnboardingCompletionPageIndex -> RipDpiTestTags.OnboardingCompletionDone
                    else -> RipDpiTestTags.OnboardingContinue
                }
            composeRule.onNodeWithTag(primary).assertIsDisplayed()
        }
    }

    @Test
    fun aboutAndDataTransparencyKeepTheirText() {
        render { AboutScreen(onBack = {}) }
        composeRule.assertNoClippedText("about")
        render { DataTransparencyScreen(onBack = {}) }
        composeRule.assertNoClippedText("data transparency")
    }

    @Test
    fun ruleEditorKeepsTextAndSaveAction() {
        render {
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
        composeRule.onNodeWithTag(RipDpiTestTags.RuleEditorSave).assertIsDisplayed()
        composeRule.assertNoClippedText("rule editor")
    }

    @Test
    fun relayProfileEditorsKeepTextAndSaveAction() {
        render {
            SshProfileScreen(
                uiState =
                    SshProfileUiState(
                        editor =
                            SshProfileEditorState(
                                rawTextByField =
                                    mapOf(
                                        SshEditorField.DISPLAY_NAME to "Home bastion",
                                        SshEditorField.SERVER to "bastion.example.com",
                                        SshEditorField.SERVER_PORT to "22",
                                        SshEditorField.USERNAME to "deploy",
                                    ),
                                authType = RelaySshAuthTypePassword,
                                strictHostKey = true,
                            ),
                    ),
                onBack = {},
                onFieldChanged = { _, _ -> },
                onAuthTypeSelected = {},
                onStrictHostKeyChanged = {},
                onRevealPrivateKey = {},
                onRevealPassphrase = {},
                onSave = {},
            )
        }
        composeRule.onNodeWithText(text(R.string.ssh_save_action)).assertIsDisplayed()
        composeRule.assertNoClippedText("ssh editor")

        render {
            MieruProfileScreen(
                uiState =
                    MieruProfileUiState(
                        editor =
                            MieruProfileEditorState(
                                rawTextByField =
                                    mapOf(
                                        MieruEditorField.DISPLAY_NAME to "Home Mieru",
                                        MieruEditorField.SERVER to "mieru.example.com",
                                        MieruEditorField.SERVER_PORT to "8443",
                                    ),
                                protocol = RelayMieruProtocolUdp,
                                multiplexing = RelayMieruMultiplexingHigh,
                            ),
                    ),
                onBack = {},
                onFieldChanged = { _, _ -> },
                onProtocolSelected = {},
                onMultiplexingSelected = {},
                onSave = {},
            )
        }
        composeRule.onNodeWithText(text(R.string.mieru_save_action)).assertIsDisplayed()
        composeRule.assertNoClippedText("mieru editor")

        render {
            AnyTlsProfileScreen(
                uiState =
                    AnyTlsProfileUiState(
                        editor =
                            AnyTlsProfileEditorState(
                                rawTextByField =
                                    mapOf(
                                        AnyTlsEditorField.DISPLAY_NAME to "Frankfurt AnyTLS",
                                        AnyTlsEditorField.SERVER to "anytls.example.net",
                                        AnyTlsEditorField.SERVER_PORT to "8443",
                                    ),
                            ),
                    ),
                onBack = {},
                onFieldChanged = { _, _ -> },
                onSave = {},
            )
        }
        composeRule.onNodeWithText(text(R.string.anytls_save_action)).assertIsDisplayed()
        composeRule.assertNoClippedText("anytls editor")
    }

    @Test
    fun captureAndReplayScreensKeepTheirText() {
        render {
            PcapCaptureListScreen(
                captures = persistentListOf(),
                onCaptureSelected = {},
                onBack = {},
                onOpenAdvancedSettings = {},
            )
        }
        composeRule.assertNoClippedText("pcap capture list")
        render { ReplayHistoryScreen(replays = persistentListOf(), onRunScan = {}, onBack = {}) }
        composeRule.onNodeWithTag(RipDpiTestTags.ReplayHistoryRunScanAction).assertIsDisplayed()
        composeRule.assertNoClippedText("replay history")
    }

    @Test
    fun ownedStackBrowserKeepsItsText() {
        render {
            OwnedStackBrowserScreen(
                uiState =
                    OwnedStackBrowserUiState(
                        support =
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = false,
                            ),
                    ),
                onBack = {},
                onUrlChanged = {},
                onOpen = {},
            )
        }
        composeRule.assertNoClippedText("owned stack browser")
    }

    @Test
    fun settingsFamilyScreensKeepTheirText() {
        render {
            DnsSettingsScreen(
                uiState = SettingsUiState(),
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
        composeRule.assertNoClippedText("dns settings")
        render {
            BackupRestoreScreen(
                state = BackupRestoreUiState(),
                snackbarHostState = SnackbarHostState(),
                onBack = {},
                onExportClick = {},
                onShareRedactedClick = {},
                onImportClick = {},
                onResetClick = {},
            )
        }
        composeRule.onNodeWithTag(BackupTestTags.BackupExportButton).assertIsDisplayed()
        composeRule.assertNoClippedText("backup restore")
        render {
            AppCustomizationScreen(
                uiState = SettingsUiState(),
                onBack = {},
                onIconSelected = {},
                onThemedIconChanged = {},
            )
        }
        composeRule.assertNoClippedText("app customization")
    }

    @Test
    fun appLockPromptKeepsTextAndPrimaryAction() {
        listOf(BiometricPromptStage.Biometric, BiometricPromptStage.Pin).forEach { stage ->
            render {
                BiometricPromptScreen(
                    uiState = SettingsUiState(),
                    stage = stage,
                    pin = "",
                    pinError = null,
                    onAuthenticate = {},
                    onUseBackupPin = {},
                    onBackToBiometric = {},
                    onPinChanged = {},
                    onSubmitPin = {},
                )
            }
            composeRule.onNodeWithTag(RipDpiTestTags.BiometricPromptPrimaryAction).assertIsDisplayed()
            composeRule.assertNoClippedText("app lock $stage")
        }
    }

    @Test
    fun subscriptionAndProfileImportScreensKeepTheirText() {
        render {
            SubscriptionStatusScreen(
                uiState = SubscriptionStatusUiState(),
                onBack = {},
                onToggleSecrets = {},
                onRefresh = {},
                onDelete = {},
                onAddSubscription = {},
                migrationContent = {},
            )
        }
        composeRule.assertNoClippedText("subscription status")
        render {
            ProfileImportConfirmScreen(
                uiState =
                    ProfileImportConfirmUiState(
                        profile =
                            ProxyProfile.Vless(
                                id = "profile-vless-0001",
                                displayName = "Frankfurt VLESS",
                                groupId = "group-import-0001",
                                server = "203.0.113.10",
                                serverPort = 443,
                                uuid = "11111111-2222-3333-4444-555555555555",
                            ),
                    ),
                onBack = {},
                onConfirm = {},
            )
        }
        composeRule.assertNoClippedText("profile import confirm")
        render {
            ProfileShareScreen(
                uiState = ProfileShareRouteUiState(loading = false, unshareable = true),
                qrBitmap = null,
                qrLoading = false,
                onBack = {},
                onCopyLink = {},
                onShareLink = {},
                onCopySheet = {},
                onShareSheet = {},
            )
        }
        composeRule.assertNoClippedText("profile share")
    }

    @Test
    fun healthTunerAndDetectionScreensKeepTheirText() {
        render { ConnectionHealthScreen(uiState = ConnectionHealthUiState(), onBack = {}) }
        composeRule.assertNoClippedText("connection health")
        render {
            StrategyTunerScreen(
                state = StrategyTunerUiState(),
                onBack = {},
                onDomainsChanged = {},
                onRun = {},
                onCancel = {},
                onApply = {},
            )
        }
        composeRule.assertNoClippedText("strategy tuner")
        render {
            DetectionCheckScreen(
                uiState = DetectionCheckUiState(),
                onStart = {},
                onStop = {},
                onBack = {},
                onDismissOnboarding = {},
                onReloadCommunityStats = {},
                onRequestPermissions = {},
            )
        }
        composeRule.onNodeWithTag(RipDpiTestTags.DetectionRunCheck).assertIsDisplayed()
        composeRule.assertNoClippedText("detection check")
    }

    @Test
    fun awgEditorAndPcapViewerKeepTextAndPrimaryAction() {
        render {
            AmneziaWgProfileScreen(
                uiState =
                    AmneziaWgProfileUiState(
                        editor = AmneziaWgEditorState.initial(),
                        cohortOptions =
                            persistentListOf(
                                AwgCohortOption(id = AwgProfileForm.CUSTOM_COHORT_ID, displayNameKey = ""),
                            ),
                    ),
                onBack = {},
                onFieldChanged = { _, _ -> },
                onNameChanged = {},
                onGenerateKeyPair = {},
                onCohortSelected = {},
                onCarrierSelected = {},
                onPasteConf = {},
                onRevealSecret = {},
                onConnect = {},
                onSave = {},
                onResolveCohortReplacement = {},
                onDelete = {},
            )
        }
        composeRule.onNodeWithTag(AwgTestTags.AwgConnectAction).assertIsDisplayed()
        composeRule.assertNoClippedText("awg editor")
        render {
            PcapViewerScreen(
                fileName = "capture.pcap",
                packetCount = null,
                packets = persistentListOf(),
                onBack = {},
                failureReason = "Capture could not be read",
                onRetry = {},
            )
        }
        composeRule.assertNoClippedText("pcap viewer")
    }

    @Test
    fun qrScannerKeepsItsNonCameraStates() {
        listOf(ScannerCameraState.PERMISSION_DENIED, ScannerCameraState.REQUESTING_PERMISSION).forEach { camera ->
            render {
                QrScannerScreen(
                    uiState = QrScannerUiState(cameraState = camera, canRequestCameraPermissionAgain = true),
                    onBack = {},
                    onQrDecoded = {},
                    onDismissError = {},
                    onPickImage = {},
                    onRequestCameraPermission = {},
                    onOpenAppSettings = {},
                )
            }
            composeRule.assertNoClippedText("qr scanner $camera")
        }
    }

    private var screen by mutableStateOf<@Composable () -> Unit>({})
    private var hosted = false

    private fun render(content: @Composable () -> Unit) {
        if (!hosted) {
            hosted = true
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                ) {
                    RipDpiTheme { key(screen) { screen() } }
                }
            }
        }
        composeRule.runOnIdle { screen = content }
        composeRule.waitForIdle()
    }

    private fun text(id: Int): String =
        ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)
}
