package com.poyka.ripdpi.ui.screens.detection.check

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.core.detection.DetectionCheckResult
import com.poyka.ripdpi.core.detection.DetectionHistoryEntry
import com.poyka.ripdpi.core.detection.DetectionPermissionPlanner
import com.poyka.ripdpi.core.detection.MethodologyVersion
import com.poyka.ripdpi.core.detection.Verdict
import com.poyka.ripdpi.core.detection.community.CommunityStats
import com.poyka.ripdpi.core.detection.presentation.DetectionColorVisionMode
import com.poyka.ripdpi.core.detection.verdict.Recommendation
import com.poyka.ripdpi.core.detection.verdict.RecommendationDestination
import com.poyka.ripdpi.platform.LocalAppClock
import com.poyka.ripdpi.platform.userMessageRes
import com.poyka.ripdpi.platform.withoutBidiIsolates
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.buttons.RipDpiIconButton
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiEmptyState
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.foundation.LifecycleEventEffect
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiHapticPerformer
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentWidth
import com.poyka.ripdpi.ui.components.scaffold.RipDpiScreenScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.detection.DetectionCategoryCards
import com.poyka.ripdpi.ui.screens.detection.DetectionRecommendations
import com.poyka.ripdpi.ui.screens.detection.StageProgressCard
import com.poyka.ripdpi.ui.screens.detection.VerdictNarrativeCard
import com.poyka.ripdpi.ui.screens.detection.VerdictScoreCard
import com.poyka.ripdpi.ui.screens.diagnostics.state.actions.launchDiagnosticsExport
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import java.time.Instant

private const val ProtanopiaUnlockTapCount = 10

@Composable
internal fun DetectionCheckRoute(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenRecommendation: (RecommendationDestination) -> Unit = {},
    viewModel: DetectionCheckViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val performHaptic = rememberRipDpiHapticPerformer()
    LifecycleEventEffect(viewModel.effects) { effect ->
        val feedback =
            when (effect) {
                DetectionCheckEffect.CheckFailed -> {
                    RipDpiHapticFeedback.Error
                }

                is DetectionCheckEffect.CheckCompleted -> {
                    when (effect.verdict) {
                        Verdict.NOT_DETECTED -> RipDpiHapticFeedback.Success
                        Verdict.NEEDS_REVIEW -> RipDpiHapticFeedback.Acknowledge
                        Verdict.DETECTED -> RipDpiHapticFeedback.Error
                    }
                }
            }
        performHaptic(feedback)
    }
    DetectionPermissionHandler(viewModel) { onRequestPermissions ->
        DetectionCheckScreen(
            uiState = uiState,
            onStart = remember(viewModel) { viewModel::startCheck },
            onStop = remember(viewModel) { viewModel::stopCheck },
            onBack = onBack,
            onOpenSettings = onOpenSettings,
            onOpenRecommendation = onOpenRecommendation,
            onDismissOnboarding = remember(viewModel) { viewModel::dismissOnboarding },
            onSkipOnboarding = remember(viewModel) { viewModel::skipOnboarding },
            onAcceptOnboarding = remember(viewModel) { viewModel::acceptOnboarding },
            onUnlockProtanopiaVariant = remember(viewModel) { viewModel.unlockProtanopiaVariant },
            onReloadCommunityStats = remember(viewModel) { viewModel::reloadCommunityStats },
            onRequestPermissions = onRequestPermissions,
        )
    }
}

