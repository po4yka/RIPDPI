@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class)

package com.poyka.ripdpi.ui.feature.home.actuator

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.style.CommonStyle
import androidx.compose.foundation.style.rememberUpdatedStyleState
import androidx.compose.foundation.style.styleResolver
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.ripDpiClickable
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIconSizes
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiActuatorStateRole
import com.poyka.ripdpi.ui.theme.state.RipDpiActuatorStateStyle
import com.poyka.ripdpi.ui.theme.style.actuatorFault
import com.poyka.ripdpi.ui.theme.style.rememberRipDpiStyleResolver
import com.poyka.ripdpi.ui.theme.style.ripDpiStyleAppearance

private const val StackedRouteFontScale = 1.5f

@Composable
internal fun ActuatorHeadline(
    state: StatusConnectionActuatorUiState,
    stateStyle: RipDpiActuatorStateStyle,
) {
    val spacing = RipDpiThemeTokens.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ConnectionStatusFeedback(status = state.status, tint = stateStyle.routeLabel)
            ActuatorStateText(state.statusDescription, stateStyle.routeLabel, Modifier.weight(1f))
        }
        if (LocalDensity.current.fontScale >= StackedRouteFontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                ActuatorRouteLabels(state)
            }
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                ActuatorRouteLabels(state)
            }
        }
    }
}

@Composable
private fun ActuatorStateText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val motion = RipDpiThemeTokens.motion
    val style = RipDpiThemeTokens.type.screenTitleEmphasis
    if (!motion.animationsEnabled) {
        Text(
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
            text = text,
            style = style,
            color = color,
        )
        return
    }
    AnimatedContent(
        targetState = text,
        modifier =
            modifier.clearAndSetSemantics {
                this.text = AnnotatedString(text)
                liveRegion = LiveRegionMode.Polite
            },
        transitionSpec = { motion.quickFadeContentTransform().using(null) },
        label = "Connection state text",
    ) { visible ->
        Text(text = visible, style = style, color = color)
    }
}

@Composable
private fun ActuatorRouteLabels(state: StatusConnectionActuatorUiState) {
    val type = RipDpiThemeTokens.type
    val stacked = LocalDensity.current.fontScale >= StackedRouteFontScale
    val labelModifier = if (stacked) Modifier.fillMaxWidth() else Modifier
    Text(
        modifier = labelModifier.ripDpiTestTag(RipDpiTestTags.ConnectionActuatorRouteLabel),
        text = state.routeLabel,
        style = type.secondaryBody,
        color = RipDpiThemeTokens.colors.mutedForeground,
    )
    if (!stacked) ActuatorRouteSeparator()
    Text(
        modifier = labelModifier.ripDpiTestTag(RipDpiTestTags.ConnectionActuatorTerminalLabel),
        text = state.trailingLabel,
        style = type.secondaryBody,
        color = RipDpiThemeTokens.colors.mutedForeground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ActuatorRouteSeparator() {
    Text(
        modifier = Modifier.clearAndSetSemantics {},
        text = "·",
        style = RipDpiThemeTokens.type.secondaryBody,
        color = RipDpiThemeTokens.colors.mutedForeground,
    )
}

@Composable
internal fun ActuatorIssueDetail(
    detail: String,
    stateStyle: RipDpiActuatorStateStyle,
    stateRole: RipDpiActuatorStateRole,
    icon: ImageVector,
    onCopy: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onDiagnose: (() -> Unit)? = null,
    onViewLog: (() -> Unit)? = null,
) {
    val spacing = RipDpiThemeTokens.spacing
    val shape = RipDpiThemeTokens.shapes.xs
    val copyLabel = stringResource(R.string.status_connection_actuator_fault_copy)
    val interactionSource = remember { MutableInteractionSource() }
    val resolver =
        rememberRipDpiStyleResolver(
            RipDpiThemeTokens.styles.actuatorFault(stateRole),
            CommonStyle,
            rememberUpdatedStyleState(interactionSource),
        )
    Column(modifier = modifier.fillMaxWidth()) {
        if (detail.isNotEmpty()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .ripDpiTestTag(RipDpiTestTags.ConnectionActuatorIssueDetail)
                        .styleResolver(resolver)
                        .clip(shape)
                        .then(
                            if (onCopy != null) {
                                Modifier.ripDpiClickable(
                                    role = Role.Button,
                                    onClickLabel = copyLabel,
                                    hapticFeedback = RipDpiHapticFeedback.Acknowledge,
                                    interactionSource = interactionSource,
                                    onClick = onCopy,
                                )
                            } else {
                                Modifier
                            },
                        ).ripDpiStyleAppearance(resolver, shape)
                        .padding(horizontal = spacing.sm, vertical = spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(RipDpiIconSizes.Small),
                    tint = stateStyle.railContent,
                )
                Spacer(modifier = Modifier.width(spacing.xs))
                Text(
                    modifier = Modifier.weight(1f),
                    text = detail,
                    style = RipDpiThemeTokens.type.caption,
                    color = stateStyle.railContent,
                )
            }
        }
        if (onDiagnose != null || onViewLog != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = spacing.sm),
                maxItemsInEachRow = if (LocalDensity.current.fontScale >= StackedRouteFontScale) 1 else 2,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                onDiagnose?.let {
                    RipDpiButton(
                        text = stringResource(R.string.status_connection_actuator_issue_diagnose),
                        modifier = Modifier.weight(1f).ripDpiTestTag(RipDpiTestTags.ConnectionActuatorIssueDiagnose),
                        variant = RipDpiButtonVariant.Outline,
                        wrapLabel = true,
                        onClick = it,
                    )
                }
                onViewLog?.let {
                    RipDpiButton(
                        text = stringResource(R.string.status_connection_actuator_issue_view_log),
                        modifier = Modifier.weight(1f).ripDpiTestTag(RipDpiTestTags.ConnectionActuatorIssueViewLog),
                        variant = RipDpiButtonVariant.Outline,
                        wrapLabel = true,
                        onClick = it,
                    )
                }
            }
        }
    }
}
