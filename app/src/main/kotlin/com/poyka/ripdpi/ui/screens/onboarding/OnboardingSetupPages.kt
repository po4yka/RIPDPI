package com.poyka.ripdpi.ui.screens.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.indicators.RipDpiSpinner
import com.poyka.ripdpi.ui.components.indicators.RipDpiSpinnerSize
import com.poyka.ripdpi.ui.feature.connection.OnboardingPersona
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingUiState
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationRecoveryKind
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationState
import com.poyka.ripdpi.ui.feature.onboarding.OnboardingValidationStep
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import com.poyka.ripdpi.ui.theme.style.ripDpiFeatureSurface

/**
 * Traffic-mode cards. Vertical placement (centering/scroll) and the page title are owned by
 * the enclosing setup scaffold, so this is a plain content column.
 */
@Composable
internal fun OnboardingModeSelectionContent(
    selectedMode: Mode,
    onModeSelected: (Mode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    Column(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        OnboardingOptionCard(
            title = stringResource(R.string.status_mode_vpn),
            description = stringResource(R.string.onboarding_setup_mode_vpn_body),
            badgeText = stringResource(R.string.onboarding_badge_recommended),
            selected = selectedMode == Mode.VPN,
            onClick = { onModeSelected(Mode.VPN) },
            modifier = Modifier.ripDpiTestTag(RipDpiTestTags.OnboardingModeVpn),
        )
        OnboardingOptionCard(
            title = stringResource(R.string.status_mode_proxy),
            description = stringResource(R.string.onboarding_setup_mode_proxy_body),
            selected = selectedMode == Mode.Proxy,
            onClick = { onModeSelected(Mode.Proxy) },
            modifier = Modifier.ripDpiTestTag(RipDpiTestTags.OnboardingModeProxy),
        )
    }
}

@Composable
internal fun OnboardingPersonaSelectionContent(
    selectedPersona: String,
    onPersonaSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    Column(
        modifier = modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        val persona = OnboardingPersona.fromId(selectedPersona)
        OnboardingOptionCard(
            title = stringResource(R.string.persona_guided),
            description = stringResource(R.string.onboarding_persona_guided_body),
            badgeText = stringResource(R.string.onboarding_badge_recommended),
            selected = persona == OnboardingPersona.Guided,
            onClick = { onPersonaSelected(OnboardingPersona.Guided.id) },
            modifier = Modifier.ripDpiTestTag(RipDpiTestTags.OnboardingPersonaGuided),
        )
        OnboardingOptionCard(
            title = stringResource(R.string.persona_advanced),
            description = stringResource(R.string.onboarding_persona_advanced_body),
            selected = persona == OnboardingPersona.Advanced,
            onClick = { onPersonaSelected(OnboardingPersona.Advanced.id) },
            modifier = Modifier.ripDpiTestTag(RipDpiTestTags.OnboardingPersonaAdvanced),
        )
    }
}

@Composable
internal fun OnboardingModeValidationContent(
    uiState: OnboardingUiState,
    onAcceptSuggestedMode: () -> Unit,
    onChangeDns: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    val state = uiState.validationState

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .ripDpiTestTag(RipDpiTestTags.OnboardingValidationStatus),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        OnboardingValidationStatusBlock(
            state = state,
            selectedMode = uiState.selectedMode,
            notificationsNoteVisible = uiState.notificationsNoteVisible,
            presetApplied = uiState.presetApplied,
        )

        if (state !is OnboardingValidationState.Success) {
            OnboardingValidationChecklist(
                mode = uiState.selectedMode,
                state = state,
            )
        }

        OnboardingValidationContentActions(
            state = state,
            onAcceptSuggestedMode = onAcceptSuggestedMode,
            onChangeDns = onChangeDns,
            onFinish = onFinish,
        )
    }
}

