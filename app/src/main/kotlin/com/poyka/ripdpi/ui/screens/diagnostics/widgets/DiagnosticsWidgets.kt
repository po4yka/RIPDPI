package com.poyka.ripdpi.ui.screens.diagnostics.widgets

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.overlineText
import com.poyka.ripdpi.ui.components.foundation.localizedDigits
import com.poyka.ripdpi.ui.components.foundation.localizedInteger
import com.poyka.ripdpi.ui.components.foundation.ripDpiClickable
import com.poyka.ripdpi.ui.components.indicators.RipDpiMetricSurface
import com.poyka.ripdpi.ui.components.indicators.RipDpiMetricToneStyle
import com.poyka.ripdpi.ui.components.indicators.ripDpiMetricToneStyle
import com.poyka.ripdpi.ui.debug.TrackRecomposition
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSparklineUiModel
import com.poyka.ripdpi.ui.theme.RipDpiIconSizes
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.collections.immutable.ImmutableList
import kotlin.math.roundToInt

private const val LargeTextFontScale = 1.5f
private val CompactMetricWidth = 280.dp

private val SparklineChartHeight = 84.dp
private val SparklineChipWidth = 64.dp
private const val SparklineSelectedMarkerRadius = 5f
private const val SparklineSelectedMarkerInnerRadius = 3f
private const val SparklineStrokeWidth = 4f
private const val SparklineDividerStrokeWidth = 1f

@Composable
internal fun CollapsibleSection(
    title: String,
    modifier: Modifier = Modifier,
    badgeCount: Int? = null,
    defaultExpanded: Boolean = false,
    content: @Composable () -> Unit,
) {
    TrackRecomposition("CollapsibleSection")
    val spacing = RipDpiThemeTokens.spacing
    val motion = RipDpiThemeTokens.motion
    var expanded by remember { mutableStateOf(defaultExpanded) }
    val expandedLabel = stringResource(R.string.semantic_state_expanded)
    val collapsedLabel = stringResource(R.string.semantic_state_collapsed)
    val expandActionLabel = stringResource(R.string.semantic_action_expand)
    val collapseActionLabel = stringResource(R.string.semantic_action_collapse)
    val rotationAngle by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.stateTween(),
        label = "chevronRotation",
    )

    Column(modifier = modifier) {
        CollapsibleHeader(
            title = title.uppercase(),
            badgeCount = badgeCount,
            rotationAngle = rotationAngle,
            expanded = expanded,
            modifier =
                Modifier.stateDescription(expandedLabel, collapsedLabel, expanded).ripDpiClickable(
                    role = Role.Button,
                    onClickLabel = if (expanded) collapseActionLabel else expandActionLabel,
                    onClick = { expanded = !expanded },
                ),
        )
        AnimatedVisibility(
            visible = expanded,
            enter = motion.sectionEnterTransition(),
            exit = motion.sectionExitTransition(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                content()
            }
        }
    }
}

/** Width of the longest segment that must stay together before a narrow-column fallback. */
@Composable
internal fun minimumUnbrokenTextWidth(
    text: String,
    style: TextStyle,
): Dp {
    val width =
        rememberTextMeasurer()
            .measure(text, style.copy(hyphens = Hyphens.None))
            .multiParagraph.intrinsics.minIntrinsicWidth
    return with(LocalDensity.current) { kotlin.math.ceil(width).toDp() }
}

@Composable
private fun CollapsibleHeader(
    title: String,
    badgeCount: Int?,
    rotationAngle: Float,
    expanded: Boolean,
    modifier: Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    val colors = RipDpiThemeTokens.colors
    val titleWidth = minimumUnbrokenTextWidth(title, type.sectionTitle)
    val badgeWidth =
        badgeCount?.let { minimumUnbrokenTextWidth(it.toString(), type.smallLabel) + 16.dp }
            ?: 0.dp
    val controls: @Composable () -> Unit = {
        badgeCount?.let { CollapsibleCountBadge(it) }
        Icon(
            imageVector = RipDpiIcons.KeyboardArrowDown,
            contentDescription = stringResource(if (expanded) R.string.cd_collapse else R.string.cd_expand),
            tint = colors.mutedForeground,
            modifier = Modifier.size(RipDpiIconSizes.Default).rotate(rotationAngle),
        )
    }
    BoxWithConstraints(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = spacing.sm)) {
        val controlsWidth = badgeWidth + RipDpiIconSizes.Default + spacing.sm * (if (badgeCount == null) 1 else 2)
        if (titleWidth > maxWidth - controlsWidth) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(title, Modifier.fillMaxWidth(), colors.mutedForeground, style = type.sectionTitle)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) { controls() }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f).fillMaxWidth(), colors.mutedForeground, style = type.sectionTitle)
                controls()
            }
        }
    }
}

