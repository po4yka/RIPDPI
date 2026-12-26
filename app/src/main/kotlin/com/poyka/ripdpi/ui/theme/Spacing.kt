package com.poyka.ripdpi.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass

/** Material 3 window width classes; [toRipDpiWidthClass] is the only mapping from window metrics. */
enum class RipDpiWidthClass {
    Compact,
    Medium,
    Expanded,
    Large,
    ExtraLarge,
}

enum class RipDpiContentGrouping {
    SingleColumn,
    CenteredColumn,
    SplitColumns,
}

@Immutable
data class RipDpiSpacing(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val xxxl: Dp = 48.dp,
    val section: Dp = 64.dp,
    val page: Dp = 96.dp,
    val screen: Dp = 128.dp,
)

internal const val SidePaneColumns = 5

@Immutable
data class RipDpiLayout(
    val widthClass: RipDpiWidthClass,
    val contentGrouping: RipDpiContentGrouping,
    val columns: Int,
    val horizontalPadding: Dp,
    val cardPadding: Dp,
    val groupGap: Dp,
    val sectionGap: Dp,
) {
    val pageMaxWidth = 1200.dp
    val contentMaxWidth = 720.dp
    val formMaxWidth = 560.dp
    val dialogMaxWidth = 560.dp
    val snackbarMaxWidth = 560.dp
    val primaryActionMaxWidth = 360.dp
    val gutter = groupGap

    /** Include internal gutters, but leave the gutter between adjacent spans to the parent. */
    fun spanWidth(
        available: Dp,
        span: Int,
    ): Dp {
        require(span in 1..columns)
        return ((available + gutter) * span / columns - gutter).coerceAtLeast(0.dp)
    }

    /** Use the measured width after navigation and margins. Keep the primary pane readable at large font sizes. */
    fun supportingWidth(
        available: Dp,
        fontScale: Float,
    ): Dp {
        if (contentGrouping != RipDpiContentGrouping.SplitColumns) return 0.dp
        val supporting = spanWidth(available, SidePaneColumns).coerceAtMost(360.dp)
        val scale = fontScale.coerceAtLeast(1f)
        return if (supporting >= 240.dp * scale && available - supporting - gutter >= 320.dp * scale) {
            supporting
        } else {
            0.dp
        }
    }
}

@Immutable
data class RipDpiShapeMetrics(
    val extraSmallCornerRadius: Dp = 4.dp,
    val compactCornerRadius: Dp = 8.dp,
    val mediumCornerRadius: Dp = 10.dp,
    val largeCornerRadius: Dp = 12.dp,
    val controlCornerRadius: Dp = 16.dp,
    val controlIncreasedCornerRadius: Dp = 20.dp,
    val pillCornerRadius: Dp = 28.dp,
    val pillIncreasedCornerRadius: Dp = 32.dp,
    val heroCornerRadius: Dp = 48.dp,
)

@Immutable
data class RipDpiButtonMetrics(
    val minHeight: Dp = 48.dp,
    val horizontalPadding: Dp = DefaultRipDpiSpacing.xl,
    val focusedHorizontalPaddingOffset: Dp = DefaultRipDpiSpacing.sm,
    val iconGap: Dp = 8.dp,
    val verticalPadding: Dp = DefaultRipDpiSpacing.md,
    val iconButtonSize: Dp = 48.dp,
)

@Immutable
data class RipDpiInputMetrics(
    val controlHeight: Dp = 48.dp,
    val fieldHorizontalPadding: Dp = DefaultRipDpiSpacing.lg,
    val textFieldLabelGap: Dp = DefaultRipDpiSpacing.sm,
    val multilineFieldMinHeight: Dp = 96.dp,
    // Vertical content padding of text fields and dropdowns: 20dp of text plus two of these stays within controlHeight.
    val fieldVerticalPadding: Dp = 12.dp,
    val chipHorizontalPadding: Dp = DefaultRipDpiSpacing.lg,
    val chipFocusedHorizontalPaddingOffset: Dp = 4.dp,
    val chipVerticalPadding: Dp = DefaultRipDpiSpacing.sm,
    val chipFocusedVerticalPaddingOffset: Dp = DefaultRipDpiSpacing.xs,
    val chipIconSize: Dp = 18.dp,
)

@Immutable
data class RipDpiRowMetrics(
    val compactPillHorizontalPadding: Dp = 8.dp,
    val compactPillVerticalPadding: Dp = 2.dp,
    val settingsRowVerticalPadding: Dp = DefaultRipDpiSpacing.md,
    val settingsRowMinHeight: Dp = 48.dp,
    val settingsRowMinHeightWithSubtitle: Dp = 64.dp,
    val settingsRowLeadingBadgeSize: Dp = 40.dp,
    val settingsRowLeadingIconSize: Dp = 32.dp,
)

@Immutable
data class RipDpiSheetMetrics(
    val handleTopPadding: Dp = 12.dp,
    val handleWidth: Dp = 36.dp,
    val handleHeight: Dp = 4.dp,
)