@Composable
private fun DetectionPermissionHandler(
    viewModel: DetectionCheckViewModel,
    content: @Composable (onRequestPermissions: (DetectionPermissionPlanner.Action) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val shouldShowRationale = { permission: String ->
        activity?.shouldShowRequestPermissionRationale(permission) == true
    }
    LifecycleResumeEffect(viewModel, activity) {
        viewModel.refreshPermissionState(shouldShowRationale)
        onPauseOrDispose {}
    }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            viewModel.onPermissionsResult(grants, shouldShowRationale)
        }
    val settingsLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            viewModel.onPermissionsResult(emptyMap(), shouldShowRationale)
        }

    content { requestedAction ->
        val state = viewModel.refreshPermissionState(shouldShowRationale)
        val action =
            when {
                requestedAction == DetectionPermissionPlanner.Action.OPEN_SETTINGS -> {
                    requestedAction.takeIf { state.canOpenPermissionSettings } ?: DetectionPermissionPlanner.Action.NONE
                }

                state.permissionAction == DetectionPermissionPlanner.Action.OPEN_SETTINGS -> {
                    DetectionPermissionPlanner.Action.NONE
                }

                else -> {
                    state.permissionAction
                }
            }
        runCatching {
            when (action) {
                DetectionPermissionPlanner.Action.REQUEST,
                DetectionPermissionPlanner.Action.SHOW_RATIONALE,
                -> {
                    permissionLauncher.launch(state.permissionRequest.toTypedArray())
                }

                DetectionPermissionPlanner.Action.OPEN_SETTINGS -> {
                    val intent =
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                    settingsLauncher.launch(intent)
                }

                DetectionPermissionPlanner.Action.NONE -> {
                    viewModel.onPermissionsResult(emptyMap(), shouldShowRationale)
                }
            }
        }.onFailure { error ->
            viewModel.onPermissionsResult(emptyMap(), shouldShowRationale)
            Toast.makeText(context, error.userMessageRes(), Toast.LENGTH_SHORT).show()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetectionCheckScreen(
    uiState: DetectionCheckUiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenRecommendation: (RecommendationDestination) -> Unit = {},
    onDismissOnboarding: () -> Unit,
    onSkipOnboarding: () -> Unit = onDismissOnboarding,
    onAcceptOnboarding: () -> Unit = onDismissOnboarding,
    onUnlockProtanopiaVariant: () -> Unit = {},
    onReloadCommunityStats: () -> Unit,
    onRequestPermissions: (DetectionPermissionPlanner.Action) -> Unit,
) {
    val performHaptic = rememberRipDpiHapticPerformer()

    var showMethodologyDialog by rememberSaveable { mutableStateOf(false) }

    DetectionDialogHost(
        showMethodologyDialog = showMethodologyDialog,
        showOnboarding = uiState.showOnboarding,
        onDismissMethodology = { showMethodologyDialog = false },
        onDismissOnboarding = onDismissOnboarding,
        onSkipOnboarding = onSkipOnboarding,
        onAcceptOnboarding = onAcceptOnboarding,
        onRequestPermissions = onRequestPermissions,
    )

    val topBarScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    RipDpiScreenScaffold(
        scrollBehavior = topBarScrollBehavior,
        modifier = Modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.DetectionCheck)),
        topBar = {
            com.poyka.ripdpi.ui.components.navigation.RipDpiTopAppBar(
                scrollBehavior = topBarScrollBehavior,
                title = stringResource(R.string.title_detection_check),
                navigationIcon = RipDpiIcons.Back,
                onNavigationClick = onBack,
                navigationContentDescription = stringResource(R.string.navigation_back),
                actions = {
                    RipDpiIconButton(
                        icon = RipDpiIcons.Settings,
                        contentDescription = stringResource(R.string.title_detection_settings),
                        onClick = onOpenSettings,
                    )
                    RipDpiIconButton(
                        icon = RipDpiIcons.Info,
                        contentDescription = stringResource(R.string.detection_methodology_info),
                        onClick = { showMethodologyDialog = true },
                    )
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = uiState.isRunning,
            onRefresh = onStart,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
        ) {
            RipDpiContentWidth {
                DetectionCheckScreenContent(
                    uiState = uiState,
                    onStart = onStart,
                    onStop = onStop,
                    onOpenRecommendation = onOpenRecommendation,
                    onUnlockProtanopiaVariant = onUnlockProtanopiaVariant,
                    onReloadCommunityStats = onReloadCommunityStats,
                    onRequestPermissions = onRequestPermissions,
                    performHaptic = performHaptic,
                )
            }
        }
    }
}

@Composable
private fun DetectionCheckScreenContent(
    uiState: DetectionCheckUiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenRecommendation: (RecommendationDestination) -> Unit,
    onUnlockProtanopiaVariant: () -> Unit,
    onReloadCommunityStats: () -> Unit,
    onRequestPermissions: (DetectionPermissionPlanner.Action) -> Unit,
    performHaptic: (RipDpiHapticFeedback) -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val layout = RipDpiThemeTokens.layout
    val type = RipDpiThemeTokens.type
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(horizontal = layout.horizontalPadding)
                .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Text(
            text = stringResource(R.string.detection_check_subtitle),
            style = type.secondaryBody,
            color = colors.mutedForeground,
        )
        // Detection settings (top-bar gear) owns the toggles; only the keylog warning stays here.
        DetectionTlsKeylogWarning(path = uiState.tlsKeylogWarningPath)
        DetectionPermissionWarning(
            permissionAction = uiState.permissionAction,
            canOpenPermissionSettings = uiState.canOpenPermissionSettings,
            onRequestPermissions = onRequestPermissions,
        )
        DetectionCheckControls(
            isRunning = uiState.isRunning,
            progress = uiState.progress,
            onStart = onStart,
            onStop = onStop,
            performHaptic = performHaptic,
        )
        DetectionErrorCard(error = uiState.error, onRetry = onStart)
        DetectionResultSummary(
            result = uiState.result,
            narrative = uiState.narrative,
            stealthScore = uiState.stealthScore,
            stealthLabel = uiState.stealthLabel,
            recommendations = uiState.recommendations,
            reportText = uiState.reportText,
            debugReportText = uiState.debugReportText,
            privacyModeEnabled = uiState.privacyModeEnabled,
            colorVisionMode = uiState.colorVisionMode,
            protanopiaVariantUnlocked = uiState.redGreenAltEnabled,
            onOpenRecommendation = onOpenRecommendation,
            onUnlockProtanopiaVariant = onUnlockProtanopiaVariant,
            performHaptic = performHaptic,
        )
        DetectionHistoryCommunitySection(
            history = uiState.history,
            communityStatsLoading = uiState.communityStatsLoading,
            communityStatsError = uiState.communityStatsError,
            communityStats = uiState.communityStats,
            onReload = onReloadCommunityStats,
        )
        Spacer(modifier = Modifier.height(spacing.lg))
    }
}

@Composable
private fun DetectionTlsKeylogWarning(path: String?) {
    if (path.isNullOrBlank()) return

    WarningBanner(
        title = stringResource(R.string.detection_tls_keylog_warning_title),
        message = stringResource(R.string.detection_tls_keylog_warning_message, path),
        tone = WarningBannerTone.Restricted,
    )
}

@Composable
private fun DetectionDialogHost(
    showMethodologyDialog: Boolean,
    showOnboarding: Boolean,
    onDismissMethodology: () -> Unit,
    onDismissOnboarding: () -> Unit,
    onSkipOnboarding: () -> Unit,
    onAcceptOnboarding: () -> Unit,
    onRequestPermissions: (DetectionPermissionPlanner.Action) -> Unit,
) {
    if (showMethodologyDialog) {
        RipDpiDialog(
            onDismissRequest = onDismissMethodology,
            title = stringResource(R.string.detection_methodology_info),
            dismissAction =
                RipDpiDialogAction(
                    label = stringResource(R.string.action_dismiss),
                    onClick = onDismissMethodology,
                ),
            visuals =
                RipDpiDialogVisuals(
                    message = MethodologyVersion.summary(),
                ),
        )
    }

    if (showOnboarding) {
        RipDpiDialog(
            onDismissRequest = onDismissOnboarding,
            title = stringResource(R.string.detection_onboarding_title),
            dismissAction =
                RipDpiDialogAction(
                    label = stringResource(R.string.detection_onboarding_skip),
                    onClick = onSkipOnboarding,
                ),
            confirmAction =
                RipDpiDialogAction(
                    label = stringResource(R.string.detection_onboarding_allow),
                    onClick = {
                        onAcceptOnboarding()
                        onRequestPermissions(DetectionPermissionPlanner.Action.REQUEST)
                    },
                ),
            visuals =
                RipDpiDialogVisuals(
                    message = stringResource(R.string.detection_onboarding_body),
                ),
        )
    }
}

@Composable
private fun DetectionPermissionWarning(
    permissionAction: DetectionPermissionPlanner.Action,
    canOpenPermissionSettings: Boolean,
    onRequestPermissions: (DetectionPermissionPlanner.Action) -> Unit,
) {
    if (permissionAction == DetectionPermissionPlanner.Action.NONE) return

    val opensSettings = permissionAction == DetectionPermissionPlanner.Action.OPEN_SETTINGS
    val title =
        if (opensSettings) {
            R.string.settings_permission_action_open_settings
        } else {
            R.string.detection_permission_title
        }
    WarningBanner(
        title = stringResource(title),
        message =
            stringResource(
                if (opensSettings) R.string.detection_permission_settings else R.string.detection_permission_rationale,
            ),
        tone = if (opensSettings) WarningBannerTone.Restricted else WarningBannerTone.Info,
        onClick = { onRequestPermissions(permissionAction) },
    )
    if (!opensSettings && canOpenPermissionSettings) {
        RipDpiButton(
            text = stringResource(R.string.settings_permission_action_open_settings),
            onClick = { onRequestPermissions(DetectionPermissionPlanner.Action.OPEN_SETTINGS) },
            variant = RipDpiButtonVariant.Outline,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun DetectionCheckControls(
    isRunning: Boolean,
    progress: com.poyka.ripdpi.core.detection.DetectionProgress?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    performHaptic: (RipDpiHapticFeedback) -> Unit,
) {
    if (isRunning) {
        RipDpiButton(
            text = stringResource(R.string.detection_check_stop),
            onClick = {
                performHaptic(RipDpiHapticFeedback.Action)
                onStop()
            },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .ripDpiTestTag(RipDpiTestTags.DetectionStopCheck),
            variant = RipDpiButtonVariant.Outline,
        )
        progress?.let { StageProgressCard(it) }
    } else {
        RipDpiButton(
            text = stringResource(R.string.detection_check_start),
            onClick = {
                performHaptic(RipDpiHapticFeedback.Action)
                onStart()
            },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .ripDpiTestTag(RipDpiTestTags.DetectionRunCheck),
        )
    }
}

@Composable
private fun DetectionErrorCard(
    error: String?,
    onRetry: () -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    error?.let {
        RipDpiCard(variant = RipDpiCardVariant.Tonal) {
            Text(text = it, style = type.body, color = colors.destructive)
            RipDpiButton(
                text = stringResource(R.string.detection_error_retry),
                onClick = onRetry,
                variant = RipDpiButtonVariant.Outline,
            )
        }
    }
}

@Composable
private fun DetectionResultSummary(
    result: DetectionCheckResult?,
    narrative: com.poyka.ripdpi.core.detection.VerdictNarrative?,
    stealthScore: Int?,
    stealthLabel: String?,
    recommendations: List<Recommendation>,
    onOpenRecommendation: (RecommendationDestination) -> Unit,
    reportText: String?,
    debugReportText: String?,
    privacyModeEnabled: Boolean,
    colorVisionMode: DetectionColorVisionMode,
    protanopiaVariantUnlocked: Boolean,
    onUnlockProtanopiaVariant: () -> Unit,
    performHaptic: (RipDpiHapticFeedback) -> Unit,
) {
    result?.let {
        DetectionNarrativeSummary(
            result = it,
            narrative = narrative,
            stealthScore = stealthScore,
            stealthLabel = stealthLabel,
            privacyModeEnabled = privacyModeEnabled,
            colorVisionMode = colorVisionMode,
            protanopiaVariantUnlocked = protanopiaVariantUnlocked,
            onUnlockProtanopiaVariant = onUnlockProtanopiaVariant,
        )

        if (recommendations.isNotEmpty()) {
            DetectionRecommendations(recommendations, onOpenRecommendation)
        }

        DetectionReportActions(
            result = it,
            reportText = reportText,
            debugReportText = debugReportText,
            privacyModeEnabled = privacyModeEnabled,
            performHaptic = performHaptic,
        )

        DetectionCategoryCards(
            result = it,
            privacyModeEnabled = privacyModeEnabled,
            colorVisionMode = colorVisionMode,
        )
    }
}

@Composable
private fun DetectionReportActions(
    result: DetectionCheckResult,
    reportText: String?,
    debugReportText: String?,
    privacyModeEnabled: Boolean,
    performHaptic: (RipDpiHapticFeedback) -> Unit,
) {
    val context = LocalContext.current
    val spacing = RipDpiThemeTokens.spacing
    val diagnosticsClipLabel = stringResource(R.string.clipboard_label_detection_diagnostics)
    var exportDialogVisible by rememberSaveable { mutableStateOf(false) }
    var exportFailureCode by rememberSaveable { mutableStateOf<String?>(null) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        DetectionCopyReportButton(
            reportText = reportText,
            context = context,
            performHaptic = performHaptic,
            modifier = Modifier.weight(1f),
        )
        DetectionShareReportButton(
            onClick = {
                performHaptic(RipDpiHapticFeedback.Acknowledge)
                exportDialogVisible = true
            },
            modifier = Modifier.weight(1f),
        )
    }
    DetectionExportFormatDialog(
        visible = exportDialogVisible,
        result = result,
        privacyModeEnabled = privacyModeEnabled,
        debugModeEnabled = debugReportText != null,
        onDismiss = { exportDialogVisible = false },
        context = context,
        performHaptic = performHaptic,
        onExportFailure = { code -> exportFailureCode = code },
    )
    DetectionExportFailureDialog(
        supportCode = exportFailureCode,
        context = context,
        onDismiss = { exportFailureCode = null },
    )
    debugReportText?.let { text ->
        val diagnosticsClipLabel = stringResource(R.string.clipboard_label_detection_diagnostics)
        RipDpiButton(
            text = stringResource(R.string.detection_check_copy_diagnostics),
            onClick = {
                performHaptic(RipDpiHapticFeedback.Acknowledge)
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(diagnosticsClipLabel, text.withoutBidiIsolates()),
                )
            },
            modifier = Modifier.fillMaxWidth(),
            variant = RipDpiButtonVariant.Outline,
        )
    }
}

@Composable
private fun DetectionCopyReportButton(
    reportText: String?,
    context: Context,
    performHaptic: (RipDpiHapticFeedback) -> Unit,
    modifier: Modifier = Modifier,
) {
    RipDpiButton(
        text = stringResource(R.string.detection_check_copy),
        onClick = {
            performHaptic(RipDpiHapticFeedback.Acknowledge)
            reportText?.let { text ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        context.getString(R.string.clipboard_label_detection_report),
                        text.withoutBidiIsolates(),
                    ),
                )
            }
        },
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.DetectionCopy),
        variant = RipDpiButtonVariant.Outline,
    )
}

