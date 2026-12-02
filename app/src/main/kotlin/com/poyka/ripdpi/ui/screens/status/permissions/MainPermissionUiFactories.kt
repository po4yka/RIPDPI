package com.poyka.ripdpi.ui.screens.status.permissions

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.permissions.BackgroundGuidanceUiState
import com.poyka.ripdpi.platform.permissions.BatteryOptimizationGuidance
import com.poyka.ripdpi.platform.permissions.PermissionIssueUiState
import com.poyka.ripdpi.platform.permissions.PermissionItemUiState
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionRecovery
import com.poyka.ripdpi.platform.permissions.PermissionSnapshot
import com.poyka.ripdpi.platform.permissions.PermissionStatus
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import kotlinx.collections.immutable.toImmutableList

internal fun buildPermissionSummary(
    snapshot: PermissionSnapshot,
    issue: PermissionIssueUiState?,
    configuredMode: Mode,
    stringResolver: StringResolver,
    deviceManufacturer: String,
    batteryBannerDismissed: Boolean = false,
    backgroundGuidanceDismissed: Boolean = false,
): PermissionSummaryUiState {
    val batteryOptimizationRecommended =
        issue == null &&
            !batteryBannerDismissed &&
            snapshot.batteryOptimization != PermissionStatus.Granted &&
            snapshot.batteryOptimization != PermissionStatus.NotApplicable
    val recommendedIssue =
        if (batteryOptimizationRecommended) {
            createPermissionIssue(
                kind = PermissionKind.BatteryOptimization,
                status = snapshot.batteryOptimization,
                blocking = false,
                stringResolver = stringResolver,
            )
        } else {
            null
        }

    return PermissionSummaryUiState(
        snapshot = snapshot,
        issue = issue?.let { localizePermissionIssue(it, snapshot, stringResolver) },
        recommendedIssue = recommendedIssue,
        backgroundGuidance =
            if (backgroundGuidanceDismissed) {
                null
            } else {
                buildBackgroundGuidance(stringResolver, deviceManufacturer)
            },
        items =
            listOfNotNull(
                snapshot.localNetwork.takeUnless { it == PermissionStatus.NotApplicable }?.let { status ->
                    PermissionItemUiState(
                        kind = PermissionKind.LocalNetwork,
                        title = stringResolver.getString(R.string.permissions_local_network_title),
                        subtitle =
                            stringResolver.getString(
                                if (status == PermissionStatus.RequiresSettings) {
                                    R.string.permissions_local_network_settings
                                } else {
                                    R.string.permissions_local_network_needed
                                },
                            ),
                        statusLabel =
                            stringResolver.getString(
                                if (status == PermissionStatus.Granted) {
                                    R.string.settings_permission_status_granted
                                } else {
                                    R.string.settings_permission_status_optional
                                },
                            ),
                        actionLabel =
                            when (status) {
                                PermissionStatus.Granted -> {
                                    null
                                }

                                PermissionStatus.RequiresSettings -> {
                                    stringResolver.getString(R.string.settings_permission_action_open_settings)
                                }

                                else -> {
                                    stringResolver.getString(R.string.settings_permission_action_allow)
                                }
                            },
                    )
                },
                buildNotificationPermissionItem(snapshot.notifications, stringResolver),
                buildVpnPermissionItem(snapshot.vpnConsent, configuredMode, stringResolver),
                buildAlwaysOnVpnPermissionItem(snapshot.alwaysOnVpn, configuredMode, stringResolver),
                buildVpnLockdownPermissionItem(snapshot.vpnLockdown, configuredMode, stringResolver),
                buildBatteryPermissionItem(snapshot.batteryOptimization, stringResolver),
            ).toImmutableList(),
    )
}

