package com.poyka.ripdpi.ui.screens.onboarding

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.permissions.PermissionResult
import com.poyka.ripdpi.platform.permissions.RuntimePermissionDecision
import com.poyka.ripdpi.proxyimport.link.ImportPayload
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.buttons.RipDpiIconButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiTextAction
import com.poyka.ripdpi.ui.components.foundation.LifecycleEventEffect
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiHapticPerformer
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiIntroScaffoldMetrics
import com.poyka.ripdpi.ui.components.indicators.RipDpiPageIndicators
import com.poyka.ripdpi.ui.feature.connection.OnboardingPersona
import com.poyka.ripdpi.ui.feature.imports.ClipboardImportErrorBanner
import com.poyka.ripdpi.ui.feature.imports.ClipboardImportNavigation
import com.poyka.ripdpi.ui.feature.imports.ClipboardImportViewModel
import com.poyka.ripdpi.ui.feature.imports.ServerAddActions
import com.poyka.ripdpi.ui.feature.onboarding.LocalOnboardingPages
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingCompletionPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingEffect
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingPage
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingTestPageIndex
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingUiState
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationState
import com.poyka.ripdpi.ui.feature.onboarding.SetupPageKind
import com.poyka.ripdpi.ui.feature.onboarding.isBusy
import com.poyka.ripdpi.ui.feature.onboarding.onboardingPages
import com.poyka.ripdpi.ui.feature.onboarding.steps
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiAutomationTreeRoot
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground
import kotlinx.coroutines.flow.Flow
import kotlin.math.abs

internal const val AccessibilityOnboardingFontScale = 1.5f

// Below this window height (a phone in landscape) the step badge moves into the top bar.
private val OnboardingCompactHeight = 480.dp

// Below this height the pinned element is the step badge, not the scene stage.
private val OnboardingSceneMinHeight = 600.dp

// Share of the page width that a page gives up while it scrolls, so its content moves less than the finger.
private const val OnboardingPageParallax = 0.4f

// Blur of a page that is one full step away. A page at rest has no blur and no layer effect.
private val OnboardingPageBlur = 8.dp

@Composable
fun OnboardingRoute(
    onComplete: () -> Unit,
    onOpenAdvancedDns: () -> Unit,
    onOpenRoute: (Route) -> Unit,
    onImport: (ImportPayload) -> Unit,
    savedServers: Int,
    modifier: Modifier = Modifier,
    viewModel: OnboardingViewModel = hiltViewModel(),
    clipboardImportViewModel: ClipboardImportViewModel = hiltViewModel(),
) {
    OnboardingClipboardImport(clipboardImportViewModel, onImport)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notificationsPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            context.findActivity()?.let { activity ->
                RuntimePermissionDecision.fromActivityResult(activity, Manifest.permission.POST_NOTIFICATIONS, grants)
            }
            viewModel.onNotificationPermissionResult()
        }
    val vpnConsentLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            viewModel.onVpnPermissionResult(
                result =
                    if (VpnService.prepare(context) == null) {
                        PermissionResult.Granted
                    } else {
                        PermissionResult.Denied
                    },
            )
        }

    OnboardingEffectsHandler(
        effects = viewModel.effects,
        onComplete = onComplete,
        onRequestNotificationsPermission = {
            val activity = context.findActivity()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && activity != null) {
                val permission = Manifest.permission.POST_NOTIFICATIONS
                RuntimePermissionDecision.recordRequest(activity, permission)
                runCatching { notificationsPermissionLauncher.launch(arrayOf(permission)) }
                    .onFailure { viewModel.onNotificationPermissionResult() }
            } else {
                viewModel.onNotificationPermissionResult()
            }
        },
        onRequestVpnConsent = { intent ->
            runCatching { vpnConsentLauncher.launch(intent) }
                .onFailure { viewModel.onVpnPermissionResult(PermissionResult.Denied) }
        },
        onOpenSystemSettings = { intent ->
            // A device without that settings screen leaves the user on the step, which stays complete without it.
            runCatching { context.startActivity(intent) }
        },
    )

    OnboardingScreen(
        uiState = uiState.copy(savedServers = savedServers),
        modifier = modifier,
        actions =
            OnboardingScreenActions(
                onPageChanged = remember(viewModel) { viewModel::setCurrentPage },
                onBack = remember(viewModel) { viewModel::previousPage },
                onShowCompletion = remember(viewModel) { { viewModel.setCurrentPage(OnboardingCompletionPageIndex) } },
                onDnsSelected = remember(viewModel) { viewModel::selectDnsProvider },
                onOpenBatterySettings = remember(viewModel) { { viewModel.openSystemSettings(vpn = false) } },
                onOpenVpnSettings = remember(viewModel) { { viewModel.openSystemSettings(vpn = true) } },
                onFinish = remember(viewModel) { viewModel::finish },
                onFinishDisconnected = remember(viewModel) { viewModel::finishDisconnected },
                onContinue = remember(viewModel) { viewModel::nextPage },
                onModeSelected = remember(viewModel) { viewModel::selectMode },
                onPersonaSelected = remember(viewModel) { viewModel::selectPersona },
                onRunValidation = remember(viewModel) { viewModel::runValidation },
                onCancelValidation = remember(viewModel) { viewModel::cancelValidation },
                onFinishKeepRunning = remember(viewModel) { viewModel::finishKeepingRunning },
                onAcceptSuggestedMode = remember(viewModel) { viewModel::acceptSuggestedMode },
                onChangeDns = onOpenAdvancedDns,
                onPasteServerLink =
                    remember(
                        clipboardImportViewModel,
                    ) { clipboardImportViewModel::onImportFromClipboard },
                onScanServer = { onOpenRoute(Route.QrScanner) },
                onOpenRoute = onOpenRoute,
            ),
    )
}