@Composable
private fun DetectionShareReportButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RipDpiButton(
        text = stringResource(R.string.detection_check_share),
        onClick = onClick,
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.DetectionShare),
        variant = RipDpiButtonVariant.Outline,
    )
}

@Composable
private fun DetectionExportFormatDialog(
    visible: Boolean,
    result: DetectionCheckResult,
    privacyModeEnabled: Boolean,
    debugModeEnabled: Boolean,
    onDismiss: () -> Unit,
    context: Context,
    performHaptic: (RipDpiHapticFeedback) -> Unit,
    onExportFailure: (String) -> Unit,
) {
    if (!visible) return
    val clock = LocalAppClock.current
    RipDpiDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.detection_check_share_dialog_title),
        dismissAction = RipDpiDialogAction(label = stringResource(R.string.action_dismiss), onClick = onDismiss),
    ) {
        RipDpiButton(
            text = stringResource(R.string.detection_check_export_format_markdown),
            onClick = {
                performHaptic(RipDpiHapticFeedback.Acknowledge)
                shareDetectionExport(
                    context,
                    result,
                    privacyModeEnabled,
                    DetectionExportFormat.MARKDOWN,
                    Instant.ofEpochMilli(clock.wallMillis()),
                    onExportFailure,
                )
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(),
        )
        RipDpiButton(
            text = stringResource(R.string.detection_check_export_format_json),
            onClick = {
                performHaptic(RipDpiHapticFeedback.Acknowledge)
                shareDetectionExport(
                    context,
                    result,
                    privacyModeEnabled,
                    DetectionExportFormat.JSON,
                    Instant.ofEpochMilli(clock.wallMillis()),
                    onExportFailure,
                )
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(),
            variant = RipDpiButtonVariant.Outline,
        )
        if (debugModeEnabled) {
            RipDpiButton(
                text = stringResource(R.string.detection_check_copy_markdown),
                onClick = {
                    performHaptic(RipDpiHapticFeedback.Acknowledge)
                    val text =
                        DetectionExportShare.renderText(
                            result = result,
                            privacyModeEnabled = privacyModeEnabled,
                            format = DetectionExportFormat.MARKDOWN,
                            now = Instant.ofEpochMilli(clock.wallMillis()),
                        )
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText(
                            context.getString(R.string.clipboard_label_detection_markdown_export),
                            text.withoutBidiIsolates(),
                        ),
                    )
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                variant = RipDpiButtonVariant.Outline,
            )
        }
    }
}

private fun shareDetectionExport(
    context: Context,
    result: DetectionCheckResult,
    privacyModeEnabled: Boolean,
    format: DetectionExportFormat,
    now: Instant,
    onFailure: (String) -> Unit,
) {
    when (
        val preparation =
            DetectionExportShare.prepareShareIntent(
                context = context,
                result = result,
                privacyModeEnabled = privacyModeEnabled,
                format = format,
                now = now,
            )
    ) {
        is DetectionExportShare.Preparation.Failed -> {
            onFailure(preparation.supportCode)
        }

        is DetectionExportShare.Preparation.Ready -> {
            val failureCode =
                launchDiagnosticsExport(Intent.createChooser(preparation.intent, null)) { intent ->
                    context.startActivity(intent)
                }
            failureCode?.let(onFailure)
        }
    }
}

@Composable
private fun DetectionExportFailureDialog(
    supportCode: String?,
    context: Context,
    onDismiss: () -> Unit,
) {
    val code = supportCode ?: return
    RipDpiDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.detection_check_export_failed),
        dismissAction = RipDpiDialogAction(label = stringResource(R.string.action_dismiss), onClick = onDismiss),
    ) {
        Text(text = code, style = RipDpiThemeTokens.type.body)
        RipDpiButton(
            text = stringResource(R.string.status_diagnostics_copy_support_code),
            onClick = {
                context
                    .getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(
                        ClipData.newPlainText(context.getString(R.string.clipboard_label_error), code),
                    )
                onDismiss()
            },
            modifier = Modifier.fillMaxWidth(),
            variant = RipDpiButtonVariant.Outline,
        )
    }
}