@Composable
private fun CollapsibleCountBadge(count: Int) {
    val colors = RipDpiThemeTokens.colors
    Surface(color = colors.inputBackground, shape = RipDpiThemeTokens.shapes.full) {
        Text(
            text = localizedInteger(count.toLong()),
            modifier =
                Modifier
                    .width(IntrinsicSize.Max)
                    .padding(horizontal = RipDpiThemeTokens.spacing.sm, vertical = RipDpiThemeTokens.spacing.xs),
            style = RipDpiThemeTokens.type.smallLabel,
            color = colors.mutedForeground,
        )
    }
}

@Composable
internal fun MetricsRow(metrics: ImmutableList<DiagnosticsMetricUiModel>) {
    TrackRecomposition("MetricsRow")
    val spacing = RipDpiThemeTokens.spacing
    if (metrics.isEmpty()) {
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
        items(
            items = metrics,
            key = { metric -> metric.label },
            contentType = { "metric" },
        ) { metric ->
            TelemetryMetricCard(metric = metric)
        }
    }
}

@Composable
internal fun TelemetryMetricCard(metric: DiagnosticsMetricUiModel) {
    RipDpiMetricSurface(
        style = metricTileStyle(metric),
        shape = RipDpiThemeTokens.shapes.xl,
    ) { contentColor ->
        TelemetryMetricContent(metric, contentColor)
    }
}

@Composable
internal fun TelemetryMetricContent(
    metric: DiagnosticsMetricUiModel,
    contentColor: Color,
) {
    val spacing = RipDpiThemeTokens.spacing
    Column(
        modifier = Modifier.padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Text(
            text = overlineText(metric.label),
            style = RipDpiThemeTokens.type.sectionTitle,
            color = contentColor.copy(alpha = 0.75f),
        )
        Text(
            text = localizedDigits(metric.value),
            style = RipDpiThemeTokens.type.monoValue,
            color = contentColor,
        )
        MetricMeasurementContext(metric, contentColor)
    }
}

/**
 * Width-filling stat grid for the small, fixed overview metric set (sessions / events / tx / rx).
 * Unlike [MetricsRow] — which horizontally scrolls a potentially long list of live string metrics —
 * these tiles split the card edge-to-edge in a two-column grid so there is no dead space, and lead
 * with the value (large) over a quiet label, so a lone "0" reads as a deliberate figure.
 */