@Composable
private fun OnboardingClipboardImport(
    clipboardImportViewModel: ClipboardImportViewModel,
    onImport: (ImportPayload) -> Unit,
) {
    val clipboardImportState by clipboardImportViewModel.uiState.collectAsStateWithLifecycle()
    ClipboardImportNavigation(clipboardImportViewModel, onImport)
    ClipboardImportErrorBanner(
        unknownContentScheme = clipboardImportState.unknownContentScheme,
        clipboardEmpty = clipboardImportState.clipboardEmpty,
        onDismiss = clipboardImportViewModel::dismissError,
        onLinkEntered = clipboardImportViewModel::onLinkEntered,
    )
}

@Composable
internal fun OnboardingEffectsHandler(
    effects: Flow<OnboardingEffect>,
    onComplete: () -> Unit,
    onRequestNotificationsPermission: () -> Unit,
    onRequestVpnConsent: (Intent) -> Unit,
    onOpenSystemSettings: (Intent) -> Unit = {},
) {
    LifecycleEventEffect(effects) { effect ->
        when (effect) {
            OnboardingEffect.OnboardingComplete -> onComplete()
            OnboardingEffect.RequestNotificationsPermission -> onRequestNotificationsPermission()
            is OnboardingEffect.RequestVpnConsent -> onRequestVpnConsent(effect.intent)
            is OnboardingEffect.OpenSystemSettings -> onOpenSystemSettings(effect.intent)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

internal data class OnboardingScreenActions(
    val onPageChanged: (Int) -> Unit = {},
    val onBack: () -> Unit = {},
    val onShowCompletion: () -> Unit = {},
    val onDnsSelected: (String) -> Unit = {},
    val onOpenBatterySettings: () -> Unit = {},
    val onOpenVpnSettings: () -> Unit = {},
    val onFinish: () -> Unit = {},
    val onFinishDisconnected: () -> Unit = {},
    val onContinue: () -> Unit = {},
    val onModeSelected: (Mode) -> Unit = {},
    val onPersonaSelected: (String) -> Unit = {},
    val onRunValidation: () -> Unit = {},
    val onCancelValidation: () -> Unit = {},
    val onFinishKeepRunning: () -> Unit = {},
    val onAcceptSuggestedMode: () -> Unit = {},
    val onChangeDns: () -> Unit = {},
    val onPasteServerLink: () -> Unit = {},
    val onScanServer: () -> Unit = {},
    val onOpenRoute: (Route) -> Unit = {},
)

@Composable
internal fun OnboardingScreen(
    uiState: OnboardingUiState,
    actions: OnboardingScreenActions,
    modifier: Modifier = Modifier,
) {
    val steps = uiState.steps
    val pages =
        remember(steps, uiState.presetApplied, uiState.selectedMode) {
            steps.map(onboardingPages(uiState.presetApplied, uiState.selectedMode)::get)
        }
    CompositionLocalProvider(LocalOnboardingPages provides pages) {
        OnboardingScreenContent(uiState, actions, modifier)
    }
}

@Composable
private fun OnboardingScreenContent(
    uiState: OnboardingUiState,
    actions: OnboardingScreenActions,
    modifier: Modifier = Modifier,
) {
    val layout = RipDpiThemeTokens.layout
    val steps = uiState.steps
    val pagerState = rememberOnboardingPagerState(uiState.currentPage, steps, actions.onPageChanged)
    val scrub = RipDpiThemeTokens.motion.animationsEnabled
    val pagePosition = rememberOnboardingPagePosition(pagerState, scrub)

    val settledPosition = pagerState.settledPage.coerceIn(0, steps.lastIndex)
    val settledPage = steps[settledPosition]
    val currentPage = LocalOnboardingPages.current[settledPosition]
    val isTestPage = settledPage == OnboardingTestPageIndex
    val isCompletionPage = settledPage == OnboardingCompletionPageIndex
    val validationState = uiState.validationState
    val validationBusy = validationState.isBusy
    val validationSucceeded = validationState is OnboardingValidationState.Success
    // The intro offers Skip; inner steps provide an explicit path to the previous selection.
    val skipVisible = settledPage == 0
    val skipTestVisible = isTestPage && validationState is OnboardingValidationState.Idle
    val signal = onboardingSignalAt(settledPage, uiState)
    OnboardingResultHaptic(validationState)

    BackHandler(enabled = settledPage > 0) {
        // During the test Back cancels it. Over the running tunnel of a passed test the screen stays in place.
        if (!validationSucceeded) {
            actions.onBack()
        }
    }

    BoxWithConstraints(
        modifier =
            modifier
                .ripDpiAutomationTreeRoot()
                .ripDpiTestTag(RipDpiTestTags.screen(Route.Onboarding))
                .fillMaxSize()
                .ripDpiScreenBackground(),
    ) {
        // A short and narrow window (split screen) keeps the plain top bar: its action needs the width.
        val compactHeight = maxHeight < OnboardingCompactHeight && maxWidth > maxHeight
        // The scene stage needs a tall window. A short one keeps the badge, so the content keeps its height.
        val scenes = maxHeight >= OnboardingSceneMinHeight
        Column(
            modifier =
                Modifier
                    .widthIn(max = layout.formMaxWidth)
                    .fillMaxSize()
                    .align(Alignment.TopCenter)
                    .displayCutoutPadding()
                    .padding(horizontal = layout.horizontalPadding),
        ) {
            // 1) TOP BAR — status inset; inner-step Back and the step's optional text action.
            OnboardingTopBar(
                skipVisible = skipVisible,
                skipTestVisible = skipTestVisible,
                finishDisconnectedVisible = validationSucceeded,
                // Skip setup and Skip test show the completion step, which completes onboarding.
                onFinish = actions.onShowCompletion,
                onFinishDisconnected = actions.onFinishDisconnected,
                onBack = actions.onBack,
                badgePosition = pagePosition.takeIf { compactHeight },
                signal = signal,
            )

            // 2) STEP BADGE — pinned: it stays in place while the pages change under it.
            if (!compactHeight) {
                OnboardingPinnedBadge(pagePosition, signal, settledPage, uiState.takeIf { scenes })
            }

            // 3) CONTENT — weighted; each page renders its own title at the top
            OnboardingPagerContent(
                pagerState = pagerState,
                validationBusy = validationBusy,
                uiState = uiState,
                actions = actions,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            // 4) BOTTOM BAR — nav inset, page indicator + full-width primary CTA
            OnboardingBottomBar(
                settledPage = settledPosition,
                // Flips halfway through a drag, so the highlight moves with the widths.
                indicatorPage = { if (scrub) pagerState.currentPage else settledPosition },
                pagePosition = pagePosition,
                pageCount = steps.size,
                isTestPage = isTestPage,
                isCompletionPage = isCompletionPage,
                continueLabelRes = currentPage.buttonLabelRes,
                validationState = validationState,
                onContinue = actions.onContinue,
                onRunValidation = actions.onRunValidation,
                onCancelValidation = actions.onCancelValidation,
                onFinishKeepRunning = actions.onFinishKeepRunning,
                onFinish = actions.onFinish,
            )
        }
    }
}

/** The completion step keeps the live line of a passed test. A failed test breaks the line on the test step only. */
private fun onboardingSignalAt(
    step: Int,
    uiState: OnboardingUiState,
): OnboardingSignal =
    onboardingSignal(
        validationState = uiState.validationState,
        onTestStep = onboardingLineStatesTest(step, OnboardingTestPageIndex, uiState.validationState),
        persona = OnboardingPersona.fromId(uiState.selectedPersona),
        scope = uiState.selectedMode,
    )

/**
 * The fractional pager position for the badge and the indicators. It is read in the layout and draw phases
 * only, so a drag between steps does not recompose the screen. Without animations it changes only when a step
 * settles.
 */
@Composable
private fun rememberOnboardingPagePosition(
    pagerState: PagerState,
    scrub: Boolean,
): () -> Float =
    remember(pagerState, scrub) {
        {
            if (scrub) {
                pagerState.currentPage + pagerState.currentPageOffsetFraction
            } else {
                pagerState.settledPage.toFloat()
            }
        }
    }

/**
 * The pinned element above the pages. It is the scene stage, which does not scroll. At large font scales the
 * content needs the height, so the small step badge on the signal line takes its place.
 */
@Composable
private fun OnboardingPinnedBadge(
    pagePosition: () -> Float,
    signal: OnboardingSignal,
    step: Int,
    uiState: OnboardingUiState?,
    modifier: Modifier = Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    val largeFont = LocalDensity.current.fontScale >= AccessibilityOnboardingFontScale
    if (!largeFont && uiState != null) {
        val statesTest = onboardingLineStatesTest(step, OnboardingTestPageIndex, uiState.validationState)
        val dns = onboardingDnsName(uiState.selectedDnsProviderId)
        OnboardingSceneStage(
            state =
                onboardingSceneState(uiState, dns, statesTest)
                    .copy(ending = step == OnboardingCompletionPageIndex),
            steps = uiState.steps,
            presetApplied = uiState.presetApplied,
            pagePosition = pagePosition,
            sealed = step == OnboardingCompletionPageIndex,
            modifier = modifier,
        )
        return
    }
    Box(
        modifier = modifier.fillMaxWidth().padding(bottom = spacing.md + spacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        OnboardingSignalLine(signal = signal, pagePosition = pagePosition)
        OnboardingStepBadge(
            pagePosition = pagePosition,
            size = if (largeFont) OnboardingStepBadgeCompactSize else OnboardingStepBadgeSize,
        )
    }
}

/** The pager follows the step in the state, and reports a swipe. A change of [steps] jumps: the step is the same. */
@Composable
private fun rememberOnboardingPagerState(
    currentPage: Int,
    steps: List<Int>,
    onPageChanged: (Int) -> Unit,
): PagerState {
    val position = steps.indexOfLast { it <= currentPage }.coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = position, pageCount = { steps.size })

    LaunchedEffect(steps) {
        if (position != pagerState.settledPage) {
            pagerState.scrollToPage(position)
        }
    }
    LaunchedEffect(currentPage) {
        if (position != pagerState.settledPage) {
            pagerState.animateScrollToPage(position)
        }
    }

    val performHaptic = rememberRipDpiHapticPerformer()
    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != position) {
            // Only a swipe settles on a step that the state does not hold yet. A button gives its own haptic.
            performHaptic(RipDpiHapticFeedback.Selection)
            steps.getOrNull(pagerState.settledPage)?.let(onPageChanged)
        }
    }
    return pagerState
}

/** The weighted, swipeable content region: one page per [LocalOnboardingPages] entry. */
@Composable
private fun OnboardingPagerContent(
    pagerState: PagerState,
    validationBusy: Boolean,
    uiState: OnboardingUiState,
    actions: OnboardingScreenActions,
    modifier: Modifier = Modifier,
) {
    val pages = LocalOnboardingPages.current
    val motion = RipDpiThemeTokens.motion
    val scrubPages = motion.animationsEnabled
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    // RenderEffect needs API 31. Below it a leaving page fades and moves, with no blur.
    val blurPages = scrubPages && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val pageBlur = with(LocalDensity.current) { OnboardingPageBlur.toPx() }
    // The first launch plays the entrance once; a rotation or a restored process does not repeat it.
    var entrancePlayed by rememberSaveable { mutableStateOf(false) }
    val entrance = remember { Animatable(if (entrancePlayed || !motion.animationsEnabled) 1f else 0f) }
    val entranceRise = with(LocalDensity.current) { RipDpiThemeTokens.spacing.lg.toPx() }
    LaunchedEffect(entrance) {
        if (entrance.value < 1f) entrance.animateTo(1f, motion.emphasizedTween())
        entrancePlayed = true
    }

    Box(
        modifier =
            modifier.graphicsLayer {
                alpha = entrance.value
                translationY = (1f - entrance.value) * entranceRise
            },
    ) {
        HorizontalPager(
            state = pagerState,
            // The completion step is left with Back, which returns to the step that the user came from.
            userScrollEnabled =
                !validationBusy &&
                    uiState.validationState !is OnboardingValidationState.Success &&
                    pagerState.settledPage != pages.lastIndex,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            // A page fades and blurs with its distance from the pager position and moves less than the finger, so
            // the old and the new step cross over in place. Without animations the pager moves the pages unchanged.
            val pageModifier =
                if (scrubPages) {
                    Modifier.fillMaxSize().graphicsLayer {
                        val offset = page - (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                        val distance = abs(offset).coerceIn(0f, 1f)
                        val blur = distance * pageBlur
                        alpha = 1f - distance
                        // The platform rejects a blur with no radius, so a page near rest has no effect at all.
                        renderEffect = if (blurPages && blur >= 1f) BlurEffect(blur, blur, TileMode.Decal) else null
                        translationX = -offset * size.width * OnboardingPageParallax * direction
                    }
                } else {
                    Modifier.fillMaxSize()
                }
            when (val pageModel = pages[page]) {
                is OnboardingPage.Informational -> {
                    OnboardingInfoPageScene(
                        pageModel = pageModel,
                        modifier = pageModifier,
                    )
                }

                is OnboardingPage.Setup -> {
                    OnboardingSetupPageScene(
                        pageModel = pageModel,
                        uiState = uiState,
                        actions = actions,
                        modifier = pageModifier,
                    )
                }
            }
        }
    }
}

/**
 * Status-inset top bar: Back on later steps and the step's optional text action at the end. In a short window
 * it also holds the step badge on the signal line, centered between two equal sides; [badgePosition] is then the
 * pager position.
 */
@Composable
private fun OnboardingTopBar(
    skipVisible: Boolean,
    skipTestVisible: Boolean,
    finishDisconnectedVisible: Boolean,
    onFinish: () -> Unit,
    onFinishDisconnected: () -> Unit,
    onBack: () -> Unit,
    signal: OnboardingSignal,
    modifier: Modifier = Modifier,
    badgePosition: (() -> Float)? = null,
) {
    val introLayout = rememberRipDpiIntroScaffoldMetrics()
    // After a successful test the tunnel runs: going back would leave it up under a mode choice.
    val backVisible = !skipVisible && !finishDisconnectedVisible
    val back = @Composable {
        if (backVisible) {
            RipDpiIconButton(
                icon = RipDpiIcons.Back,
                contentDescription = stringResource(R.string.navigation_back),
                onClick = onBack,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.OnboardingBack),
            )
        }
    }
    val action = @Composable { actionModifier: Modifier ->
        when {
            skipVisible -> {
                OnboardingTopBarAction(
                    R.string.onboarding_skip_setup,
                    onFinish,
                    RipDpiTestTags.OnboardingSkip,
                    actionModifier,
                )
            }

            skipTestVisible -> {
                OnboardingTopBarAction(
                    R.string.onboarding_skip_test,
                    onFinish,
                    RipDpiTestTags.OnboardingSkipTest,
                    actionModifier,
                )
            }

            finishDisconnectedVisible -> {
                OnboardingTopBarAction(
                    R.string.vpn_confirm_disconnect_disconnect,
                    onFinishDisconnected,
                    RipDpiTestTags.OnboardingFinishDisconnected,
                    actionModifier,
                )
            }
        }
    }
    val rowModifier =
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(introLayout.topActionRowHeight)
    if (badgePosition == null) {
        Row(
            modifier = rowModifier,
            horizontalArrangement = if (backVisible) Arrangement.SpaceBetween else Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            back()
            action(Modifier.weight(1f, fill = false))
        }
    } else {
        OnboardingTopBarBadgeRow(badgePosition, signal, back, { action(Modifier) }, rowModifier)
    }
}

/**
 * The top bar of a short window: the badge on the signal line, between Back and the text action. The line is
 * drawn only in the space that the two controls leave, so it does not cross a control or its label.
 */
@Composable
private fun OnboardingTopBarBadgeRow(
    pagePosition: () -> Float,
    signal: OnboardingSignal,
    back: @Composable () -> Unit,
    action: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gap = with(LocalDensity.current) { RipDpiThemeTokens.spacing.sm.roundToPx() }
    var backWidth by remember { mutableIntStateOf(0) }
    var actionWidth by remember { mutableIntStateOf(0) }
    Box(modifier = modifier) {
        OnboardingSignalLine(
            signal = signal,
            pagePosition = pagePosition,
            modifier = Modifier.matchParentSize(),
            startInset = backWidth + gap,
            endInset = actionWidth + gap,
        )
        Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Box(modifier = Modifier.onSizeChanged { backWidth = it.width }) { back() }
            }
            OnboardingStepBadge(
                pagePosition = pagePosition,
                size = OnboardingStepBadgeCompactSize,
            )
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Box(modifier = Modifier.onSizeChanged { actionWidth = it.width }) { action() }
            }
        }
    }
}