private fun localizePermissionIssue(
    issue: PermissionIssueUiState,
    snapshot: PermissionSnapshot,
    stringResolver: StringResolver,
): PermissionIssueUiState {
    val localized =
        createPermissionIssue(
            kind = issue.kind,
            status = snapshot.statusFor(issue.kind),
            blocking = issue.blocking,
            stringResolver = stringResolver,
        )
    return issue.copy(
        title = localized.title,
        message = localized.message,
        actionLabel = localized.actionLabel,
    )
}

internal fun buildNotificationPermissionItem(
    status: PermissionStatus,
    stringResolver: StringResolver,
): PermissionItemUiState =
    when (status) {
        PermissionStatus.Granted,
        PermissionStatus.NotApplicable,
        -> {
            PermissionItemUiState(
                kind = PermissionKind.Notifications,
                title = stringResolver.getString(R.string.permissions_notifications_title),
                subtitle = stringResolver.getString(R.string.settings_permissions_notifications_ready),
                statusLabel = stringResolver.getString(R.string.settings_permission_status_granted),
            )
        }

        PermissionStatus.RequiresSettings -> {
            PermissionItemUiState(
                kind = PermissionKind.Notifications,
                title = stringResolver.getString(R.string.permissions_notifications_title),
                subtitle = stringResolver.getString(R.string.settings_permissions_notifications_needed),
                statusLabel = stringResolver.getString(R.string.settings_permission_status_recommended),
                actionLabel = stringResolver.getString(R.string.settings_permission_action_open_settings),
            )
        }

        PermissionStatus.Denied,
        PermissionStatus.RequiresSystemPrompt,
        PermissionStatus.Unknown,
        -> {
            PermissionItemUiState(
                kind = PermissionKind.Notifications,
                title = stringResolver.getString(R.string.permissions_notifications_title),
                subtitle = stringResolver.getString(R.string.settings_permissions_notifications_needed),
                statusLabel = stringResolver.getString(R.string.settings_permission_status_recommended),
                actionLabel = stringResolver.getString(R.string.settings_permission_action_allow),
            )
        }
    }

internal fun buildVpnPermissionItem(
    status: PermissionStatus,
    configuredMode: Mode,
    stringResolver: StringResolver,
): PermissionItemUiState =
    when (status) {
        PermissionStatus.Granted -> {
            PermissionItemUiState(
                kind = PermissionKind.VpnConsent,
                title = stringResolver.getString(R.string.permissions_vpn_title),
                subtitle =
                    if (configuredMode == Mode.VPN) {
                        stringResolver.getString(R.string.settings_permissions_vpn_active)
                    } else {
                        stringResolver.getString(R.string.settings_permissions_vpn_optional)
                    },
                statusLabel = stringResolver.getString(R.string.settings_permission_status_granted),
            )
        }

        PermissionStatus.NotApplicable -> {
            PermissionItemUiState(
                kind = PermissionKind.VpnConsent,
                title = stringResolver.getString(R.string.permissions_vpn_title),
                subtitle = stringResolver.getString(R.string.settings_permissions_vpn_optional),
                statusLabel = stringResolver.getString(R.string.settings_permission_status_not_needed),
            )
        }

        PermissionStatus.Denied,
        PermissionStatus.RequiresSettings,
        PermissionStatus.RequiresSystemPrompt,
        PermissionStatus.Unknown,
        -> {
            PermissionItemUiState(
                kind = PermissionKind.VpnConsent,
                title = stringResolver.getString(R.string.permissions_vpn_title),
                subtitle =
                    if (configuredMode == Mode.VPN) {
                        stringResolver.getString(R.string.settings_permissions_vpn_needed)
                    } else {
                        stringResolver.getString(R.string.settings_permissions_vpn_optional)
                    },
                statusLabel =
                    if (configuredMode == Mode.VPN) {
                        stringResolver.getString(R.string.settings_permission_status_required)
                    } else {
                        stringResolver.getString(R.string.settings_permission_status_optional)
                    },
                actionLabel = stringResolver.getString(R.string.permissions_vpn_continue),
            )
        }
    }

