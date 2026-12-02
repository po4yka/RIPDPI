package com.poyka.ripdpi.ui.screens.status.advisories

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.permissions.PermissionIssueUiState
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionRecovery
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus
import com.poyka.ripdpi.subscription.SubscriptionExpirySummaryUiState
import com.poyka.ripdpi.ui.feature.home.MainUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone

/**
 * How loudly an advisory has to be heard. Ordering is the declaration order, so
 * `Error` sorts first.
 */
internal enum class StatusAdvisorySeverity { Error, Warning, Info }

/** How an advisory looks when it is the only thing the slot has to show. */
internal enum class StatusAdvisoryPresentation {
    /** A full banner in its own tone, for conditions the user did not cause. */
    Banner,

    /** A card row with the message underneath, for setup that needs repairing. */
    Row,

    /** A tonal one-liner, for hints that are worth offering and not worth a card. */
    CompactRow,
}

internal data class StatusAdvisory(
    val title: String,
    val message: String,
    val severity: StatusAdvisorySeverity,
    val presentation: StatusAdvisoryPresentation,
    val tone: WarningBannerTone,
    val actionLabel: String?,
    val onClick: (() -> Unit)?,
    val testTag: String,
    val announce: Boolean = true,
)

/**
 * Everything on Home that wants the user's attention, in one ordered list.
 *
 * These used to be four independent surfaces stacked between the actuator and
 * the content — setup health, the Xray provider stage, the network condition
 * and subscription expiry — each deciding on its own whether to render. In the
 * worst case the primary control was separated from the screen's content by
 * four full-width banners, in declaration order rather than by how much any of
 * them mattered.
 *
 * The connection-quality strip is deliberately not here: it reports
 * measurements the user asked for, not a condition needing attention, and
 * folding it in would have hidden the traffic counter behind a warning header.
 */
@Composable
@Suppress("LongParameterList")
internal fun buildStatusAdvisories(
    uiState: MainUiState,
    subscriptionExpiry: SubscriptionExpirySummaryUiState,
    onRepairPermission: (PermissionKind) -> Unit,
    onOpenVpnPermissionDialog: () -> Unit,
    onDismissBatteryBanner: () -> Unit,
    onDismissBackgroundGuidance: () -> Unit,
    onOpenSubscriptionStatus: () -> Unit,
    onCaptivePortalSignIn: () -> Unit,
): List<StatusAdvisory> {
    val advisories =
        buildSetupHealthAdvisories(
            uiState = uiState,
            onRepairPermission = onRepairPermission,
            onOpenVpnPermissionDialog = onOpenVpnPermissionDialog,
            onDismissBatteryBanner = onDismissBatteryBanner,
            onDismissBackgroundGuidance = onDismissBackgroundGuidance,
        ).toMutableList()
    xrayProviderAdvisory(uiState.xrayProviderSnapshot)?.let { advisories += it }
    networkConditionAdvisory(uiState.networkCondition, onCaptivePortalSignIn)?.let { advisories += it }
    subscriptionExpiryAdvisory(subscriptionExpiry, onOpenSubscriptionStatus)?.let { advisories += it }
    // Stable, so advisories of equal severity keep the order they were built in.
    return advisories.sortedBy { it.severity.ordinal }
}

@Composable
private fun buildSetupHealthAdvisories(
    uiState: MainUiState,
    onRepairPermission: (PermissionKind) -> Unit,
    onOpenVpnPermissionDialog: () -> Unit,
    onDismissBatteryBanner: () -> Unit,
    onDismissBackgroundGuidance: () -> Unit,
): List<StatusAdvisory> {
    val items = mutableListOf<StatusAdvisory>()
    val blocking =
        uiState.permissionSummary.issue?.let { issue ->
            permissionIssueAdvisory(issue, onRepairPermission, onOpenVpnPermissionDialog)
        }
    if (blocking != null) {
        items += blocking
    } else {
        uiState.permissionSummary.recommendedIssue?.let { warning ->
            items += recommendationAdvisory(warning, onRepairPermission, onDismissBatteryBanner)
        }
        uiState.permissionSummary.backgroundGuidance?.let { guidance ->
            items +=
                StatusAdvisory(
                    title = guidance.title,
                    message = guidance.message,
                    severity = StatusAdvisorySeverity.Info,
                    presentation = StatusAdvisoryPresentation.Row,
                    tone = WarningBannerTone.Info,
                    actionLabel = stringResource(R.string.settings_permission_action_review),
                    onClick = onDismissBackgroundGuidance,
                    testTag = RipDpiTestTags.StatusSetupHealthAction,
                )
        }
    }
    lockdownAdvisory(uiState, onRepairPermission)?.let { items += it }
    return items
}