@Composable
internal fun OverviewStatGrid(metrics: ImmutableList<DiagnosticsMetricUiModel>) {
    if (metrics.isEmpty()) return
    val spacing = RipDpiThemeTokens.spacing
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < CompactMetricWidth || fontScale >= LargeTextFontScale) 1 else OverviewStatColumns
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            metrics.chunked(columns).forEach { rowMetrics ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    rowMetrics.forEach { metric -> OverviewStatTile(metric, Modifier.weight(1f)) }
                    repeat(columns - rowMetrics.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun OverviewStatTile(
    metric: DiagnosticsMetricUiModel,
    modifier: Modifier = Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    RipDpiMetricSurface(
        style = metricTileStyle(metric),
        shape = RipDpiThemeTokens.shapes.xl,
        modifier = modifier,
    ) { contentColor ->
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Text(
                text = localizedDigits(metric.value),
                style = type.screenTitle,
                color = contentColor,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = overlineText(metric.label),
                style = type.secondaryBody,
                color = contentColor.copy(alpha = OverviewStatLabelAlpha),
                modifier = Modifier.fillMaxWidth(),
            )
            MetricMeasurementContext(metric, contentColor)
        }
    }
}

// Every metric tile shares one neutral fill; the tone shows only in the text, so tiles in a grid read as one set.
@Composable
private fun metricTileStyle(metric: DiagnosticsMetricUiModel): RipDpiMetricToneStyle =
    ripDpiMetricToneStyle(metricTone(metric.tone)).copy(container = RipDpiThemeTokens.colors.inputBackground)

private const val OverviewStatColumns = 2
private const val OverviewStatLabelAlpha = 0.7f

@Composable
internal fun TelemetrySparkline(trend: DiagnosticsSparklineUiModel) {
    TrackRecomposition("TelemetrySparkline")
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val motion = RipDpiThemeTokens.motion
    val metricStyle = ripDpiMetricToneStyle(metricTone(trend.tone))
    val animatedStrokeColor =
        animateColorAsState(
            targetValue = metricStyle.content,
            animationSpec = motion.stateTween(),
            label = "telemetrySparklineStroke",
        )
    val targetSeries = remember(trend.values) { SparklineSeries.from(trend.values) }
    var previousSeries by remember(trend.label) { mutableStateOf(targetSeries) }
    var currentSeries by remember(trend.label) { mutableStateOf(targetSeries) }
    val transitionProgress = remember(trend.label) { Animatable(1f) }

    var selectedIndex by remember(trend.label) { mutableIntStateOf(-1) }

    LaunchedEffect(trend.label, targetSeries) {
        selectedIndex = -1
        previousSeries = currentSeries.takeUnless { it.values.isEmpty() } ?: targetSeries
        currentSeries = targetSeries
        transitionProgress.snapTo(0f)
        transitionProgress.animateTo(
            targetValue = 1f,
            animationSpec = motion.emphasizedTween(),
        )
    }

    val sparklineState = rememberSparklineState(series = targetSeries, selectedIndex = selectedIndex)
    val accessibility = sparklineAccessibility(trend, sparklineState, selectedIndex)
    val transition =
        SparklineTransition(
            previousSeries = previousSeries,
            currentSeries = currentSeries,
            progress = transitionProgress.asState(),
        )

    RipDpiCard {
        SparklineHeader(
            label = trend.label,
            displayValue = sparklineState.displayValue,
            valueColor = metricStyle.content,
            labelColor = colors.foreground,
        )
        SparklineChartRow(
            minValue = sparklineState.minValue,
            maxValue = sparklineState.maxValue,
            spacing = spacing.sm,
            labelColor = colors.mutedForeground,
            transition = transition,
            selectedIndex = selectedIndex,
            onSelectedIndexChange = { index -> selectedIndex = index },
            strokeColor = animatedStrokeColor,
            dividerColor = colors.divider,
            selectionColor = colors.mutedForeground,
            cardColor = colors.card,
            selectedValue = sparklineState.selectedValue,
            chipColors = SparklineChipColors(metricStyle.container, metricStyle.content),
            accessibility = accessibility,
        )
    }
}

@Composable
private fun sparklineAccessibility(
    trend: DiagnosticsSparklineUiModel,
    state: SparklineState,
    selectedIndex: Int,
): SparklineAccessibility =
    SparklineAccessibility(
        description =
            pluralStringResource(
                R.plurals.diagnostics_sparkline_chart_description,
                trend.values.size,
                trend.label,
                trend.values.size,
            ),
        stateDescription =
            if (selectedIndex in trend.values.indices) {
                stringResource(
                    R.string.diagnostics_sparkline_selected_state,
                    selectedIndex + 1,
                    trend.values.size,
                    formatSparklineValue(state.selectedValue ?: 0f),
                )
            } else {
                stringResource(
                    R.string.diagnostics_sparkline_latest_state,
                    formatSparklineValue(state.displayValue),
                )
            },
        previousSampleLabel = stringResource(R.string.diagnostics_sparkline_previous_sample),
        nextSampleLabel = stringResource(R.string.diagnostics_sparkline_next_sample),
        clearSelectionLabel = stringResource(R.string.diagnostics_sparkline_clear_selection),
    )

@Composable
private fun SparklineHeader(
    label: String,
    displayValue: Float,
    valueColor: Color,
    labelColor: Color,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.xs),
    ) {
        Text(
            text = label,
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = labelColor,
        )
        Text(
            text = formatSparklineValue(displayValue),
            style = RipDpiThemeTokens.type.monoValue,
            color = valueColor,
        )
    }
}