@Composable
private fun OnboardingValidationStatusBlock(
    state: OnboardingValidationState,
    selectedMode: Mode,
    notificationsNoteVisible: Boolean,
    presetApplied: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val spacing = RipDpiThemeTokens.spacing

    when (state) {
        OnboardingValidationState.Idle -> {
            OnboardingTestIdleNotes(selectedMode, notificationsNoteVisible, presetApplied, modifier)
        }

        is OnboardingValidationState.Success -> {
            OnboardingValidationSuccessRoute(
                mode = state.mode,
                dnsSummary = state.dnsSummary,
                modifier = modifier,
            )
        }

        is OnboardingValidationState.Failed -> {
            val message =
                if (state.recoveryKind == OnboardingValidationRecoveryKind.REQUEST_VPN_PERMISSION) {
                    stringResource(
                        if (presetApplied) {
                            R.string.onboarding_test_permission_preset
                        } else {
                            R.string.onboarding_test_failed_permission
                        },
                    )
                } else if (state.recoveryKind == OnboardingValidationRecoveryKind.REQUEST_NOTIFICATIONS) {
                    state.reason
                } else {
                    stringResource(R.string.onboarding_validation_failed, state.reason)
                }
            WarningBanner(
                title = stringResource(R.string.onboarding_test_failed_title),
                message = message,
                tone = WarningBannerTone.Error,
                modifier =
                    modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        OnboardingValidationState.RequestingVpnConsent -> {
            Text(
                text = stringResource(R.string.onboarding_test_state_permission),
                style = type.introBody,
                color = colors.mutedForeground,
                modifier =
                    modifier
                        .fillMaxWidth(),
            )
        }

        OnboardingValidationState.RequestingNotifications,
        is OnboardingValidationState.StartingMode,
        is OnboardingValidationState.CheckingDns,
        is OnboardingValidationState.RunningTrafficCheck,
        -> {
            // Status surfaced through the checklist active row; keep the status tag present.
            Spacer(
                modifier =
                    modifier
                        .height(spacing.xs),
            )
        }
    }
}

/** Each note explains what Start test does before a system dialog can appear, in the order of the dialogs. */
@Composable
private fun OnboardingTestIdleNotes(
    selectedMode: Mode,
    notificationsNoteVisible: Boolean,
    presetApplied: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
        if (notificationsNoteVisible) {
            OnboardingNote(
                icon = RipDpiIcons.Info,
                titleRes = R.string.permissions_notifications_title,
                bodyRes = R.string.onboarding_test_notification_note,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.OnboardingNotificationNote),
            )
        }
        when (selectedMode) {
            Mode.VPN -> {
                OnboardingNote(
                    icon = RipDpiIcons.Lock,
                    titleRes = R.string.onboarding_test_permission_card_title,
                    // A preset can carry remote servers, so its note makes no claim about them.
                    bodyRes =
                        if (presetApplied) {
                            R.string.onboarding_test_permission_preset
                        } else {
                            R.string.onboarding_test_permission_note
                        },
                )
            }

            Mode.Proxy -> {
                OnboardingNote(
                    icon = RipDpiIcons.Info,
                    titleRes = R.string.onboarding_test_proxy_card_title,
                    bodyRes = R.string.onboarding_test_proxy_note,
                    modifier = Modifier.ripDpiTestTag(RipDpiTestTags.OnboardingProxyNote),
                )
            }
        }
    }
}

/** What now runs: the header says connected, this says how. TalkBack hears both through the live region. */
@Composable
private fun OnboardingValidationSuccessRoute(
    mode: Mode,
    dnsSummary: String,
    modifier: Modifier = Modifier,
) {
    val modeTitle =
        stringResource(
            when (mode) {
                Mode.VPN -> R.string.status_mode_vpn
                Mode.Proxy -> R.string.status_mode_proxy
            },
        )
    val route = "$modeTitle · $dnsSummary"
    val announcement = "${stringResource(R.string.vpn_connected)}. $route"
    Text(
        text = route,
        style = RipDpiThemeTokens.type.introBody,
        color = RipDpiThemeTokens.colors.mutedForeground,
        textAlign = TextAlign.Center,
        modifier =
            modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = announcement
                    liveRegion = LiveRegionMode.Polite
                },
    )
}

private enum class OnboardingRowStatus { Pending, Active, Complete, Failed }

@Composable
private fun OnboardingValidationChecklist(
    mode: Mode,
    state: OnboardingValidationState,
    modifier: Modifier = Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        OnboardingChecklistRow(
            stepNumber = 1,
            label =
                stringResource(
                    when (mode) {
                        Mode.VPN -> R.string.onboarding_test_step_tunnel_vpn
                        Mode.Proxy -> R.string.onboarding_test_step_tunnel_proxy
                    },
                ),
            status = tunnelRowStatus(state),
        )
        OnboardingChecklistRow(
            stepNumber = 2,
            label = stringResource(R.string.onboarding_test_step_dns),
            status = dnsRowStatus(state),
        )
        OnboardingChecklistRow(
            stepNumber = 3,
            label = stringResource(R.string.onboarding_test_step_connectivity),
            status = connectivityRowStatus(state),
        )
    }
}

