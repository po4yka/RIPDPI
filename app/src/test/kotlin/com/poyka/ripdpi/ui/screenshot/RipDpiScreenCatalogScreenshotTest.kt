package com.poyka.ripdpi.ui.screenshot

import androidx.compose.runtime.Composable
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.feature.connection.OnboardingPersona
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingCompletionPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingInfoPageCount
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingTestPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingUiState
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationState
import com.poyka.ripdpi.ui.feature.onboarding.SetupPageKind
import com.poyka.ripdpi.ui.feature.onboarding.onboardingPageIndex
import com.poyka.ripdpi.ui.previews.RipDpiAboutPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiAdvancedSettingsPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiBiometricPinPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiBiometricPromptPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiConfigPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiCustomizationPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiDataTransparencyPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiDetectionCheckDarkPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiDetectionCheckPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiDiagnosticsScanPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiDiagnosticsSharePreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiDnsSettingsPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHistoryPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHomeCompactPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHomeConnectingPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHomeDarkPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHomeDisconnectedPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHomeErrorPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHomeExpandedPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiHomeHighContrastPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiIntroLargeFontPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiLogsEmptyDarkPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiLogsPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiModeEditorInvalidChainPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiModeEditorPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiSettingsDarkPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiSettingsMediumPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiStrategyConfigPreviewScene
import com.poyka.ripdpi.ui.previews.RipDpiVpnPermissionDialogPreviewScene
import com.poyka.ripdpi.ui.screens.connection.imports.ProfileShareScreen
import com.poyka.ripdpi.ui.screens.connection.imports.previewProfileShareUiState
import com.poyka.ripdpi.ui.screens.connection.imports.renderShareQrBitmap
import com.poyka.ripdpi.ui.screens.connection.subscription.SubscriptionFailoverScreen
import com.poyka.ripdpi.ui.screens.connection.subscription.previewSubscriptionFailoverUiState
import com.poyka.ripdpi.ui.screens.diagnostics.tools.replay.ReplayHistoryScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tuner.StrategyTunerScreen
import com.poyka.ripdpi.ui.screens.diagnostics.tools.tuner.previewStrategyTunerUiState
import com.poyka.ripdpi.ui.screens.onboarding.OnboardingScreen
import com.poyka.ripdpi.ui.screens.onboarding.OnboardingScreenActions
import com.poyka.ripdpi.ui.screens.status.health.ConnectionHealthScreen
import com.poyka.ripdpi.ui.screens.status.health.previewConnectionHealthUiState
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RipDpiScreenCatalogScreenshotTest {
    @Test
    fun homeExpandedScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeExpandedScreen",
            testClassFqn = FQN,
            widthDp = 1040,
            heightDp = 920,
        ) {
            RipDpiHomeExpandedPreviewScene()
        }
    }

    @Test
    fun settingsMediumScreen() {
        captureRipDpiScreenshot(widthDp = 720, heightDp = 1100) {
            RipDpiSettingsMediumPreviewScene()
        }
    }

    @Test
    fun introLargeFontScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900, fontScale = 1.3f) {
            RipDpiIntroLargeFontPreviewScene()
        }
    }

    @Test
    fun onboardingIntroScreen() {
        captureOnboardingScreen(OnboardingUiState(currentPage = 0))
    }

    @Test
    fun onboardingPersonaSetupScreen() {
        captureOnboardingScreen(
            OnboardingUiState(
                currentPage = OnboardingInfoPageCount,
                selectedMode = Mode.VPN,
            ),
        )
    }

    @Test
    fun onboardingModeSetupScreen() {
        captureOnboardingScreen(
            OnboardingUiState(
                currentPage = OnboardingInfoPageCount + 1,
                selectedMode = Mode.VPN,
            ),
        )
    }

    @Test
    fun onboardingLocalFirstScreen() {
        captureOnboardingScreen(OnboardingUiState(currentPage = 1))
    }

    @Test
    fun onboardingAdvancedPersonaScreen() {
        captureOnboardingScreen(
            OnboardingUiState(currentPage = OnboardingInfoPageCount, selectedPersona = OnboardingPersona.Advanced.id),
        )
    }

    @Test
    fun onboardingProxyDnsScreen() {
        captureOnboardingScreen(
            OnboardingUiState(
                currentPage = OnboardingInfoPageCount + 2,
                selectedMode = Mode.Proxy,
                selectedPersona = OnboardingPersona.Advanced.id,
            ),
        )
    }

    @Test
    fun onboardingProxyModeScreen() {
        captureOnboardingScreen(
            OnboardingUiState(currentPage = OnboardingInfoPageCount + 1, selectedMode = Mode.Proxy),
        )
    }

    @Test
    fun onboardingPresetReadyScreen() {
        captureOnboardingScreen(OnboardingUiState(currentPage = OnboardingInfoPageCount, presetApplied = true))
    }

    @Test
    fun onboardingPresetConnectScreen() {
        captureOnboardingScreen(OnboardingUiState(currentPage = OnboardingInfoPageCount + 1, presetApplied = true))
    }

    @Test
    fun onboardingPresetTroubleScreen() {
        captureOnboardingScreen(OnboardingUiState(currentPage = OnboardingInfoPageCount + 2, presetApplied = true))
    }

    @Test
    fun onboardingBackgroundScreen() {
        captureOnboardingScreen(
            OnboardingUiState(
                currentPage = OnboardingInfoPageCount + 3,
                selectedPersona = OnboardingPersona.Advanced.id,
            ),
        )
    }

    @Test
    fun onboardingOwnServerScreen() {
        captureOnboardingScreen(
            OnboardingUiState(
                currentPage = onboardingPageIndex(SetupPageKind.OwnServer),
                selectedPersona = OnboardingPersona.Advanced.id,
            ),
        )
    }

    @Test
    fun onboardingCompletionScreen() {
        captureOnboardingScreen(
            OnboardingUiState(
                currentPage = OnboardingCompletionPageIndex,
                validationState =
                    OnboardingValidationState.Success(
                        mode = Mode.VPN,
                        dnsSummary = "",
                        volumeTested = true,
                    ),
            ),
        )
    }

    @Test
    fun onboardingIntroMaximumFontScreen() {
        captureOnboardingScreen(
            uiState = OnboardingUiState(currentPage = 0),
            widthDp = 411,
            heightDp = 891,
            fontScale = 2f,
        )
    }

    @Test
    fun onboardingPersonaMaximumFontScreen() {
        captureOnboardingScreen(
            uiState = OnboardingUiState(currentPage = OnboardingInfoPageCount),
            widthDp = 411,
            heightDp = 891,
            fontScale = 2f,
        )
    }

    @Test
    fun onboardingModeMaximumFontScreen() {
        captureOnboardingScreen(
            uiState = OnboardingUiState(currentPage = OnboardingInfoPageCount + 1),
            widthDp = 411,
            heightDp = 891,
            fontScale = 2f,
        )
    }

    @Test
    fun onboardingValidationMaximumFontScreen() {
        captureOnboardingScreen(
            uiState = OnboardingUiState(currentPage = OnboardingTestPageIndex),
            widthDp = 411,
            heightDp = 891,
            fontScale = 2f,
        )
    }

    @Test
    fun onboardingValidationIdleScreen() {
        captureOnboardingValidationScreen(OnboardingValidationState.Idle)
    }

    @Test
    fun onboardingValidationRunningScreen() {
        captureOnboardingValidationScreen(OnboardingValidationState.RunningTrafficCheck(Mode.VPN))
    }

    @Test
    fun onboardingValidationStartingScreen() {
        captureOnboardingValidationScreen(OnboardingValidationState.StartingMode(Mode.Proxy))
    }

    @Test
    fun onboardingValidationRequestingNotificationsScreen() {
        captureOnboardingValidationScreen(OnboardingValidationState.RequestingNotifications)
    }

    @Test
    fun onboardingValidationRequestingVpnConsentScreen() {
        captureOnboardingValidationScreen(OnboardingValidationState.RequestingVpnConsent)
    }

    @Test
    fun onboardingValidationSuccessScreen() {
        captureOnboardingValidationScreen(
            OnboardingValidationState.Success(
                mode = Mode.VPN,
                dnsSummary = "Encrypted DNS · AdGuard (DoH)",
                volumeTested = true,
            ),
        )
    }

    @Test
    fun onboardingValidationFailureScreen() {
        captureOnboardingValidationScreen(
            OnboardingValidationState.Failed(
                reason = "VPN permission was denied",
                suggestedMode = Mode.Proxy,
            ),
        )
    }

    @Test
    fun homeCompactScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeCompactScreen",
            testClassFqn = FQN,
            widthDp = 390,
            heightDp = 800,
        ) {
            RipDpiHomeCompactPreviewScene()
        }
    }

    @Test
    fun homeDarkScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeDarkScreen",
            testClassFqn = FQN,
            widthDp = 720,
            heightDp = 920,
        ) {
            RipDpiHomeDarkPreviewScene()
        }
    }

    @Test
    fun settingsDarkScreen() {
        captureRipDpiScreenshot(widthDp = 720, heightDp = 1100) {
            RipDpiSettingsDarkPreviewScene()
        }
    }

    @Test
    fun diagnosticsScanScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiDiagnosticsScanPreviewScene()
        }
    }

    @Test
    fun diagnosticsShareScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiDiagnosticsSharePreviewScene()
        }
    }

    @Test
    fun connectionHealthScreen() =
        withUtcScreenshotTime {
            captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
                RipDpiTheme {
                    ConnectionHealthScreen(uiState = previewConnectionHealthUiState(), onBack = {})
                }
            }
        }

    @Test
    fun connectionHealthMaximumFontScreen() =
        withUtcScreenshotTime {
            val previewState = previewConnectionHealthUiState()
            captureRipDpiScreenshot(widthDp = 411, heightDp = 891, fontScale = 2f) {
                RipDpiTheme {
                    ConnectionHealthScreen(
                        uiState =
                            previewState.copy(
                                rows = persistentListOf(previewState.rows.first()),
                                latencyDistributions = persistentListOf(),
                                dnsCounters = null,
                            ),
                        onBack = {},
                    )
                }
            }
        }

    @Test
    fun subscriptionFailoverScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiTheme {
                SubscriptionFailoverScreen(
                    uiState = previewSubscriptionFailoverUiState(),
                    onBack = {},
                    onAddSubscription = {},
                )
            }
        }
    }

    @Test
    fun profileShareScreen() {
        val uiState = previewProfileShareUiState()
        val qrBitmap = renderShareQrBitmap(requireNotNull(uiState.shareUri))
        captureRipDpiScreenshot(widthDp = 420, heightDp = 1400) {
            RipDpiTheme {
                ProfileShareScreen(
                    uiState = uiState,
                    qrBitmap = qrBitmap,
                    qrLoading = false,
                    onBack = {},
                    onCopyLink = {},
                    onShareLink = {},
                    onCopySheet = {},
                    onShareSheet = {},
                )
            }
        }
    }

    @Test
    fun strategyTunerScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiTheme {
                StrategyTunerScreen(
                    state = previewStrategyTunerUiState(),
                    onBack = {},
                    onDomainsChanged = {},
                    onRun = {},
                    onCancel = {},
                    onApply = {},
                )
            }
        }
    }

    @Test
    fun homeDisconnectedScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeDisconnectedScreen",
            testClassFqn = FQN,
            widthDp = 420,
            heightDp = 800,
        ) {
            RipDpiHomeDisconnectedPreviewScene()
        }
    }

    @Test
    fun homeConnectingScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeConnectingScreen",
            testClassFqn = FQN,
            widthDp = 420,
            heightDp = 800,
        ) {
            RipDpiHomeConnectingPreviewScene()
        }
    }

    @Test
    fun homeErrorScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeErrorScreen",
            testClassFqn = FQN,
            widthDp = 420,
            heightDp = 800,
        ) {
            RipDpiHomeErrorPreviewScene()
        }
    }

    @Test
    fun configScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiConfigPreviewScene()
        }
    }

    @Test
    fun advancedSettingsScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 2400) {
            RipDpiAdvancedSettingsPreviewScene()
        }
    }

    @Test
    fun logsScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 800) {
            RipDpiLogsPreviewScene()
        }
    }

    @Test
    fun logsEmptyDarkScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 800) {
            RipDpiLogsEmptyDarkPreviewScene()
        }
    }

    @Test
    fun dnsSettingsScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 1200) {
            RipDpiDnsSettingsPreviewScene()
        }
    }

    @Test
    fun aboutScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 800) {
            RipDpiAboutPreviewScene()
        }
    }

    @Test
    fun dataTransparencyScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 800) {
            RipDpiDataTransparencyPreviewScene()
        }
    }

    @Test
    fun customizationScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiCustomizationPreviewScene()
        }
    }

    @Test
    fun historyScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiHistoryPreviewScene()
        }
    }

    @Test
    fun replayHistoryEmptyScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 800) {
            RipDpiTheme {
                ReplayHistoryScreen(
                    replays = persistentListOf(),
                    onRunScan = {},
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun biometricPromptScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 800) {
            RipDpiBiometricPromptPreviewScene()
        }
    }

    @Test
    fun biometricPinScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 800) {
            RipDpiBiometricPinPreviewScene()
        }
    }

    @Test
    fun vpnPermissionDialog() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 600) {
            RipDpiVpnPermissionDialogPreviewScene()
        }
    }

    // -- New screen coverage ----------------------------------------------------

    @Test
    fun detectionCheckScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiDetectionCheckPreviewScene()
        }
    }

    @Test
    fun detectionCheckDarkScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiDetectionCheckDarkPreviewScene()
        }
    }

    @Test
    fun modeEditorScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 1200) {
            RipDpiModeEditorPreviewScene()
        }
    }

    @Test
    fun modeEditorInvalidChainScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 720) {
            RipDpiModeEditorInvalidChainPreviewScene()
        }
    }

    @Test
    fun strategyConfigScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 900) {
            RipDpiStrategyConfigPreviewScene()
        }
    }

    // -- Multi-configuration variants ------------------------------------------

    @Test
    fun homeHighContrastScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeHighContrastScreen",
            testClassFqn = FQN,
            widthDp = 420,
            heightDp = 800,
        ) {
            RipDpiHomeHighContrastPreviewScene()
        }
    }

    @Test
    fun homeLargeFontScreen() {
        captureNamedRipDpiScreenshot(
            name = "homeLargeFontScreen",
            testClassFqn = FQN,
            widthDp = 420,
            heightDp = 900,
            fontScale = 1.5f,
        ) {
            RipDpiHomeCompactPreviewScene()
        }
    }

    @Test
    fun settingsLargeFontScreen() {
        captureRipDpiScreenshot(widthDp = 420, heightDp = 1200, fontScale = 1.5f) {
            RipDpiSettingsMediumPreviewScene()
        }
    }

    @Test
    fun settingsMaximumFontScreen() {
        captureRipDpiScreenshot(widthDp = 411, heightDp = 1600, fontScale = 2f) {
            RipDpiSettingsMediumPreviewScene()
        }
    }

    @Test
    fun diagnosticsMaximumFontScreen() {
        captureRipDpiScreenshot(widthDp = 411, heightDp = 1600, fontScale = 2f) {
            RipDpiDiagnosticsScanPreviewScene()
        }
    }

    @Test
    fun configMediumScreen() {
        captureRipDpiScreenshot(widthDp = 720, heightDp = 900) {
            RipDpiConfigPreviewScene()
        }
    }

    @Test
    fun detectionCheckMediumScreen() {
        captureRipDpiScreenshot(widthDp = 720, heightDp = 900) {
            RipDpiDetectionCheckPreviewScene()
        }
    }

    private fun captureOnboardingValidationScreen(validationState: OnboardingValidationState) {
        val validationBusy =
            when (validationState) {
                OnboardingValidationState.Idle,
                is OnboardingValidationState.Success,
                is OnboardingValidationState.Failed,
                -> false

                OnboardingValidationState.RequestingNotifications,
                OnboardingValidationState.RequestingVpnConsent,
                is OnboardingValidationState.StartingMode,
                is OnboardingValidationState.CheckingDns,
                is OnboardingValidationState.RunningTrafficCheck,
                -> true
            }
        captureOnboardingScreen(
            uiState =
                OnboardingUiState(
                    currentPage = OnboardingTestPageIndex,
                    validationState = validationState,
                    canFinishAnyway = !validationBusy,
                    canFinishKeepingRunning = validationState is OnboardingValidationState.Success,
                    canFinishDisconnected = validationState is OnboardingValidationState.Success,
                ),
        )
    }

    private fun captureOnboardingScreen(
        uiState: OnboardingUiState,
        widthDp: Int = 420,
        heightDp: Int = 900,
        fontScale: Float = 1f,
    ) {
        captureRipDpiScreenshot(widthDp = widthDp, heightDp = heightDp, fontScale = fontScale) {
            OnboardingScreenPreviewScene(uiState)
        }
    }

    private companion object {
        const val FQN = "com.poyka.ripdpi.ui.screenshot.RipDpiScreenCatalogScreenshotTest"
    }
}

@Composable
private fun OnboardingScreenPreviewScene(uiState: OnboardingUiState) {
    RipDpiTheme(themePreference = "light") {
        OnboardingScreen(
            uiState = uiState,
            actions = OnboardingScreenActions(),
        )
    }
}
