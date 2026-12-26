package com.poyka.ripdpi.ui.components.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.ui.theme.DefaultRipDpiSpacing
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.RipDpiWidthClass

@Immutable
internal data class RipDpiIntroScaffoldMetrics(
    val topActionRowHeight: Dp = 48.dp,
    val illustrationSize: Dp = 80.dp,
    val illustrationCornerRadius: Dp = 16.dp,
    val illustrationBorderWidth: Dp = 1.5.dp,
    val illustrationIconSize: Dp = 32.dp,
    val illustrationIconStrokeWidth: Dp = 2.dp,
    val illustrationToTitleGap: Dp = DefaultRipDpiSpacing.xl,
    val titleToBodyGap: Dp = DefaultRipDpiSpacing.lg,
    val bodyToContentGap: Dp = DefaultRipDpiSpacing.xl,
    // Vertical gap between a setup page's header (title/subtitle) and its content block.
    val setupHeaderToContentGap: Dp = DefaultRipDpiSpacing.lg,
    val titleHorizontalPadding: Dp = DefaultRipDpiSpacing.md,
    val bodyHorizontalPadding: Dp = DefaultRipDpiSpacing.md,
    // Max width of the two-column guarantee grid on the intro page. Caps the grid below the page
    // width so the two weight(1f) columns ("Privacy" / "On your device") narrow and sit close
    // together as one block, instead of being pushed apart by full-width weight distribution. The
    // grid is centered within the page by its parent's CenterHorizontally alignment.
    val guaranteeGridMaxWidth: Dp = 320.dp,
    val indicatorSize: Dp = 8.dp,
    val indicatorActiveWidth: Dp = 24.dp,
    val indicatorSpacing: Dp = DefaultRipDpiSpacing.sm,
    val footerProgressGap: Dp = DefaultRipDpiSpacing.xl,
    val footerButtonMinHeight: Dp = 48.dp,
    // Padding ABOVE the Android navigation-bar inset. Kept modest so the bottom action area is not
    // pushed up by an iOS-home-indicator-sized gap; the real safe area comes from navigationBarsPadding.
    val footerBottomPadding: Dp = DefaultRipDpiSpacing.lg,
)

@Composable
internal fun rememberRipDpiIntroScaffoldMetrics(): RipDpiIntroScaffoldMetrics {
    val layout = RipDpiThemeTokens.layout

    val spacing = RipDpiThemeTokens.spacing
    if (layout.widthClass == RipDpiWidthClass.Compact) return RipDpiIntroScaffoldMetrics()
    val medium = layout.widthClass == RipDpiWidthClass.Medium
    return RipDpiIntroScaffoldMetrics(
        illustrationSize = if (medium) 96.dp else 104.dp,
        illustrationToTitleGap = spacing.xxl,
        setupHeaderToContentGap = spacing.xl,
        titleHorizontalPadding = spacing.xl,
        bodyHorizontalPadding = spacing.xl,
        guaranteeGridMaxWidth = if (medium) 380.dp else 420.dp,
        footerBottomPadding = spacing.xl,
    )
}