@Composable
private fun OnboardingChecklistRow(
    stepNumber: Int,
    label: String,
    status: OnboardingRowStatus,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val spacing = RipDpiThemeTokens.spacing
    val stateDescriptionText =
        stringResource(
            when (status) {
                OnboardingRowStatus.Pending -> R.string.onboarding_test_row_state_pending
                OnboardingRowStatus.Active -> R.string.onboarding_test_row_state_active
                OnboardingRowStatus.Complete -> R.string.onboarding_test_row_state_done
                OnboardingRowStatus.Failed -> R.string.onboarding_test_row_state_failed
            },
        )
    // Only the in-progress row announces; terminal Success/Failed outcomes are announced by the
    // status block above the checklist, avoiding duplicate/overlapping TalkBack announcements.
    val changing = status == OnboardingRowStatus.Active

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .semantics {
                    stateDescription = stateDescriptionText
                    if (changing) {
                        liveRegion = LiveRegionMode.Polite
                    }
                },
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OnboardingChecklistMarker(status = status, stepNumber = stepNumber)
        Text(
            text = label,
            style = if (status == OnboardingRowStatus.Pending) type.body else type.bodyEmphasis,
            color =
                when (status) {
                    OnboardingRowStatus.Failed -> colors.destructive
                    else -> colors.foreground
                },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun OnboardingValidationContentActions(
    state: OnboardingValidationState,
    onAcceptSuggestedMode: () -> Unit,
    onChangeDns: () -> Unit,
    onFinish: () -> Unit,
) {
    val spacing = RipDpiThemeTokens.spacing
    when (state) {
        is OnboardingValidationState.Success -> {}

        is OnboardingValidationState.Failed -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                if (state.failedStep == OnboardingValidationStep.Dns) {
                    RipDpiButton(
                        text = stringResource(R.string.onboarding_test_change_dns),
                        onClick = onChangeDns,
                        variant = RipDpiButtonVariant.Outline,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .ripDpiTestTag(RipDpiTestTags.OnboardingChangeDns),
                    )
                }
                state.suggestedMode?.let { suggestedMode ->
                    RipDpiButton(
                        text =
                            stringResource(
                                when (suggestedMode) {
                                    Mode.VPN -> R.string.onboarding_test_use_vpn
                                    Mode.Proxy -> R.string.onboarding_test_use_proxy
                                },
                            ),
                        onClick = onAcceptSuggestedMode,
                        variant = RipDpiButtonVariant.Outline,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .ripDpiTestTag(RipDpiTestTags.OnboardingSwitchSuggestedMode),
                    )
                }
                RipDpiButton(
                    text = stringResource(R.string.onboarding_test_finish_without),
                    onClick = onFinish,
                    variant = RipDpiButtonVariant.Outline,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .ripDpiTestTag(RipDpiTestTags.OnboardingFinishAnyway),
                )
            }
        }

        else -> {}
    }
}