@Composable
private fun SparklineChartRow(
    minValue: Float,
    maxValue: Float,
    spacing: Dp,
    labelColor: Color,
    transition: SparklineTransition,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    strokeColor: State<Color>,
    dividerColor: Color,
    selectionColor: Color,
    cardColor: Color,
    selectedValue: Float?,
    chipColors: SparklineChipColors,
    accessibility: SparklineAccessibility,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        SparklineAxisLabels(
            maxValue = maxValue,
            minValue = minValue,
            labelColor = labelColor,
        )
        androidx.compose.foundation.layout.BoxWithConstraints(
            modifier =
                Modifier
                    .weight(1f)
                    .height(SparklineChartHeight),
        ) {
            SparklineCanvas(
                transition = transition,
                selectedIndex = selectedIndex,
                onSelectedIndexChange = onSelectedIndexChange,
                strokeColor = strokeColor,
                dividerColor = dividerColor,
                selectionColor = selectionColor,
                cardColor = cardColor,
                accessibility = accessibility,
            )
            SparklineSelectionChip(
                selectedIndex = selectedIndex,
                selectedValue = selectedValue,
                pointCount = transition.currentSeries.values.size,
                maxWidth = maxWidth,
                containerColor = chipColors.container,
                contentColor = chipColors.content,
            )
        }
    }
}

@Composable
private fun SparklineAxisLabels(
    maxValue: Float,
    minValue: Float,
    labelColor: Color,
) {
    Column(
        modifier = Modifier.height(SparklineChartHeight),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = formatSparklineValue(maxValue),
            style = RipDpiThemeTokens.type.monoSmall,
            color = labelColor,
        )
        Text(
            text = formatSparklineValue(minValue),
            style = RipDpiThemeTokens.type.monoSmall,
            color = labelColor,
        )
    }
}

@Composable
private fun SparklineCanvas(
    transition: SparklineTransition,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    strokeColor: State<Color>,
    dividerColor: Color,
    selectionColor: Color,
    cardColor: Color,
    accessibility: SparklineAccessibility,
) {
    val accessibilityActions =
        sparklineAccessibilityActions(
            pointCount = transition.currentSeries.values.size,
            selectedIndex = selectedIndex,
            accessibility = accessibility,
            onSelectedIndexChange = onSelectedIndexChange,
        )
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = accessibility.description
                    stateDescription = accessibility.stateDescription
                    customActions = accessibilityActions
                }.pointerInput(transition.currentSeries.values.size, selectedIndex) {
                    detectTapGestures { offset ->
                        val pointCount = transition.currentSeries.values.size
                        if (pointCount <= 1) return@detectTapGestures
                        val index =
                            ((offset.x / size.width) * (pointCount - 1))
                                .roundToInt()
                                .coerceIn(0, pointCount - 1)
                        onSelectedIndexChange(if (selectedIndex == index) -1 else index)
                    }
                }.sparklineDrawing(
                    transition = transition,
                    selectedIndex = selectedIndex,
                    strokeColor = strokeColor,
                    dividerColor = dividerColor,
                    selectionColor = selectionColor,
                    cardColor = cardColor,
                ),
    )
}

private fun Modifier.sparklineDrawing(
    transition: SparklineTransition,
    selectedIndex: Int,
    strokeColor: State<Color>,
    dividerColor: Color,
    selectionColor: Color,
    cardColor: Color,
): Modifier =
    drawWithCache {
        val previousGeometry =
            transition.previousSeries
                .takeUnless { it.values.isEmpty() }
                ?.let { SparklineGeometry.from(it, size.width, size.height) }
        val currentGeometry =
            transition.currentSeries
                .takeUnless { it.values.isEmpty() }
                ?.let { SparklineGeometry.from(it, size.width, size.height) }
        val animateBetweenSeries = transition.previousSeries != transition.currentSeries
        val lineStyle = Stroke(width = SparklineStrokeWidth, cap = StrokeCap.Round)

        onDrawBehind {
            val progress = transition.progress.value.coerceIn(0f, 1f)
            val currentStrokeColor = strokeColor.value
            drawSparklinePaths(
                previousGeometry = previousGeometry,
                currentGeometry = currentGeometry,
                animateBetweenSeries = animateBetweenSeries,
                progress = progress,
                strokeColor = currentStrokeColor,
                lineStyle = lineStyle,
            )
            drawLine(
                color = dividerColor,
                start = Offset(0f, size.height),
                end = Offset(size.width, size.height),
                strokeWidth = SparklineDividerStrokeWidth,
            )
            currentGeometry?.let { geometry ->
                drawSparklineSelection(
                    geometry = geometry,
                    selectedIndex = selectedIndex,
                    selectionColor = selectionColor,
                    strokeColor = currentStrokeColor,
                    cardColor = cardColor,
                )
            }
        }
    }