@Immutable
data class RipDpiIndicatorMetrics(
    val statusMarkerSmall: Dp = 8.dp,
    val statusMarkerMedium: Dp = 9.dp,
    val statusMarkerLarge: Dp = 10.dp,
    val statusMarkerSpacing: Dp = 8.dp,
    val statusMarkerCompact: Dp = 14.dp,
    val statusMarkerHero: Dp = 20.dp,
    val spinnerSmallSize: Dp = 16.dp,
    val spinnerSmallStroke: Dp = 1.5.dp,
    val spinnerStandardSize: Dp = 24.dp,
    val spinnerStandardStroke: Dp = 2.dp,
    val spinnerLargeSize: Dp = 40.dp,
    val spinnerLargeStroke: Dp = 3.dp,
    val staleBadgeVerticalPadding: Dp = 3.dp,
    val staleBadgeDotSize: Dp = 6.dp,
    val progressSegmentHeight: Dp = 6.dp,
)

@Immutable
data class RipDpiFeedbackMetrics(
    val dialogIconSize: Dp = 40.dp,
    val decorativeBadgeSize: Dp = 40.dp,
)

@Immutable
data class RipDpiContentMetrics(
    val scrollableNarrativeMaxHeight: Dp = 220.dp,
)

@Immutable
data class RipDpiComponents(
    val shapes: RipDpiShapeMetrics = RipDpiShapeMetrics(),
    val buttons: RipDpiButtonMetrics = RipDpiButtonMetrics(),
    val inputs: RipDpiInputMetrics = RipDpiInputMetrics(),
    val rows: RipDpiRowMetrics = RipDpiRowMetrics(),
    val sheets: RipDpiSheetMetrics = RipDpiSheetMetrics(),
    val indicators: RipDpiIndicatorMetrics = RipDpiIndicatorMetrics(),
    val feedback: RipDpiFeedbackMetrics = RipDpiFeedbackMetrics(),
    val content: RipDpiContentMetrics = RipDpiContentMetrics(),
)

object RipDpiStroke {
    val Hairline = 0.5.dp
    val Thin = 1.dp
    val Thick = 2.dp
}

val DefaultRipDpiSpacing = RipDpiSpacing()
val DefaultRipDpiLayout = ripDpiLayoutForWidth(screenWidthDp = 360)
val DefaultRipDpiComponents = RipDpiComponents()

fun WindowSizeClass.toRipDpiWidthClass(): RipDpiWidthClass =
    when {
        isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXTRA_LARGE_LOWER_BOUND) -> RipDpiWidthClass.ExtraLarge
        isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_LARGE_LOWER_BOUND) -> RipDpiWidthClass.Large
        isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> RipDpiWidthClass.Expanded
        isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> RipDpiWidthClass.Medium
        else -> RipDpiWidthClass.Compact
    }

fun ripDpiWidthClassForWidth(screenWidthDp: Int): RipDpiWidthClass =
    WindowSizeClass.BREAKPOINTS_V2
        .computeWindowSizeClass(widthDp = screenWidthDp, heightDp = 0)
        .toRipDpiWidthClass()

fun ripDpiLayoutForWidth(screenWidthDp: Int): RipDpiLayout =
    ripDpiLayoutFor(ripDpiWidthClassForWidth(screenWidthDp = screenWidthDp))

fun ripDpiLayoutFor(widthClass: RipDpiWidthClass): RipDpiLayout {
    val spacing = DefaultRipDpiSpacing
    return when (widthClass) {
        RipDpiWidthClass.Compact -> {
            RipDpiLayout(
                widthClass = widthClass,
                contentGrouping = RipDpiContentGrouping.SingleColumn,
                columns = 4,
                horizontalPadding = spacing.lg,
                cardPadding = spacing.lg,
                groupGap = spacing.lg,
                sectionGap = spacing.xxl,
            )
        }

        RipDpiWidthClass.Medium -> {
            RipDpiLayout(
                widthClass = widthClass,
                contentGrouping = RipDpiContentGrouping.CenteredColumn,
                columns = 8,
                horizontalPadding = spacing.xl,
                cardPadding = spacing.xl,
                groupGap = spacing.xl,
                sectionGap = spacing.xxxl,
            )
        }

        else -> {
            RipDpiLayout(
                widthClass = widthClass,
                contentGrouping = RipDpiContentGrouping.SplitColumns,
                columns = 12,
                horizontalPadding = spacing.xxl,
                cardPadding = spacing.xl,
                groupGap = spacing.xl,
                sectionGap = spacing.xxxl,
            )
        }
    }
}

internal val LocalRipDpiSpacing = staticCompositionLocalOf { DefaultRipDpiSpacing }
internal val LocalRipDpiLayout = staticCompositionLocalOf { DefaultRipDpiLayout }
internal val LocalRipDpiComponents = staticCompositionLocalOf { DefaultRipDpiComponents }
