package com.poyka.ripdpi.ui.components.feedback

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiIconButton
import com.poyka.ripdpi.ui.components.foundation.RipDpiComponentPreview
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.distinctFrom
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiHapticPerformer
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIconSizes
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiStroke
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiBannerStateStyle
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone

@Composable
fun WarningBanner(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    tone: WarningBannerTone = WarningBannerTone.Warning,
    icon: ImageVector? = null,
    // When true (status changes, errors), the banner is a Polite live region and is auto-announced by
    // TalkBack. Set false for static, always-present informational notices so they are read on focus
    // only and not re-announced on every recomposition.
    announce: Boolean = true,
    onClick: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val state = RipDpiThemeTokens.state.banner.resolve(RipDpiThemeTokens.stateRoles.banner.fromTone(tone))
    val resolvedIcon = icon ?: defaultWarningBannerIcon(tone)
    val baseModifier =
        modifier
            .fillMaxWidth()
            .ripDpiTestTag(testTag)
    val surfaceModifier =
        if (announce) {
            baseModifier.semantics { liveRegion = LiveRegionMode.Polite }
        } else {
            baseModifier
        }

    val content: @Composable ColumnScope.() -> Unit = {
        WarningBannerContent(
            title = title,
            message = message.distinctFrom(title),
            icon = resolvedIcon,
            state = state,
            onDismiss = onDismiss,
        )
    }
    val shape = RipDpiThemeTokens.shapes.xl
    val colors = CardDefaults.cardColors(containerColor = state.container, contentColor = state.title)
    // The banner role is flat; zero every state so hover and drag add no tonal tint.
    val elevation =
        CardDefaults.cardElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            draggedElevation = 0.dp,
            disabledElevation = 0.dp,
        )
    val border = BorderStroke(RipDpiStroke.Thin, state.border)
    if (onClick != null) {
        val performHaptic = rememberRipDpiHapticPerformer()
        Card(
            onClick = {
                performHaptic(RipDpiHapticFeedback.Action)
                onClick()
            },
            modifier = surfaceModifier.semantics { role = Role.Button },
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border,
            content = content,
        )
    } else {
        Card(
            modifier = surfaceModifier,
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border,
            content = content,
        )
    }
}

@Composable
private fun WarningBannerContent(
    title: String,
    message: String?,
    icon: ImageVector,
    state: RipDpiBannerStateStyle,
    onDismiss: (() -> Unit)? = null,
) {
    val components = RipDpiThemeTokens.components
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val wordMinWidth =
        maxOf(
            measurer
                .measure(AnnotatedString(title), style = type.bodyEmphasis.copy(hyphens = Hyphens.None))
                .multiParagraph.minIntrinsicWidth,
            message?.let {
                measurer
                    .measure(AnnotatedString(it), style = type.secondaryBody.copy(hyphens = Hyphens.None))
                    .multiParagraph.minIntrinsicWidth
            } ?: 0f,
        )
    val reservedWidth =
        components.feedback.decorativeBadgeSize + spacing.md +
            if (onDismiss != null) components.buttons.iconButtonSize + spacing.md else 0.dp

    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = layout.cardPadding, vertical = spacing.lg),
    ) {
        // Move the controls above the text before they force a word to break.
        if (with(density) { wordMinWidth.toDp() } > maxWidth - reservedWidth) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WarningBannerLeadingIcon(icon, state)
                    WarningBannerDismissButton(onDismiss, state)
                }
                WarningBannerText(title, message, state)
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                verticalAlignment = Alignment.Top,
            ) {
                WarningBannerLeadingIcon(icon, state)
                WarningBannerText(title, message, state, Modifier.weight(1f))
                WarningBannerDismissButton(onDismiss, state)
            }
        }
    }
}

@Composable
private fun WarningBannerLeadingIcon(
    icon: ImageVector,
    state: RipDpiBannerStateStyle,
) {
    Box(
        modifier =
            Modifier
                .size(RipDpiThemeTokens.components.feedback.decorativeBadgeSize)
                .background(state.iconContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = state.icon, modifier = Modifier.size(RipDpiIconSizes.Large))
    }
}

@Composable
private fun WarningBannerText(
    title: String,
    message: String?,
    state: RipDpiBannerStateStyle,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.xs)) {
        Text(title, Modifier.fillMaxWidth(), style = RipDpiThemeTokens.type.bodyEmphasis, color = state.title)
        message?.let {
            Text(it, Modifier.fillMaxWidth(), style = RipDpiThemeTokens.type.secondaryBody, color = state.message)
        }
    }
}

@Composable
private fun WarningBannerDismissButton(
    onDismiss: (() -> Unit)?,
    state: RipDpiBannerStateStyle,
) {
    if (onDismiss == null) return
    RipDpiIconButton(
        icon = RipDpiIcons.Close,
        contentDescription = stringResource(R.string.action_dismiss),
        onClick = onDismiss,
        modifier = Modifier.ripDpiTestTag(RipDpiTestTags.WarningBannerDismiss),
        tint = state.title,
    )
}

private fun defaultWarningBannerIcon(tone: WarningBannerTone): ImageVector =
    when (tone) {
        WarningBannerTone.Warning -> RipDpiIcons.Warning
        WarningBannerTone.Error -> RipDpiIcons.Error
        WarningBannerTone.Info -> RipDpiIcons.Info
        WarningBannerTone.Restricted -> RipDpiIcons.Lock
    }

@Preview(showBackground = true)
@Composable
private fun WarningBannerPreview() {
    RipDpiComponentPreview {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            WarningBanner(
                title = "Validation warning",
                message = "Double-check the current values before saving the preset.",
                tone = WarningBannerTone.Warning,
            )
            WarningBanner(
                title = "Connection failed",
                message = "The service stopped before the tunnel could be established.",
                tone = WarningBannerTone.Error,
            )
            WarningBanner(
                title = "Manual step required",
                message = "VPN permission must be granted before the service can start.",
                tone = WarningBannerTone.Info,
            )
            WarningBanner(
                title = "Feature unavailable",
                message = "This control only applies when command-line mode is enabled.",
                tone = WarningBannerTone.Restricted,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WarningBannerWithDismissPreview() {
    RipDpiComponentPreview {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            WarningBanner(
                title = "Battery optimization",
                message = "Allow RIPDPI to ignore battery optimization.",
                tone = WarningBannerTone.Warning,
                onDismiss = {},
            )
            WarningBanner(
                title = "Background activity",
                message = "Some devices add extra background limits.",
                tone = WarningBannerTone.Info,
                onDismiss = {},
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun WarningBannerDarkPreview() {
    RipDpiComponentPreview(themePreference = "dark") {
        Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
            WarningBanner(
                title = "Validation warning",
                message = "Double-check the current values before saving the preset.",
                tone = WarningBannerTone.Warning,
            )
            WarningBanner(
                title = "Connection failed",
                message = "The service stopped before the tunnel could be established.",
                tone = WarningBannerTone.Error,
            )
            WarningBanner(
                title = "Manual step required",
                message = "VPN permission must be granted before the service can start.",
                tone = WarningBannerTone.Info,
            )
            WarningBanner(
                title = "Feature unavailable",
                message = "This control only applies when command-line mode is enabled.",
                tone = WarningBannerTone.Restricted,
            )
        }
    }
}