private fun DrawScope.drawSparklinePaths(
    previousGeometry: SparklineGeometry?,
    currentGeometry: SparklineGeometry?,
    animateBetweenSeries: Boolean,
    progress: Float,
    strokeColor: Color,
    lineStyle: Stroke,
) {
    if (!animateBetweenSeries) {
        currentGeometry?.let { drawPath(it.path, strokeColor, style = lineStyle) }
        return
    }
    if (progress < 1f) {
        previousGeometry?.let {
            drawPath(
                path = it.path,
                color = strokeColor.copy(alpha = strokeColor.alpha * (1f - progress)),
                style = lineStyle,
            )
        }
    }
    if (progress > 0f) {
        currentGeometry?.let {
            drawPath(
                path = it.path,
                color = strokeColor.copy(alpha = strokeColor.alpha * progress),
                style = lineStyle,
            )
        }
    }
}

private fun sparklineAccessibilityActions(
    pointCount: Int,
    selectedIndex: Int,
    accessibility: SparklineAccessibility,
    onSelectedIndexChange: (Int) -> Unit,
): List<CustomAccessibilityAction> =
    buildList {
        val selected = selectedIndex in 0 until pointCount
        val previousIndex =
            when {
                pointCount == 0 -> null
                selected && selectedIndex > 0 -> selectedIndex - 1
                !selected -> pointCount - 1
                else -> null
            }
        val nextIndex =
            when {
                pointCount == 0 -> null
                selected && selectedIndex < pointCount - 1 -> selectedIndex + 1
                !selected -> 0
                else -> null
            }
        previousIndex?.let { index ->
            add(
                CustomAccessibilityAction(accessibility.previousSampleLabel) {
                    onSelectedIndexChange(index)
                    true
                },
            )
        }
        nextIndex?.let { index ->
            add(
                CustomAccessibilityAction(accessibility.nextSampleLabel) {
                    onSelectedIndexChange(index)
                    true
                },
            )
        }
        if (selected) {
            add(
                CustomAccessibilityAction(accessibility.clearSelectionLabel) {
                    onSelectedIndexChange(-1)
                    true
                },
            )
        }
    }

@Composable
private fun SparklineSelectionChip(
    selectedIndex: Int,
    selectedValue: Float?,
    pointCount: Int,
    maxWidth: Dp,
    containerColor: Color,
    contentColor: Color,
) {
    if (selectedValue == null || selectedIndex !in 0 until pointCount || pointCount <= 1) {
        return
    }
    val rawOffset = maxWidth * selectedIndex.toFloat() / (pointCount - 1).toFloat()
    val clampedOffset =
        (rawOffset - SparklineChipWidth / 2)
            .coerceIn(0.dp, (maxWidth - SparklineChipWidth).coerceAtLeast(0.dp))
    SparklineValueChip(
        value = formatSparklineValue(selectedValue),
        containerColor = containerColor,
        contentColor = contentColor,
        modifier = Modifier.padding(start = clampedOffset),
    )
}

private fun DrawScope.drawSparklineSelection(
    geometry: SparklineGeometry,
    selectedIndex: Int,
    selectionColor: Color,
    strokeColor: Color,
    cardColor: Color,
) {
    if (selectedIndex !in geometry.series.values.indices || geometry.series.values.size <= 1) {
        return
    }
    val x = geometry.xFor(selectedIndex)
    val y = geometry.yFor(selectedIndex)
    drawLine(
        color = selectionColor,
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = SparklineDividerStrokeWidth,
    )
    drawCircle(
        color = strokeColor,
        radius = SparklineSelectedMarkerRadius,
        center = Offset(x, y),
    )
    drawCircle(
        color = cardColor,
        radius = SparklineSelectedMarkerInnerRadius,
        center = Offset(x, y),
    )
}

