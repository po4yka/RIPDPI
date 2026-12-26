package com.poyka.ripdpi.ui.components.buttons

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.foundation.RipDpiComponentPreview
import com.poyka.ripdpi.ui.components.foundation.RipDpiControlDensity
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiHapticPerformer
import com.poyka.ripdpi.ui.components.foundation.ripDpiFocusRing
import com.poyka.ripdpi.ui.components.indicators.RipDpiStaticCircularProgressIndicator
import com.poyka.ripdpi.ui.theme.RipDpiIconSizes
import com.poyka.ripdpi.ui.theme.RipDpiStroke
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

// Material outlines a disabled button with onSurface at 12%.
private const val DisabledBorderAlpha = 0.12f

enum class RipDpiButtonVariant {
    Primary,
    Secondary,
    Outline,
    Ghost,
    Destructive,

    /** Destructive-colored text on no container, for the confirm action of an end-aligned dialog row. */
    DestructiveGhost,
}

/**
 * Action button on Material 3: Primary and Destructive render [Button], Secondary renders
 * [FilledTonalButton], Outline renders [OutlinedButton], and Ghost renders [TextButton]. Primary
 * keeps the RDS ink fill. A loading button is disabled and reports a busy state description.
 */
@Suppress("LongMethod")
@Composable
fun RipDpiButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: RipDpiButtonVariant = RipDpiButtonVariant.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    density: RipDpiControlDensity = RipDpiControlDensity.Default,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    interactionSource: MutableInteractionSource? = null,
    hapticFeedback: RipDpiHapticFeedback = RipDpiHapticFeedback.Action,
    wrapLabel: Boolean = true,
) {
    val components = RipDpiThemeTokens.components
    val motion = RipDpiThemeTokens.motion
    val inspectionMode = LocalInspectionMode.current
    val loadingStateDescription = stringResource(R.string.cd_loading)
    val performHaptic = rememberRipDpiHapticPerformer()
    val buttons = components.buttons
    val compact = density == RipDpiControlDensity.Compact
    val iconInset = buttons.horizontalPadding - buttons.focusedHorizontalPaddingOffset
    val contentPadding =
        PaddingValues(
            start = if (compact || leadingIcon != null || loading) iconInset else buttons.horizontalPadding,
            end = if (compact || trailingIcon != null) iconInset else buttons.horizontalPadding,
            top = buttons.verticalPadding,
            bottom = buttons.verticalPadding,
        )
    val shape = RoundedCornerShape(components.shapes.controlCornerRadius)
    val focusSource = interactionSource ?: remember { MutableInteractionSource() }
    val buttonColors = ripDpiButtonColors(variant)
    val buttonModifier =
        modifier
            .defaultMinSize(minHeight = components.buttons.minHeight)
            .ripDpiFocusRing(focusSource, shape, buttonColors.containerColor)
            .semantics {
                // Without this a screen reader hears the button go from enabled to disabled and
                // cannot tell "busy" from "unavailable".
                if (loading) {
                    stateDescription = loadingStateDescription
                }
            }
    val isInteractive = enabled && !loading
    val handleClick = {
        performHaptic(hapticFeedback)
        onClick()
    }
    val content: @Composable RowScope.() -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(components.buttons.iconGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val contentColor = LocalContentColor.current
            if (loading || leadingIcon != null) {
                Box(modifier = Modifier.size(RipDpiIconSizes.Default), contentAlignment = Alignment.Center) {
                    AnimatedContent(
                        targetState = loading,
                        transitionSpec = { motion.quickContentTransform() },
                        label = "buttonLeadingContent",
                    ) { isLoading ->
                        if (isLoading) {
                            ButtonLoadingIndicator(contentColor, inspectionMode)
                        } else {
                            leadingIcon?.let {
                                RipDpiButtonIcon(
                                    icon = it,
                                    tint = contentColor,
                                    size = RipDpiIconSizes.Default,
                                )
                            }
                        }
                    }
                }
            }

            ButtonLabel(text, wrapLabel)

            if (trailingIcon != null) {
                Box(modifier = Modifier.size(RipDpiIconSizes.Default), contentAlignment = Alignment.Center) {
                    AnimatedContent(
                        targetState = loading,
                        transitionSpec = { motion.quickFadeContentTransform() },
                        label = "buttonTrailingContent",
                    ) { isLoading ->
                        if (!isLoading) {
                            RipDpiButtonIcon(icon = trailingIcon, tint = contentColor, size = RipDpiIconSizes.Default)
                        }
                    }
                }
            }
        }
    }

    when (variant) {
        RipDpiButtonVariant.Primary,
        RipDpiButtonVariant.Destructive,
        -> {
            Button(
                onClick = handleClick,
                modifier = buttonModifier,
                enabled = isInteractive,
                shape = shape,
                colors = buttonColors,
                contentPadding = contentPadding,
                interactionSource = focusSource,
                content = content,
            )
        }

        RipDpiButtonVariant.Secondary -> {
            FilledTonalButton(
                onClick = handleClick,
                modifier = buttonModifier,
                enabled = isInteractive,
                shape = shape,
                colors = buttonColors,
                contentPadding = contentPadding,
                interactionSource = focusSource,
                content = content,
            )
        }

        RipDpiButtonVariant.Outline -> {
            OutlinedButton(
                onClick = handleClick,
                modifier = buttonModifier,
                enabled = isInteractive,
                shape = shape,
                colors = buttonColors,
                border = outlineButtonBorder(isInteractive),
                contentPadding = contentPadding,
                interactionSource = focusSource,
                content = content,
            )
        }

        RipDpiButtonVariant.Ghost,
        RipDpiButtonVariant.DestructiveGhost,
        -> {
            TextButton(
                onClick = handleClick,
                modifier = buttonModifier,
                enabled = isInteractive,
                shape = shape,
                colors = buttonColors,
                contentPadding = contentPadding,
                interactionSource = focusSource,
                content = content,
            )
        }
    }
}