internal fun buildAlwaysOnVpnPermissionItem(
    status: PermissionStatus,
    configuredMode: Mode,
    stringResolver: StringResolver,
): PermissionItemUiState =
    buildVpnSettingsPermissionItem(
        kind = PermissionKind.AlwaysOnVpn,
        title = stringResolver.getString(R.string.settings_permissions_always_on_title),
        status = status,
        configuredMode = configuredMode,
        readySubtitle = stringResolver.getString(R.string.settings_permissions_always_on_ready),
        neededSubtitle = stringResolver.getString(R.string.settings_permissions_always_on_needed),
        stringResolver = stringResolver,
    )

internal fun buildVpnLockdownPermissionItem(
    status: PermissionStatus,
    configuredMode: Mode,
    stringResolver: StringResolver,
): PermissionItemUiState =
    buildVpnSettingsPermissionItem(
        kind = PermissionKind.VpnLockdown,
        title = stringResolver.getString(R.string.settings_permissions_lockdown_title),
        status = status,
        configuredMode = configuredMode,
        readySubtitle = stringResolver.getString(R.string.settings_permissions_lockdown_ready),
        neededSubtitle = stringResolver.getString(R.string.settings_permissions_lockdown_needed),
        stringResolver = stringResolver,
    )

private fun buildVpnSettingsPermissionItem(
    kind: PermissionKind,
    title: String,
    status: PermissionStatus,
    configuredMode: Mode,
    readySubtitle: String,
    neededSubtitle: String,
    stringResolver: StringResolver,
): PermissionItemUiState =
    when (status) {
        PermissionStatus.Granted,
        PermissionStatus.NotApplicable,
        -> {
            PermissionItemUiState(
                kind = kind,
                title = title,
                subtitle =
                    if (configuredMode == Mode.VPN) {
                        readySubtitle
                    } else {
                        stringResolver.getString(R.string.settings_permissions_vpn_optional)
                    },
                statusLabel =
                    if (status == PermissionStatus.NotApplicable) {
                        stringResolver.getString(R.string.settings_permission_status_not_needed)
                    } else {
                        stringResolver.getString(R.string.settings_permission_status_granted)
                    },
            )
        }

        PermissionStatus.Denied,
        PermissionStatus.RequiresSystemPrompt,
        PermissionStatus.RequiresSettings,
        PermissionStatus.Unknown,
        -> {
            PermissionItemUiState(
                kind = kind,
                title = title,
                subtitle =
                    if (configuredMode == Mode.VPN) {
                        neededSubtitle
                    } else {
                        stringResolver.getString(R.string.settings_permissions_vpn_optional)
                    },
                statusLabel =
                    stringResolver.getString(
                        if (status == PermissionStatus.Unknown) {
                            R.string.settings_permission_status_unknown
                        } else {
                            R.string.settings_permission_status_optional
                        },
                    ),
                actionLabel = stringResolver.getString(R.string.settings_permission_action_open_vpn_settings),
            )
        }
    }

internal fun buildBatteryPermissionItem(
    status: PermissionStatus,
    stringResolver: StringResolver,
): PermissionItemUiState =
    when (status) {
        PermissionStatus.Granted,
        PermissionStatus.NotApplicable,
        -> {
            PermissionItemUiState(
                kind = PermissionKind.BatteryOptimization,
                title = stringResolver.getString(R.string.permissions_battery_title),
                subtitle = stringResolver.getString(BatteryOptimizationGuidance.dozeReadySubtitleRes()),
                statusLabel =
                    if (status == PermissionStatus.NotApplicable) {
                        stringResolver.getString(R.string.settings_permission_status_not_needed)
                    } else {
                        stringResolver.getString(R.string.settings_permission_status_granted)
                    },
            )
        }

        PermissionStatus.Denied,
        PermissionStatus.RequiresSystemPrompt,
        PermissionStatus.RequiresSettings,
        PermissionStatus.Unknown,
        -> {
            PermissionItemUiState(
                kind = PermissionKind.BatteryOptimization,
                title = stringResolver.getString(R.string.permissions_battery_title),
                subtitle = stringResolver.getString(BatteryOptimizationGuidance.dozeRecommendedSubtitleRes()),
                statusLabel = stringResolver.getString(R.string.settings_permission_status_recommended),
                actionLabel = stringResolver.getString(R.string.settings_permission_action_review),
            )
        }
    }