private data class SparklineAccessibility(
    val description: String,
    val stateDescription: String,
    val previousSampleLabel: String,
    val nextSampleLabel: String,
    val clearSelectionLabel: String,
)

private data class SparklineChipColors(
    val container: Color,
    val content: Color,
)

private data class SparklineTransition(
    val previousSeries: SparklineSeries,
    val currentSeries: SparklineSeries,
    val progress: State<Float>,
)

private data class SparklineState(
    val minValue: Float,
    val maxValue: Float,
    val displayValue: Float,
    val selectedValue: Float?,
)

private data class SparklineGeometry(
    val series: SparklineSeries,
    val width: Float,
    val height: Float,
    val path: Path,
) {
    fun xFor(index: Int): Float =
        if (series.values.size == 1) {
            0f
        } else {
            width * index.toFloat() / series.values.lastIndex.toFloat()
        }

    fun yFor(index: Int): Float = height - ((series.values[index] - series.minValue) / series.range) * height

    companion object {
        fun from(
            series: SparklineSeries,
            width: Float,
            height: Float,
        ): SparklineGeometry {
            val path =
                Path().apply {
                    series.values.forEachIndexed { index, _ ->
                        val x =
                            if (series.values.size == 1) {
                                0f
                            } else {
                                width * index.toFloat() / series.values.lastIndex.toFloat()
                            }
                        val y =
                            height -
                                ((series.values[index] - series.minValue) / series.range) * height
                        if (index == 0) {
                            moveTo(x, y)
                        } else {
                            lineTo(x, y)
                        }
                    }
                }
            return SparklineGeometry(
                series = series,
                width = width,
                height = height,
                path = path,
            )
        }
    }
}

@Composable
private fun rememberSparklineState(
    series: SparklineSeries,
    selectedIndex: Int,
): SparklineState =
    remember(series, selectedIndex) {
        val latestValue = series.values.lastOrNull() ?: 0f
        val selectedValue = series.values.getOrNull(selectedIndex)
        SparklineState(
            minValue = series.minValue,
            maxValue = series.maxValue,
            displayValue = selectedValue ?: latestValue,
            selectedValue = selectedValue,
        )
    }

@Composable
private fun SparklineValueChip(
    value: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    RipDpiMetricSurface(
        style =
            RipDpiMetricToneStyle(
                container = containerColor,
                content = contentColor,
            ),
        modifier = modifier,
        shape = RipDpiThemeTokens.shapes.sm,
        tonalElevation = 2.dp,
    ) { chipContentColor ->
        Text(
            text = value,
            modifier =
                Modifier
                    .padding(horizontal = RipDpiThemeTokens.spacing.sm, vertical = RipDpiThemeTokens.spacing.xs),
            style = RipDpiThemeTokens.type.monoSmall,
            color = chipContentColor,
        )
    }
}

@Composable
private fun formatSparklineValue(value: Float): String {
    val bytes = value.toLong()
    return if (bytes > 0L) {
        Formatter.formatShortFileSize(LocalContext.current, bytes)
    } else {
        String.format(LocalConfiguration.current.locales[0], "%d", 0)
    }
}

private fun Modifier.stateDescription(
    expandedLabel: String,
    collapsedLabel: String,
    expanded: Boolean,
): Modifier =
    semantics {
        stateDescription = if (expanded) expandedLabel else collapsedLabel
    }

@Composable
internal fun MetricMeasurementContext(
    metric: DiagnosticsMetricUiModel,
    color: androidx.compose.ui.graphics.Color,
) {
    listOfNotNull(metric.explanation, metric.scopeLabel).forEach { text ->
        Text(
            text = text,
            modifier = Modifier.widthIn(max = 240.dp),
            style = RipDpiThemeTokens.type.caption,
            color = color.copy(alpha = 0.75f),
        )
    }
}