@Composable
private fun DetectionNarrativeSummary(
    result: DetectionCheckResult,
    narrative: com.poyka.ripdpi.core.detection.VerdictNarrative?,
    stealthScore: Int?,
    stealthLabel: String?,
    privacyModeEnabled: Boolean,
    colorVisionMode: DetectionColorVisionMode,
    protanopiaVariantUnlocked: Boolean,
    onUnlockProtanopiaVariant: () -> Unit,
) {
    var verdictTapCount by rememberSaveable(result.verdict) { mutableStateOf(0) }
    val verdictNarrative = narrative ?: result.verdictNarrative
    VerdictScoreCard(
        result = result,
        score = stealthScore,
        label = stealthLabel,
        explanation = result.verdictExplanation,
        narrative = verdictNarrative,
        colorVisionMode = colorVisionMode,
        onHeroTap = {
            if (!protanopiaVariantUnlocked) {
                verdictTapCount += 1
                if (verdictTapCount >= ProtanopiaUnlockTapCount) {
                    onUnlockProtanopiaVariant()
                }
            }
        },
    )
    verdictNarrative?.let {
        VerdictNarrativeCard(
            narrative = it,
            privacyModeEnabled = privacyModeEnabled,
        )
    }
}

@Composable
private fun DetectionHistoryCommunitySection(
    history: List<DetectionHistoryEntry>,
    communityStatsLoading: Boolean,
    @StringRes communityStatsError: Int?,
    communityStats: CommunityStats?,
    onReload: () -> Unit,
) {
    // The community section below states the empty case, so an empty history shows nothing.
    if (history.isNotEmpty()) HistoryCard(history)
    DetectionCommunityStatsSection(
        isLoading = communityStatsLoading,
        error = communityStatsError,
        stats = communityStats,
        onReload = onReload,
    )
}

@Composable
private fun DetectionCommunityStatsSection(
    isLoading: Boolean,
    @StringRes error: Int?,
    stats: CommunityStats?,
    onReload: () -> Unit,
) {
    when {
        isLoading -> {
            CommunityStatsLoadingCard()
        }

        error != null -> {
            CommunityStatsErrorCard(message = stringResource(error), onRetry = onReload)
        }

        stats != null && stats.totalReports > 0 -> {
            CommunityStatsCard(stats)
        }

        else -> {
            // No reports yet (or nothing loaded): say so instead of leaving the section blank.
            RipDpiEmptyState(
                icon = RipDpiIcons.Public,
                title = stringResource(R.string.detection_community_title),
                body = stringResource(R.string.detection_community_empty_body),
            )
        }
    }
}