/** Leading status glyph for a checklist row: spinner (active), check (done), x (failed), or number. */
@Composable
private fun OnboardingChecklistMarker(
    status: OnboardingRowStatus,
    stepNumber: Int,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val components = RipDpiThemeTokens.components
    val stage =
        when (status) {
            OnboardingRowStatus.Pending -> RipDpiThemeTokens.stateRoles.actuatorStage.pending
            OnboardingRowStatus.Active -> RipDpiThemeTokens.stateRoles.actuatorStage.active
            OnboardingRowStatus.Complete -> RipDpiThemeTokens.stateRoles.actuatorStage.complete
            OnboardingRowStatus.Failed -> RipDpiThemeTokens.stateRoles.actuatorStage.failed
        }
    val stageStyle = RipDpiThemeTokens.state.actuator.resolveStage(stage)
    // Minimum, not fixed, size: the step number is in sp and must not clip at large font scales.
    Box(
        modifier =
            modifier
                .defaultMinSize(minWidth = RipDpiThemeTokens.spacing.xxxl, minHeight = RipDpiThemeTokens.spacing.xxxl)
                .clip(CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        when (status) {
            OnboardingRowStatus.Active -> {
                RipDpiSpinner(size = RipDpiSpinnerSize.Small)
            }

            OnboardingRowStatus.Complete -> {
                Icon(
                    imageVector = RipDpiIcons.Check,
                    contentDescription = null,
                    tint = stageStyle.content.takeIf { it != Color.Unspecified } ?: colors.foreground,
                    modifier = Modifier.size(components.inputs.chipIconSize),
                )
            }

            OnboardingRowStatus.Failed -> {
                Icon(
                    imageVector = RipDpiIcons.Close,
                    contentDescription = null,
                    tint = colors.destructive,
                    modifier = Modifier.size(components.inputs.chipIconSize),
                )
            }

            OnboardingRowStatus.Pending -> {
                Box(
                    modifier =
                        Modifier
                            .defaultMinSize(
                                minWidth = RipDpiThemeTokens.spacing.xxxl,
                                minHeight = RipDpiThemeTokens.spacing.xxxl,
                            ).ripDpiFeatureSurface(
                                shape = CircleShape,
                                border = stageStyle.border,
                                borderWidth = RipDpiThemeTokens.spacing.xs / 2,
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stepNumber.toString(),
                        style = type.body,
                        color = colors.foreground,
                    )
                }
            }
        }
    }
}

private fun tunnelRowStatus(state: OnboardingValidationState): OnboardingRowStatus =
    when (state) {
        OnboardingValidationState.Idle -> {
            OnboardingRowStatus.Pending
        }

        OnboardingValidationState.RequestingNotifications,
        OnboardingValidationState.RequestingVpnConsent,
        is OnboardingValidationState.StartingMode,
        -> {
            OnboardingRowStatus.Active
        }

        is OnboardingValidationState.CheckingDns,
        is OnboardingValidationState.RunningTrafficCheck,
        is OnboardingValidationState.Success,
        -> {
            OnboardingRowStatus.Complete
        }

        is OnboardingValidationState.Failed -> {
            // A failure with no step, such as a denied permission, stopped before the tunnel started.
            if (state.failedStep == OnboardingValidationStep.Tunnel || state.failedStep == null) {
                OnboardingRowStatus.Failed
            } else {
                OnboardingRowStatus.Complete
            }
        }
    }

private fun dnsRowStatus(state: OnboardingValidationState): OnboardingRowStatus =
    when (state) {
        OnboardingValidationState.Idle,
        OnboardingValidationState.RequestingNotifications,
        OnboardingValidationState.RequestingVpnConsent,
        is OnboardingValidationState.StartingMode,
        -> {
            OnboardingRowStatus.Pending
        }

        is OnboardingValidationState.CheckingDns -> {
            OnboardingRowStatus.Active
        }

        is OnboardingValidationState.RunningTrafficCheck,
        is OnboardingValidationState.Success,
        -> {
            OnboardingRowStatus.Complete
        }

        is OnboardingValidationState.Failed -> {
            when (state.failedStep) {
                OnboardingValidationStep.Dns -> OnboardingRowStatus.Failed
                OnboardingValidationStep.Connectivity, OnboardingValidationStep.Volume -> OnboardingRowStatus.Complete
                else -> OnboardingRowStatus.Pending
            }
        }
    }

private fun connectivityRowStatus(state: OnboardingValidationState): OnboardingRowStatus =
    when (state) {
        OnboardingValidationState.Idle,
        OnboardingValidationState.RequestingNotifications,
        OnboardingValidationState.RequestingVpnConsent,
        is OnboardingValidationState.StartingMode,
        is OnboardingValidationState.CheckingDns,
        -> {
            OnboardingRowStatus.Pending
        }

        is OnboardingValidationState.RunningTrafficCheck -> {
            OnboardingRowStatus.Active
        }

        is OnboardingValidationState.Success -> {
            OnboardingRowStatus.Complete
        }

        is OnboardingValidationState.Failed -> {
            if (state.failedStep == OnboardingValidationStep.Connectivity ||
                state.failedStep == OnboardingValidationStep.Volume
            ) {
                OnboardingRowStatus.Failed
            } else {
                OnboardingRowStatus.Pending
            }
        }
    }