/** A permission the app cannot work without. */
@Composable
private fun permissionIssueAdvisory(
    issue: PermissionIssueUiState,
    onRepairPermission: (PermissionKind) -> Unit,
    onOpenVpnPermissionDialog: () -> Unit,
): StatusAdvisory =
    StatusAdvisory(
        title = issue.title,
        message =
            when (issue.recovery) {
                PermissionRecovery.OpenSettings,
                PermissionRecovery.OpenBatteryOptimizationSettings,
                -> stringResource(R.string.status_permission_issue_with_settings, issue.message)

                PermissionRecovery.ShowVpnPermissionDialog,
                PermissionRecovery.RetryPrompt,
                -> issue.message
            },
        // The one advisory that stops the app from doing its job at all.
        severity = StatusAdvisorySeverity.Error,
        presentation = setupPresentation(issue.kind),
        tone = WarningBannerTone.Error,
        actionLabel = issue.actionLabel,
        onClick =
            when (issue.recovery) {
                PermissionRecovery.OpenBatteryOptimizationSettings -> {
                    { onRepairPermission(PermissionKind.BatteryOptimization) }
                }

                PermissionRecovery.ShowVpnPermissionDialog -> {
                    onOpenVpnPermissionDialog
                }

                PermissionRecovery.RetryPrompt,
                PermissionRecovery.OpenSettings,
                -> {
                    { onRepairPermission(issue.kind) }
                }
            },
        testTag = RipDpiTestTags.StatusSetupHealthAction,
    )

/** A permission worth having that nothing is currently blocked on. */
@Composable
private fun recommendationAdvisory(
    warning: PermissionIssueUiState,
    onRepairPermission: (PermissionKind) -> Unit,
    onDismissBatteryBanner: () -> Unit,
): StatusAdvisory =
    StatusAdvisory(
        title = warning.title,
        message = warning.message,
        severity = StatusAdvisorySeverity.Info,
        presentation = setupPresentation(warning.kind),
        tone = WarningBannerTone.Info,
        actionLabel = warning.actionLabel,
        onClick =
            if (warning.kind == PermissionKind.BatteryOptimization) {
                {
                    onDismissBatteryBanner()
                    onRepairPermission(PermissionKind.BatteryOptimization)
                }
            } else {
                { onDismissBatteryBanner() }
            },
        testTag = RipDpiTestTags.StatusSetupHealthAction,
    )

/**
 * Gated on relevance to the configured path only. Requiring an active VPN card
 * withheld the advisory in exactly the states where it can still be acted on --
 * idle, connecting, and a path that just failed.
 */
private fun lockdownAdvisory(
    uiState: MainUiState,
    onRepairPermission: (PermissionKind) -> Unit,
): StatusAdvisory? {
    val lockdown = uiState.hardKillSwitch
    if (!lockdown.visible) return null
    return StatusAdvisory(
        title = lockdown.label,
        message = lockdown.summary,
        severity = if (lockdown.warning) StatusAdvisorySeverity.Warning else StatusAdvisorySeverity.Info,
        // Unknown is a hint to go and check; its summary only repeats the action, so it stays one line.
        presentation =
            if (lockdown.status == AndroidHardKillSwitchStatus.UNKNOWN) {
                StatusAdvisoryPresentation.CompactRow
            } else {
                StatusAdvisoryPresentation.Row
            },
        tone = WarningBannerTone.Warning,
        actionLabel = lockdown.actionLabel,
        onClick =
            if (lockdown.warning) {
                { onRepairPermission(PermissionKind.VpnLockdown) }
            } else {
                null
            },
        testTag = RipDpiTestTags.StatusSetupHealthAction,
    )
}

/** The battery hint is the only setup item worth less than a full row. */
private fun setupPresentation(kind: PermissionKind): StatusAdvisoryPresentation =
    if (kind == PermissionKind.BatteryOptimization) {
        StatusAdvisoryPresentation.CompactRow
    } else {
        StatusAdvisoryPresentation.Row
    }