internal fun buildBackgroundGuidance(
    stringResolver: StringResolver,
    deviceManufacturer: String,
): BackgroundGuidanceUiState =
    BackgroundGuidanceUiState(
        title = stringResolver.getString(BatteryOptimizationGuidance.backgroundGuidanceTitleRes()),
        message =
            stringResolver.getString(
                BatteryOptimizationGuidance.backgroundGuidanceMessageRes(deviceManufacturer),
            ),
    )

internal fun createPermissionIssue(
    kind: PermissionKind,
    status: PermissionStatus,
    blocking: Boolean,
    stringResolver: StringResolver,
): PermissionIssueUiState =
    when (kind) {
        PermissionKind.LocalNetwork -> {
            createLocalNetworkPermissionIssue(status, blocking, stringResolver)
        }

        PermissionKind.Notifications -> {
            if (status == PermissionStatus.RequiresSettings) {
                PermissionIssueUiState(
                    kind = kind,
                    title = stringResolver.getString(R.string.permissions_notifications_title),
                    message = stringResolver.getString(R.string.permissions_notifications_open_settings),
                    recovery = PermissionRecovery.OpenSettings,
                    actionLabel = stringResolver.getString(R.string.settings_permission_action_open_settings),
                    blocking = blocking,
                )
            } else {
                PermissionIssueUiState(
                    kind = kind,
                    title = stringResolver.getString(R.string.permissions_notifications_title),
                    message = stringResolver.getString(R.string.permissions_notifications_denied),
                    recovery = PermissionRecovery.RetryPrompt,
                    actionLabel = stringResolver.getString(R.string.settings_permission_action_allow),
                    blocking = blocking,
                )
            }
        }

        PermissionKind.VpnConsent -> {
            PermissionIssueUiState(
                kind = kind,
                title = stringResolver.getString(R.string.permissions_vpn_error_title),
                message = stringResolver.getString(R.string.permissions_vpn_error_body),
                recovery = PermissionRecovery.ShowVpnPermissionDialog,
                actionLabel = stringResolver.getString(R.string.permissions_vpn_continue),
                blocking = blocking,
            )
        }

        PermissionKind.AlwaysOnVpn -> {
            PermissionIssueUiState(
                kind = kind,
                title = stringResolver.getString(R.string.settings_permissions_always_on_title),
                message = stringResolver.getString(R.string.settings_permissions_always_on_needed),
                recovery = PermissionRecovery.OpenSettings,
                actionLabel = stringResolver.getString(R.string.settings_permission_action_open_vpn_settings),
                blocking = blocking,
            )
        }

        PermissionKind.VpnLockdown -> {
            PermissionIssueUiState(
                kind = kind,
                title = stringResolver.getString(R.string.settings_permissions_lockdown_title),
                message = stringResolver.getString(R.string.settings_permissions_lockdown_needed),
                recovery = PermissionRecovery.OpenSettings,
                actionLabel = stringResolver.getString(R.string.settings_permission_action_open_vpn_settings),
                blocking = blocking,
            )
        }

        PermissionKind.BatteryOptimization -> {
            PermissionIssueUiState(
                kind = kind,
                title = stringResolver.getString(R.string.permissions_battery_title),
                message = stringResolver.getString(BatteryOptimizationGuidance.dozeIssueMessageRes()),
                recovery = PermissionRecovery.OpenBatteryOptimizationSettings,
                actionLabel = stringResolver.getString(R.string.settings_permission_action_review),
                blocking = blocking,
            )
        }
    }
