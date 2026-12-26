package com.poyka.ripdpi.ui.components.cards

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.ui.components.foundation.RipDpiComponentPreview
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiHapticPerformer
import com.poyka.ripdpi.ui.theme.RipDpiStroke
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant

private const val disabledAlpha = 0.38f

/** A tonal card nested in a tonal card steps one container up so the inner group stays visible. */
private val LocalTonalCardRadius = compositionLocalOf<Dp?> { null }

// Card elevation would add a tonal tint to a surface-colored container and drop the shadow while pressed or
// focused, so the role's shadow is drawn directly and stays the same in every state.
@Composable
private fun flatCardElevation() =
    CardDefaults.cardElevation(
        defaultElevation = 0.dp,
        pressedElevation = 0.dp,
        focusedElevation = 0.dp,
        hoveredElevation = 0.dp,
        draggedElevation = 0.dp,
        disabledElevation = 0.dp,
    )

/**
 * Material 3 [Card] drawn with the RDS surface role of the variant. Without a [variant] a card with its own [onClick]
 * is outlined, because an outline marks an interactive card, and any other card is tonal.
 */
@Composable
fun RipDpiCard(
    modifier: Modifier = Modifier,
    variant: RipDpiCardVariant? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    paddingValues: PaddingValues = PaddingValues(RipDpiThemeTokens.layout.cardPadding),
    contentGap: Dp = RipDpiThemeTokens.spacing.sm,
    // Animate size changes inside the card. A caller's animateContentSize() clips to the
    // rectangular bounds and cuts the rounded shadow into a square band.
    animateContentSize: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val innerRadius = LocalTonalCardRadius.current
    val radius = innerRadius ?: RipDpiThemeTokens.components.shapes.controlCornerRadius
    val shape = RoundedCornerShape(radius)
    val resolvedVariant = variant ?: if (onClick != null) RipDpiCardVariant.Outlined else RipDpiCardVariant.Tonal
    val surfaceStyle =
        RipDpiThemeTokens.surfaces.resolve(
            RipDpiThemeTokens.surfaceRoles.cards.fromVariant(resolvedVariant),
        )
    val nestedTonal = resolvedVariant == RipDpiCardVariant.Tonal && innerRadius != null
    val container = if (nestedTonal) RipDpiThemeTokens.colors.muted else surfaceStyle.container
    val colors =
        CardDefaults.cardColors(
            containerColor = container,
            contentColor = surfaceStyle.content,
            disabledContainerColor = container,
            disabledContentColor = surfaceStyle.content,
        )
    val border =
        if (surfaceStyle.border == Color.Transparent) null else BorderStroke(RipDpiStroke.Thin, surfaceStyle.border)
    val elevation = flatCardElevation()
    val cardModifier =
        modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else disabledAlpha)
            .shadow(surfaceStyle.shadowElevation, shape, clip = false)
    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (animateContentSize) {
                            Modifier.animateContentSize(animationSpec = RipDpiThemeTokens.motion.stateTween())
                        } else {
                            Modifier
                        },
                    ).padding(paddingValues),
            verticalArrangement = Arrangement.spacedBy(contentGap),
        ) {
            if (resolvedVariant == RipDpiCardVariant.Tonal) {
                val inset = paddingValues.calculateStartPadding(LocalLayoutDirection.current)
                CompositionLocalProvider(LocalTonalCardRadius provides (radius - inset).coerceAtLeast(0.dp)) {
                    content()
                }
            } else {
                content()
            }
        }
    }
    if (onClick != null) {
        val performHaptic = rememberRipDpiHapticPerformer()
        Card(
            onClick = {
                performHaptic(RipDpiHapticFeedback.Action)
                onClick()
            },
            modifier = cardModifier.semantics { role = Role.Button },
            enabled = enabled,
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border,
            content = cardContent,
        )
    } else {
        Card(
            modifier = cardModifier,
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border,
            content = cardContent,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun RipDpiCardPreview() {
    RipDpiComponentPreview {
        RipDpiCard(variant = RipDpiCardVariant.Outlined) {
            Text(
                text = "Outlined card",
                style = RipDpiThemeTokens.type.bodyEmphasis,
                color = RipDpiThemeTokens.colors.foreground,
            )
            Text(
                text = "Designed for monochrome list blocks and grouped controls.",
                style = RipDpiThemeTokens.type.secondaryBody,
                color = RipDpiThemeTokens.colors.mutedForeground,
            )
        }
        RipDpiCard(variant = RipDpiCardVariant.Tonal) {
            Text(
                text = "Tonal card",
                style = RipDpiThemeTokens.type.bodyEmphasis,
                color = RipDpiThemeTokens.colors.foreground,
            )
            Text(
                text = "Use for inline groups and selected settings content.",
                style = RipDpiThemeTokens.type.secondaryBody,
                color = RipDpiThemeTokens.colors.mutedForeground,
            )
        }
        RipDpiCard(variant = RipDpiCardVariant.Elevated) {
            Text(
                text = "Elevated card",
                style = RipDpiThemeTokens.type.bodyEmphasis,
                color = RipDpiThemeTokens.colors.foreground,
            )
            Text(
                text = "Use for dialogs, sheets, or higher-priority content.",
                style = RipDpiThemeTokens.type.secondaryBody,
                color = RipDpiThemeTokens.colors.mutedForeground,
            )
        }
    }
}