@Composable
private fun OnboardingTopBarAction(
    @StringRes textRes: Int,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    RipDpiTextAction(
        text = stringResource(textRes),
        onClick = onClick,
        modifier = modifier.ripDpiTestTag(testTag),
        textStyle = RipDpiThemeTokens.type.introAction,
        color = RipDpiThemeTokens.colors.mutedForeground,
        minHeight = rememberRipDpiIntroScaffoldMetrics().topActionRowHeight,
    )
}

/** Nav-inset bottom bar: page indicator + full-width primary CTA. */
@Composable
private fun OnboardingBottomBar(
    settledPage: Int,
    indicatorPage: () -> Int,
    pagePosition: () -> Float,
    pageCount: Int,
    isTestPage: Boolean,
    isCompletionPage: Boolean,
    continueLabelRes: Int,
    validationState: OnboardingValidationState,
    onContinue: () -> Unit,
    onRunValidation: () -> Unit,
    onCancelValidation: () -> Unit,
    onFinishKeepRunning: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val introLayout = rememberRipDpiIntroScaffoldMetrics()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                // The top gap keeps scrolling page content clear of the indicators.
                .padding(top = introLayout.footerProgressGap, bottom = introLayout.footerBottomPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Hidden, not removed, so the CTA stays in place when the test succeeds.
        val finished = validationState is OnboardingValidationState.Success
        Box(modifier = if (finished) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier) {
            RipDpiPageIndicators(
                currentPage = indicatorPage(),
                pagePosition = pagePosition,
                pageCount = pageCount,
                accessibilityLabel =
                    stringResource(
                        R.string.onboarding_step_progress,
                        settledPage + 1,
                        pageCount,
                    ),
            )
        }
        Spacer(modifier = Modifier.height(introLayout.footerProgressGap))
        OnboardingFooterCta(
            isTestPage = isTestPage,
            isCompletionPage = isCompletionPage,
            continueLabelRes = continueLabelRes,
            validationState = validationState,
            onContinue = onContinue,
            onRunValidation = onRunValidation,
            onCancelValidation = onCancelValidation,
            onFinishKeepRunning = onFinishKeepRunning,
            onFinish = onFinish,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = introLayout.footerButtonMinHeight),
        )
    }
}

