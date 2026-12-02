package com.poyka.ripdpi.ui.components.buttons

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.ui.components.foundation.RipDpiComponentPreview
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.ripDpiClickable
import com.poyka.ripdpi.ui.components.foundation.ripDpiFocusRing
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

/**
 * Low-emphasis text-only action: no container, no border, no button padding.
 *
 * [RipDpiButton] owns the cases that need button chrome; this owns the cases that read as a
 * link -- "Skip", "Finish anyway", inline dismissals. Both route through `ripDpiClickable`, so
 * haptics, focus and the minimum touch target stay identical.
 *
 * The caller supplies [textStyle] and [color] because a text action inherits the tone of the
 * surface it sits on rather than carrying a variant palette of its own.
 */
@Composable
fun RipDpiTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textStyle: TextStyle? = null,
    color: Color = Color.Unspecified,
    enabled: Boolean = true,
    minHeight: Dp? = null,
    hapticFeedback: RipDpiHapticFeedback = RipDpiHapticFeedback.Action,
    contentAlignment: Alignment = Alignment.Center,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val resolvedColor = if (color == Color.Unspecified) colors.mutedForeground else color
    val actionMinHeight = RipDpiThemeTokens.components.buttons.minHeight
    val source = remember { MutableInteractionSource() }
    val sized =
        modifier
            .heightIn(min = maxOf(minHeight ?: actionMinHeight, actionMinHeight))
            .ripDpiFocusRing(source, RipDpiThemeTokens.shapes.lg, Color.Transparent, ink = resolvedColor)
    Box(
        modifier =
            sized.ripDpiClickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = source,
                hapticFeedback = hapticFeedback,
                onClick = onClick,
            ),
        contentAlignment = contentAlignment,
    ) {
        // The inner inset keeps the 2dp focus ring, which sits inside the bounds, clear of the glyphs.
        Box(modifier = Modifier.padding(horizontal = RipDpiTextActionRingInset)) {
            Text(
                text = text,
                modifier = Modifier.width(IntrinsicSize.Max),
                style = textStyle ?: type.button,
                color = if (enabled) resolvedColor else colors.mutedForeground,
            )
        }
    }
}

/** Space between a text action's bounds and its label: the 2dp focus ring plus a gap. */
internal val RipDpiTextActionRingInset = 6.dp

@Preview(showBackground = true, name = "RipDpiTextAction (light)")
@Composable
private fun RipDpiTextActionLightPreview() {
    RipDpiComponentPreview {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
            RipDpiTextAction(text = "Skip", onClick = {})
            RipDpiTextAction(text = "Finish anyway", onClick = {}, color = RipDpiThemeTokens.colors.foreground)
            RipDpiTextAction(text = "Disabled", onClick = {}, enabled = false)
        }
    }
}

@Preview(showBackground = true, name = "RipDpiTextAction (dark)")
@Composable
private fun RipDpiTextActionDarkPreview() {
    RipDpiComponentPreview(themePreference = "dark") {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
            RipDpiTextAction(text = "Skip", onClick = {})
            RipDpiTextAction(text = "Disabled", onClick = {}, enabled = false)
        }
    }
}