@Composable
private fun RowScope.ButtonLabel(
    text: String,
    wrapLabel: Boolean,
) {
    Text(
        text = text,
        style = RipDpiThemeTokens.type.button,
        maxLines = if (wrapLabel) Int.MAX_VALUE else 1,
        overflow = if (wrapLabel) TextOverflow.Clip else TextOverflow.Ellipsis,
        textAlign = if (wrapLabel) TextAlign.Center else null,
        modifier =
            (if (wrapLabel) Modifier.weight(1f, fill = false) else Modifier).width(IntrinsicSize.Max),
    )
}

/** Maps RDS roles into Material button colors; disabled and loading share the muted palette. */
@Composable
internal fun ripDpiButtonColors(variant: RipDpiButtonVariant): ButtonColors {
    val colors = RipDpiThemeTokens.colors
    return when (variant) {
        RipDpiButtonVariant.Primary -> {
            ButtonDefaults.buttonColors(
                containerColor = colors.primaryAction,
                contentColor = colors.primaryActionForeground,
                disabledContainerColor = colors.border,
                disabledContentColor = colors.mutedForeground,
            )
        }

        RipDpiButtonVariant.Destructive -> {
            ButtonDefaults.buttonColors(
                containerColor = colors.destructive,
                contentColor = colors.destructiveForeground,
                disabledContainerColor = colors.border,
                disabledContentColor = colors.mutedForeground,
            )
        }

        RipDpiButtonVariant.Secondary -> {
            ButtonDefaults.filledTonalButtonColors(
                disabledContainerColor = colors.border,
                disabledContentColor = colors.mutedForeground,
            )
        }

        RipDpiButtonVariant.DestructiveGhost -> {
            ButtonDefaults.textButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.destructive,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = colors.mutedForeground,
            )
        }

        RipDpiButtonVariant.Outline,
        RipDpiButtonVariant.Ghost,
        -> {
            ButtonDefaults.textButtonColors(
                containerColor = Color.Transparent,
                contentColor = colors.foreground,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = colors.mutedForeground,
            )
        }
    }
}

internal fun shouldUseStaticButtonLoadingIndicator(
    isInspectionMode: Boolean,
    allowsInfiniteMotion: Boolean,
): Boolean = isInspectionMode || !allowsInfiniteMotion

@Composable
private fun outlineButtonBorder(enabled: Boolean): BorderStroke {
    val colors = RipDpiThemeTokens.colors
    return BorderStroke(
        RipDpiStroke.Thin,
        if (enabled) colors.outline else colors.foreground.copy(alpha = DisabledBorderAlpha),
    )
}

@Composable
private fun ButtonLoadingIndicator(
    color: Color,
    inspectionMode: Boolean,
) {
    if (shouldUseStaticButtonLoadingIndicator(inspectionMode, RipDpiThemeTokens.motion.allowsInfiniteMotion)) {
        RipDpiStaticCircularProgressIndicator(
            modifier = Modifier.size(RipDpiIconSizes.Small),
            color = color,
            trackColor = RipDpiThemeTokens.colors.muted,
            strokeWidth = RipDpiStroke.Thick,
        )
    } else {
        CircularProgressIndicator(
            modifier = Modifier.size(RipDpiIconSizes.Small),
            color = color,
            strokeWidth = RipDpiStroke.Thick,
        )
    }
}

@Composable
private fun RipDpiButtonIcon(
    icon: ImageVector,
    tint: Color,
    size: Dp,
) {
    androidx.compose.material3.Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size),
    )
}

@Preview(showBackground = true)
@Composable
private fun RipDpiButtonLightPreview() {
    RipDpiComponentPreview {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            RipDpiButton(text = "Connect", onClick = {})
            RipDpiButton(text = "Connect", onClick = {}, enabled = false)
            Row(horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
                RipDpiButton(text = "Secondary", onClick = {}, variant = RipDpiButtonVariant.Secondary)
                RipDpiButton(text = "Outline", onClick = {}, variant = RipDpiButtonVariant.Outline)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
                RipDpiButton(text = "Ghost", onClick = {}, variant = RipDpiButtonVariant.Ghost)
                RipDpiButton(text = "Reset", onClick = {}, variant = RipDpiButtonVariant.Destructive)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RipDpiButtonDarkPreview() {
    RipDpiComponentPreview(themePreference = "dark") {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            RipDpiButton(text = "Connect", onClick = {})
            RipDpiButton(text = "Connecting", onClick = {}, loading = true)
            Row(horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
                RipDpiButton(text = "Cancel", onClick = {}, variant = RipDpiButtonVariant.Outline)
                RipDpiButton(text = "Reset", onClick = {}, variant = RipDpiButtonVariant.Destructive)
            }
        }
    }
}