/**
 * State-driven footer primary CTA. Identical full-width pattern across all pages.
 * On the ConnectionTest page it is driven by [validationState] (Start test / Cancel / Done / Retry).
 * On the completion page it completes onboarding: it keeps a passed test running, and otherwise stops the test
 * runtime. On every other page it is the page's Continue action.
 */
@Composable
private fun OnboardingFooterCta(
    isTestPage: Boolean,
    isCompletionPage: Boolean,
    continueLabelRes: Int,
    validationState: OnboardingValidationState,
    onContinue: () -> Unit,
    onRunValidation: () -> Unit,
    onCancelValidation: () -> Unit,
    onFinishKeepRunning: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isCompletionPage && validationState !is OnboardingValidationState.Success) {
        RipDpiButton(
            text = stringResource(continueLabelRes),
            onClick = onFinish,
            modifier = modifier.ripDpiTestTag(RipDpiTestTags.OnboardingCompletionDone),
        )
        return
    }
    // The completion page after a passed test shows the same Done as the test page, so it stays in place.
    if (!isTestPage && !isCompletionPage) {
        RipDpiButton(
            text = stringResource(continueLabelRes),
            onClick = onContinue,
            trailingIcon = RipDpiIcons.ChevronRight,
            modifier = modifier.ripDpiTestTag(RipDpiTestTags.OnboardingContinue),
        )
        return
    }

    when (validationState) {
        is OnboardingValidationState.Success -> {
            RipDpiButton(
                text = stringResource(R.string.app_picker_done),
                onClick = onFinishKeepRunning,
                modifier = modifier.ripDpiTestTag(RipDpiTestTags.OnboardingFinishKeepRunning),
            )
        }

        is OnboardingValidationState.Failed -> {
            // A permission failure names the permission to grant; the action asks for it again.
            val grantLabelRes = validationState.recoveryKind.grantActionLabelRes()
            RipDpiButton(
                text = stringResource(grantLabelRes ?: R.string.onboarding_test_retry),
                onClick = onRunValidation,
                leadingIcon = if (grantLabelRes != null) RipDpiIcons.Lock else null,
                modifier = modifier.ripDpiTestTag(RipDpiTestTags.OnboardingValidateAction),
            )
        }

        OnboardingValidationState.RequestingNotifications,
        OnboardingValidationState.RequestingVpnConsent,
        is OnboardingValidationState.StartingMode,
        is OnboardingValidationState.CheckingDns,
        is OnboardingValidationState.RunningTrafficCheck,
        -> {
            RipDpiButton(
                text = stringResource(R.string.config_cancel),
                onClick = onCancelValidation,
                variant = RipDpiButtonVariant.Outline,
                modifier = modifier.ripDpiTestTag(RipDpiTestTags.OnboardingCancelTest),
            )
        }

        OnboardingValidationState.Idle -> {
            RipDpiButton(
                text = stringResource(R.string.onboarding_test_start),
                onClick = onRunValidation,
                modifier = modifier.ripDpiTestTag(RipDpiTestTags.OnboardingValidateAction),
            )
        }
    }
}

