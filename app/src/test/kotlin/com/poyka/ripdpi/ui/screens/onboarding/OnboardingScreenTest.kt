package com.poyka.ripdpi.ui.screens.onboarding

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingCompletionPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingInfoPageCount
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingPages
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingTestPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingUiState
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationState
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationStep
import com.poyka.ripdpi.ui.feature.onboarding.SetupPageKind
import com.poyka.ripdpi.ui.feature.onboarding.onboardingPageIndex
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class OnboardingScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `onboarding exposes stable selector contract`() {
        renderOnboarding(OnboardingUiState(currentPage = 0))

        composeRule.onNodeWithTag(RipDpiTestTags.screen(Route.Onboarding)).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingSkip).assertExists()
        composeRule.onNodeWithText("Skip setup").assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingContinue).assertExists()
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingBack).assertCountEquals(0)
    }

    @Test
    fun `setup pages do not show a top skip action`() {
        renderOnboarding(uiState = OnboardingUiState(currentPage = OnboardingInfoPageCount))

        // Setup steps rely on safe defaults + the bottom CTA; no top "Use recommended"/skip.
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingSkip).assertCountEquals(0)
        composeRule.onAllNodesWithText("Use recommended").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w1300dp-h900dp")
    fun `expanded window keeps the continue action inside the form column`() {
        composeRule.setContent {
            RipDpiTheme {
                OnboardingScreen(uiState = OnboardingUiState(currentPage = 1), actions = OnboardingScreenActions())
            }
        }

        val bounds = composeRule.onNodeWithTag(RipDpiTestTags.OnboardingContinue).fetchSemanticsNode().boundsInRoot
        val width = bounds.width
        assertTrue("Continue must not stretch across the window", width <= 700f * composeRule.density.density)
    }

    @Test
    fun `second step exposes back to the intro`() {
        var back = false
        composeRule.setContent {
            RipDpiTheme {
                OnboardingScreen(
                    uiState = OnboardingUiState(currentPage = 1),
                    actions = OnboardingScreenActions(onBack = { back = true }),
                )
            }
        }

        composeRule.onNodeWithContentDescription("Navigate back").performClick()

        assertTrue(back)
    }

    @Test
    fun `system back returns to the previous step and keeps selections`() {
        var uiState by mutableStateOf(
            OnboardingUiState(
                currentPage = onboardingPageIndex(SetupPageKind.ModeSelection),
                selectedPersona = "advanced",
                selectedMode = Mode.Proxy,
            ),
        )
        lateinit var backDispatcher: OnBackPressedDispatcher
        composeRule.setContent {
            backDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            RipDpiTheme {
                OnboardingScreen(
                    uiState = uiState,
                    actions =
                        OnboardingScreenActions(
                            onBack = { uiState = uiState.copy(currentPage = uiState.currentPage - 1) },
                            onContinue = { uiState = uiState.copy(currentPage = uiState.currentPage + 1) },
                        ),
                )
            }
        }

        composeRule.runOnIdle { backDispatcher.onBackPressed() }

        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingPersonaAdvanced).assertIsSelected()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingContinue).performClick()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingModeProxy).assertIsSelected()
    }

    @Test
    fun `busy validation keeps back and cancel usable without leaving onboarding`() {
        var validationState by mutableStateOf<OnboardingValidationState>(
            OnboardingValidationState.RequestingNotifications,
        )
        var backCount = 0
        var cancelCount = 0
        var exitedOnboarding = false
        lateinit var backDispatcher: OnBackPressedDispatcher
        composeRule.setContent {
            backDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            BackHandler { exitedOnboarding = true }
            RipDpiTheme {
                OnboardingScreen(
                    uiState =
                        OnboardingUiState(
                            currentPage = OnboardingTestPageIndex,
                            validationState = validationState,
                        ),
                    actions = OnboardingScreenActions(onBack = { backCount++ }, onCancelValidation = { cancelCount++ }),
                )
            }
        }

        listOf(
            OnboardingValidationState.RequestingNotifications,
            OnboardingValidationState.RequestingVpnConsent,
            OnboardingValidationState.StartingMode(Mode.VPN),
            OnboardingValidationState.CheckingDns(Mode.VPN),
            OnboardingValidationState.RunningTrafficCheck(Mode.VPN),
        ).forEachIndexed { index, busyState ->
            composeRule.runOnIdle { validationState = busyState }
            composeRule.onNodeWithTag(RipDpiTestTags.OnboardingBack).performClick()
            composeRule.runOnIdle { backDispatcher.onBackPressed() }
            composeRule.onNodeWithTag(RipDpiTestTags.OnboardingCancelTest).performClick()
            assertEquals(2 * (index + 1), backCount)
            assertEquals(index + 1, cancelCount)
            assertFalse(exitedOnboarding)
        }
    }

    @Test
    fun `idle connection test exposes start cta and pending checklist`() {
        renderOnboarding(OnboardingUiState(currentPage = OnboardingTestPageIndex))

        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingValidateAction).assertExists()
        composeRule.onNodeWithText("Start test").assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingValidationStatus).assertExists()
        // No in-content finish/keep-running button in Idle.
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingFinishKeepRunning).assertCountEquals(0)
        // Skip is a secondary top-bar action ("Skip test"), which keeps the footer free of an empty slot.
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingSkipTest).assertExists()
        composeRule.onNodeWithText("Skip test").assertExists()
        // The "Skip test" action maps to finish-anyway but does not carry the content finish tag.
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingFinishAnyway).assertCountEquals(0)
    }

    @Test
    fun `failed validation renders retry finish without testing and suggested mode action`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                validationState =
                    OnboardingValidationState.Failed(
                        reason = "SOCKS listener failed",
                        suggestedMode = Mode.VPN,
                        failedStep = OnboardingValidationStep.Connectivity,
                    ),
            ),
        )

        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingValidateAction).assertExists()
        composeRule.onNodeWithText("Try again").assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingFinishAnyway).assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingSwitchSuggestedMode).assertExists()
        // A connectivity/mode failure is recovered by switching mode, not by changing DNS.
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingChangeDns).assertCountEquals(0)
    }

    @Test
    fun `vpn permission failure surfaces grant permission cta and proxy fallback`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                selectedMode = Mode.VPN,
                validationState =
                    OnboardingValidationState.Failed(
                        reason = "VPN permission denied",
                        recoveryKind = OnboardingValidationRecoveryKind.REQUEST_VPN_PERMISSION,
                        suggestedMode = Mode.Proxy,
                        failedStep = OnboardingValidationStep.Tunnel,
                    ),
            ),
        )

        // Primary recovery is granting permission, NOT switching modes.
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingValidateAction).assertExists()
        composeRule.onNodeWithText("Grant VPN permission").assertExists()
        // Proxy fallback + finish are grouped secondary actions.
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingSwitchSuggestedMode).assertExists()
        composeRule.onNodeWithText("Use Proxy mode instead").assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingFinishAnyway).assertExists()
        // The local-VPN clarification is shown in the error banner.
        composeRule.onAllNodesWithText("Try again").assertCountEquals(0)
    }

    @Test
    fun `dns step failure renders change dns action and suppresses mode switch`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                validationState =
                    OnboardingValidationState.Failed(
                        reason = "DNS resolution failed",
                        suggestedMode = null,
                        failedStep = OnboardingValidationStep.Dns,
                    ),
            ),
        )

        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingChangeDns).assertExists()
        composeRule.onNodeWithText("Change DNS").assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingFinishAnyway).assertExists()
        // Retry remains the footer CTA on the failed page.
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingValidateAction).assertExists()
        // A DNS failure never offers a mode switch.
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingSwitchSuggestedMode).assertCountEquals(0)
    }

    @Test
    fun `change dns action navigates back to dns selection`() {
        var changeDns = false
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                validationState =
                    OnboardingValidationState.Failed(
                        reason = "DNS resolution failed",
                        failedStep = OnboardingValidationStep.Dns,
                    ),
            ),
            onChangeDns = { changeDns = true },
        )

        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingChangeDns).performScrollTo().performClick()

        assertTrue(changeDns)
    }

    @Test
    fun `successful validation states the running route and its two exits`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                validationState =
                    OnboardingValidationState.Success(
                        mode = Mode.VPN,
                        dnsSummary = "Test DNS",
                        volumeTested = true,
                    ),
            ),
        )

        composeRule.onNodeWithText("Connected").assertExists()
        composeRule.onNodeWithText("Whole device · Test DNS").assertExists()
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingFinishKeepRunning).assertTextEquals("Done")
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingFinishDisconnected).assertTextEquals("Disconnect")
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingFinishAnyway).assertCountEquals(0)
        composeRule.onAllNodesWithText("Verify internet connectivity").assertCountEquals(0)
    }

    @Test
    fun `dns failure offers both change dns and the mode switch`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                validationState =
                    OnboardingValidationState.Failed(
                        reason = "DNS resolution failed",
                        suggestedMode = Mode.Proxy,
                        failedStep = OnboardingValidationStep.Dns,
                    ),
            ),
        )

        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingChangeDns).assertCountEquals(1)
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingSwitchSuggestedMode).assertCountEquals(1)
    }

    @Test
    fun `successful validation has no visible back and consumes system back`() {
        var navigatedBack = false
        lateinit var backDispatcher: OnBackPressedDispatcher
        composeRule.setContent {
            backDispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            RipDpiTheme {
                OnboardingScreen(
                    uiState =
                        OnboardingUiState(
                            currentPage = OnboardingTestPageIndex,
                            validationState =
                                OnboardingValidationState.Success(
                                    mode = Mode.VPN,
                                    dnsSummary = "Test DNS",
                                    volumeTested = true,
                                ),
                        ),
                    actions = OnboardingScreenActions(onBack = { navigatedBack = true }),
                )
            }
        }

        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingBack).assertCountEquals(0)
        composeRule.runOnIdle { backDispatcher.onBackPressed() }
        assertFalse(navigatedBack)
    }

    @Test
    fun `running connectivity check hides finish and validate actions`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                validationState = OnboardingValidationState.RunningTrafficCheck(Mode.Proxy),
            ),
        )

        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingValidationStatus).assertExists()
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingValidateAction).assertCountEquals(0)
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingFinishKeepRunning).assertCountEquals(0)
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingFinishAnyway).assertCountEquals(0)
    }

    @Test
    fun `checking dns busy state hides actions and blocks skip`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                selectedMode = Mode.VPN,
                validationState = OnboardingValidationState.CheckingDns(Mode.VPN),
            ),
        )

        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingCancelTest).assertTextEquals("Cancel")
        composeRule.onNodeWithContentDescription("Step 5 of 6").assertExists()
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingSkipTest).assertCountEquals(0)
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingValidateAction).assertCountEquals(0)
        composeRule.onNodeWithTag(RipDpiTestTags.OnboardingValidationStatus).assertExists()
    }

    @Test
    fun `starting mode busy state blocks skip and validate actions`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                selectedMode = Mode.VPN,
                validationState = OnboardingValidationState.StartingMode(Mode.VPN),
            ),
        )

        composeRule.onNodeWithContentDescription("Step 5 of 6").assertExists()
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingSkipTest).assertCountEquals(0)
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingValidateAction).assertCountEquals(0)
    }

    @Test
    fun `requesting vpn consent surfaces the local permission helper copy`() {
        renderOnboarding(
            OnboardingUiState(
                currentPage = OnboardingTestPageIndex,
                selectedMode = Mode.VPN,
                validationState = OnboardingValidationState.RequestingVpnConsent,
            ),
        )

        composeRule
            .onNodeWithText("Android will ask for permission to create a local VPN connection.")
            .assertExists()
        composeRule.onAllNodesWithTag(RipDpiTestTags.OnboardingSkipTest).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land")
    fun `landscape intro keeps both guarantee lists in view`() {
        renderOnboarding(OnboardingUiState(currentPage = 1))

        // The last item of each list must be on screen without scrolling.
        listOf("No cloud sync", "Local config").forEach { label ->
            composeRule.onNodeWithText(label).assertIsDisplayed()
        }
    }

    @Test
    fun `maximum font keeps footer reachable and option copy complete`() {
        var uiState by mutableStateOf(OnboardingUiState(currentPage = 0, selectedPersona = "advanced"))
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                RipDpiTheme {
                    Box(modifier = Modifier.requiredSize(width = 411.dp, height = 839.dp)) {
                        OnboardingScreen(
                            uiState = uiState,
                            actions = OnboardingScreenActions(),
                        )
                    }
                }
            }
        }

        OnboardingPages.indices.forEach { page ->
            composeRule.runOnIdle { uiState = uiState.copy(currentPage = page) }
            composeRule.waitForIdle()
            val rootBounds =
                composeRule
                    .onNodeWithTag(RipDpiTestTags.screen(Route.Onboarding))
                    .fetchSemanticsNode()
                    .boundsInRoot
            val footerTag =
                when (page) {
                    OnboardingTestPageIndex -> RipDpiTestTags.OnboardingValidateAction
                    OnboardingCompletionPageIndex -> RipDpiTestTags.OnboardingCompletionDone
                    else -> RipDpiTestTags.OnboardingContinue
                }
            val footerBounds = composeRule.onNodeWithTag(footerTag).fetchSemanticsNode().boundsInRoot
            assertTrue(footerBounds.top >= rootBounds.top)
            assertTrue(footerBounds.bottom <= rootBounds.bottom)
        }

        // Scrolling content stays clear of the indicators: the scope cards overflow the page at this font scale.
        composeRule.runOnIdle {
            uiState = uiState.copy(currentPage = onboardingPageIndex(SetupPageKind.ModeSelection))
        }
        composeRule.waitForIdle()
        val indicatorTop =
            composeRule
                .onNodeWithContentDescription("Step 4 of 9")
                .fetchSemanticsNode()
                .boundsInRoot
                .top
        val contentBottom =
            composeRule
                .onNodeWithTag(RipDpiTestTags.OnboardingModeProxy)
                .fetchSemanticsNode()
                .boundsInRoot
                .bottom
        assertTrue("content $contentBottom must end above the indicators $indicatorTop", contentBottom < indicatorTop)

        composeRule.runOnIdle { uiState = uiState.copy(currentPage = 1) }
        composeRule.waitForIdle()
        val introLayouts = mutableListOf<TextLayoutResult>()
        val introNode =
            composeRule
                .onNodeWithText("No cloud sync", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(introLayouts) }
                .fetchSemanticsNode()
        assertTrue(introNode.boundsInRoot.height + 1f >= introLayouts.single().size.height)
        val localHeader =
            composeRule
                .onNodeWithText("On your device", useUnmergedTree = true)
                .fetchSemanticsNode()
        assertTrue(localHeader.boundsInRoot.top >= introNode.boundsInRoot.bottom)

        composeRule.runOnIdle { uiState = uiState.copy(currentPage = OnboardingInfoPageCount) }
        composeRule.waitForIdle()
        listOf(
            "Everyday controls stay visible while expert details stay collapsed.",
            "Show all diagnostics, presets, and low-level settings.",
        ).forEach(::assertCompleteScrollableText)

        composeRule.runOnIdle { uiState = uiState.copy(currentPage = OnboardingInfoPageCount + 1) }
        composeRule.waitForIdle()
        listOf(
            "Routes all apps through an on-device VPN. Android asks for permission first.",
            "Runs a local proxy for apps or clients that support manual proxy configuration.",
        ).forEach(::assertCompleteScrollableText)
    }

    private fun assertCompleteScrollableText(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule
            .onNodeWithText(text, useUnmergedTree = true)
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layouts) }
        val layout = layouts.single()
        assertTrue((0 until layout.lineCount).none(layout::isLineEllipsized))
    }

    private fun renderOnboarding(
        uiState: OnboardingUiState,
        onFinish: () -> Unit = {},
        onChangeDns: () -> Unit = {},
    ) {
        composeRule.setContent {
            RipDpiTheme {
                OnboardingScreen(
                    uiState = uiState,
                    actions =
                        OnboardingScreenActions(
                            onFinish = onFinish,
                            onChangeDns = onChangeDns,
                        ),
                )
            }
        }
    }
}