@StringRes
private fun OnboardingValidationRecoveryKind.grantActionLabelRes(): Int? =
    when (this) {
        OnboardingValidationRecoveryKind.REQUEST_VPN_PERMISSION -> R.string.onboarding_test_grant_permission

        OnboardingValidationRecoveryKind.REQUEST_NOTIFICATIONS -> R.string.permissions_notifications_title

        OnboardingValidationRecoveryKind.RETRY,
        OnboardingValidationRecoveryKind.SWITCH_MODE,
        -> null
    }

/**
 * One coherent setup step: a header (title + optional subtitle) followed by the step content, laid
 * out as a single top-anchored scrollable group, so the title sits at the same height on every page
 * and overflow still scrolls at large font scales.
 */
@Composable
private fun OnboardingSetupPageScene(
    pageModel: OnboardingPage.Setup,
    uiState: OnboardingUiState,
    actions: OnboardingScreenActions,
    modifier: Modifier = Modifier,
) {
    val introLayout = rememberRipDpiIntroScaffoldMetrics()
    val useAccessibilityLayout = LocalDensity.current.fontScale >= AccessibilityOnboardingFontScale
    val headerToContentGap = introLayout.setupHeaderToContentGap
    val spacing = RipDpiThemeTokens.spacing

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = introLayout.bodyHorizontalPadding),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = if (useAccessibilityLayout) spacing.md else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(headerToContentGap),
        ) {
            val onTest = pageModel.kind == SetupPageKind.ConnectionTest
            // The tunnel of a passed test runs on the test step and on the completion step after it.
            val succeeded =
                (onTest || pageModel.kind == SetupPageKind.Completion) &&
                    uiState.validationState is OnboardingValidationState.Success
            OnboardingPageHeader(
                titleRes = if (succeeded) R.string.vpn_connected else pageModel.titleRes,
                subtitleRes =
                    pageModel.descriptionRes.takeIf {
                        !onTest || uiState.validationState == OnboardingValidationState.Idle
                    },
            )

            OnboardingSetupPageContent(pageModel.kind, uiState, actions)
        }
    }
}

@Composable
private fun OnboardingSetupPageContent(
    kind: SetupPageKind,
    uiState: OnboardingUiState,
    actions: OnboardingScreenActions,
) {
    when (kind) {
        SetupPageKind.Welcome -> {
            OnboardingLanguageAction()
        }

        SetupPageKind.DnsSelection -> {
            OnboardingDnsSelectionContent(
                selectedDnsProviderId = uiState.selectedDnsProviderId,
                onDnsSelected = actions.onDnsSelected,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SetupPageKind.BackgroundGuidance -> {
            OnboardingBackgroundGuidanceContent(
                mode = uiState.selectedMode,
                onOpenBatterySettings = actions.onOpenBatterySettings,
                onOpenVpnSettings = actions.onOpenVpnSettings,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SetupPageKind.Completion -> {
            OnboardingCompletionContent(uiState = uiState, modifier = Modifier.fillMaxWidth())
        }

        SetupPageKind.PersonaSelection -> {
            OnboardingPersonaSelectionContent(
                selectedPersona = uiState.selectedPersona,
                onPersonaSelected = actions.onPersonaSelected,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SetupPageKind.ModeSelection -> {
            OnboardingModeSelectionContent(
                selectedMode = uiState.selectedMode,
                onModeSelected = actions.onModeSelected,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SetupPageKind.OwnServer -> {
            ServerAddActions(actions.onPasteServerLink, actions.onScanServer, actions.onOpenRoute)
        }

        SetupPageKind.ConnectionTest -> {
            OnboardingModeValidationContent(
                uiState = uiState,
                onAcceptSuggestedMode = actions.onAcceptSuggestedMode,
                onChangeDns = actions.onChangeDns,
                // Finish without testing shows the completion step, which completes onboarding.
                onFinish = actions.onShowCompletion,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Header shared by every onboarding page: title and optional subtitle. The step icon is the pinned badge. */
@Composable
internal fun OnboardingPageHeader(
    titleRes: Int,
    subtitleRes: Int?,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val spacing = RipDpiThemeTokens.spacing
    val introLayout = rememberRipDpiIntroScaffoldMetrics()
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = stringResource(titleRes),
            style = type.introTitle,
            color = colors.foreground,
            textAlign = TextAlign.Center,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = introLayout.titleHorizontalPadding),
        )
        subtitleRes?.let { res ->
            Text(
                text = stringResource(res),
                style = type.introBody,
                color = colors.mutedForeground,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = introLayout.bodyHorizontalPadding),
            )
        }
    }
}
