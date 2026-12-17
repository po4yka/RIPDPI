package com.poyka.ripdpi.ui.screens.diagnostics.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.LocalAppClock
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetrySamplingPolicy
import com.poyka.ripdpi.ui.components.chrome.overlineText
import com.poyka.ripdpi.ui.components.foundation.distinctFrom
import com.poyka.ripdpi.ui.components.foundation.localizedDigits
import com.poyka.ripdpi.ui.components.indicators.RipDpiMetricSurface
import com.poyka.ripdpi.ui.components.indicators.RipDpiStaleDataBadge
import com.poyka.ripdpi.ui.components.indicators.StatusIndicator
import com.poyka.ripdpi.ui.components.indicators.liveStaleBadgeTier
import com.poyka.ripdpi.ui.components.navigation.SettingsCategoryHeader
import com.poyka.ripdpi.ui.debug.TrackRecomposition
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsHealth
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsLiveUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.ContextGroupCard
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.EventBadge
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.EventRow
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.SnapshotCard
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.MetricMeasurementContext
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.MetricsRow
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.TelemetrySparkline
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.label
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.liveHeroTone
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.metricTone
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.statusTone
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.tone
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

internal const val liveHighlightsMaxCount = 4

/**
 * Active foreground telemetry poll cadence, mirroring
 * `ProxyTelemetryCoordinator.TelemetryPollIntervalMs` (1 s). The live panel is
 * only meaningfully viewed in the foreground, so this is the "active poll
 * interval" the stale badge gates against (badge shows past 2× = 2 s).
 */
private val LiveTelemetryActivePollInterval = RuntimeTelemetrySamplingPolicy.BackgroundIntervalMillis.milliseconds
private const val StaleBadgeTickMs = 1_000L

private const val HighlightCardHorizontalPaddingDp = 14
private const val HighlightCardVerticalPaddingDp = 12
private const val HighlightCardContentSpacingDp = 4
private const val HighlightCardLabelAlpha = 0.72f
private const val HighlightLargeFontScale = 1.5f
private val HighlightTwoColumnMinWidth = 280.dp

@Composable
internal fun LiveSection(live: DiagnosticsLiveUiModel) {
    TrackRecomposition("LiveSection")
    LiveSectionContent(
        live = live,
    )
}

@Composable
private fun LiveSectionContent(live: DiagnosticsLiveUiModel) {
    TrackRecomposition("LiveSectionContent")
    val spacing = RipDpiThemeTokens.spacing
    val layout = RipDpiThemeTokens.layout
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding =
            androidx.compose.foundation.layout.PaddingValues(
                horizontal = layout.horizontalPadding,
                vertical = spacing.sm,
            ),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        item {
            LiveHeroCard(
                live = live,
            )
        }
        if (live.metrics.isNotEmpty()) {
            item {
                MetricsRow(metrics = live.metrics)
            }
        }
        if (live.trends.isNotEmpty()) {
            item(key = "live_trends_header") {
                SettingsCategoryHeader(title = stringResource(R.string.diagnostics_trends_section))
            }
            items(
                items = live.trends,
                key = { it.label },
                contentType = { "trend" },
            ) { trend ->
                TelemetrySparkline(trend = trend)
            }
        }
        live.snapshot?.let { snapshot ->
            item { SnapshotCard(snapshot = snapshot) }
        }
        if (live.contextGroups.isNotEmpty()) {
            item(key = "live_context_header") {
                SettingsCategoryHeader(title = stringResource(R.string.diagnostics_context_section))
            }
            items(
                items = live.contextGroups,
                key = { it.title },
                contentType = { "context_group" },
            ) { group ->
                ContextGroupCard(group = group)
            }
        }
        if (live.passiveEvents.isNotEmpty()) {
            item(key = "live_passive_events_header") {
                SettingsCategoryHeader(title = stringResource(R.string.diagnostics_passive_events_section))
            }
            items(
                items = live.passiveEvents,
                key = { it.id },
                contentType = { "passive_event" },
            ) { event ->
                EventRow(event = event, onClick = null)
            }
        }
    }
}

@Suppress("LongMethod")
@Composable
internal fun LiveHeroCard(live: DiagnosticsLiveUiModel) {
    TrackRecomposition("LiveHeroCard")
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val heroTone = liveHeroTone(live.health)
    val liveBadgeText = live.networkLabel ?: live.modeLabel ?: stringResource(R.string.diagnostics_live_standby)
    RipDpiMetricSurface(
        tone = heroTone,
        modifier = Modifier.fillMaxWidth(),
        shape = RipDpiThemeTokens.shapes.xl,
    ) { accentColor ->
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RipDpiThemeTokens.layout.cardPadding, vertical = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusIndicator(
                    label = live.statusLabel,
                    tone = statusTone(live.statusTone),
                    pulsing = live.health != DiagnosticsHealth.Idle,
                )
                EventBadge(
                    text = liveBadgeText,
                    tone = if (live.networkLabel == null) DiagnosticsTone.Neutral else DiagnosticsTone.Info,
                )
            }
            Text(
                text = live.headline,
                style = RipDpiThemeTokens.type.screenTitle,
                color = colors.foreground,
            )
            live.body.distinctFrom(live.headline)?.let {
                Text(
                    text = it,
                    style = RipDpiThemeTokens.type.body,
                    color = colors.foreground.copy(alpha = 0.92f),
                )
            }
            if (live.highlights.isNotEmpty()) {
                LiveHighlightsGrid(highlights = live.highlights.take(liveHighlightsMaxCount).toImmutableList())
            }
            HorizontalDivider(color = accentColor.copy(alpha = 0.14f))
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(
                    text = live.signalLabel,
                    style = RipDpiThemeTokens.type.bodyEmphasis,
                    color = accentColor,
                )
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    Text(
                        text = live.eventSummaryLabel,
                        style = RipDpiThemeTokens.type.secondaryBody,
                        color = colors.foreground.copy(alpha = 0.82f),
                    )
                    FreshnessIndicator(live)
                }
            }
        }
    }
}

/**
 * Renders the live-telemetry freshness line. While the snapshot is current it is
 * a plain mono label; once the snapshot is older than 2× the active poll interval
 * it upgrades to a [RipDpiStaleDataBadge] so a stalled live panel is visually
 * obvious. Staleness is the *absence* of updates, so it is measured against a
 * ticking clock ([produceState]) rather than the UI-state emission cadence —
 * otherwise a panel that stops updating would never reveal that it is stale.
 */
@Composable
private fun FreshnessIndicator(live: DiagnosticsLiveUiModel) {
    val timestamp = live.currentTelemetryTimestampMs
    val clock = LocalAppClock.current
    val ageMs by produceState(initialValue = 0L, timestamp) {
        if (timestamp == null) {
            value = 0L
            return@produceState
        }
        while (true) {
            value = (clock.wallMillis() - timestamp).coerceAtLeast(0L)
            delay(StaleBadgeTickMs)
        }
    }
    val tier =
        timestamp
            ?.takeIf { live.freshnessUnavailableLabel == null }
            ?.let { liveStaleBadgeTier(ageMs.milliseconds, LiveTelemetryActivePollInterval) }
    live.freshnessUnavailableLabel?.let { label ->
        Text(text = label, style = RipDpiThemeTokens.type.caption, color = RipDpiThemeTokens.colors.mutedForeground)
    }
    if (tier != null) {
        RipDpiStaleDataBadge(label = live.freshnessLabel, tier = tier)
    } else {
        Text(
            text = live.freshnessLabel,
            style = RipDpiThemeTokens.type.monoSmall,
            color = RipDpiThemeTokens.colors.mutedForeground,
        )
    }
}

@Composable
internal fun LiveHighlightsGrid(highlights: ImmutableList<DiagnosticsMetricUiModel>) {
    TrackRecomposition("LiveHighlightsGrid")
    val spacing = RipDpiThemeTokens.spacing
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Stack the tiles when two side by side cannot hold their values and captions.
        val columns = if (maxWidth < HighlightTwoColumnMinWidth || fontScale >= HighlightLargeFontScale) 1 else 2
        val rows = remember(highlights, columns) { highlights.chunked(columns) }
        Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    row.forEach { metric ->
                        LiveHighlightCard(
                            metric = metric,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size < columns) {
                        Box(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun LiveHighlightCard(
    metric: DiagnosticsMetricUiModel,
    modifier: Modifier = Modifier,
) {
    RipDpiMetricSurface(
        tone = metricTone(metric.tone),
        modifier = modifier,
        shape = RipDpiThemeTokens.shapes.lg,
        containerAlpha = 0.92f,
    ) { contentColor ->
        Column(
            modifier =
                Modifier.padding(
                    horizontal = HighlightCardHorizontalPaddingDp.dp,
                    vertical = HighlightCardVerticalPaddingDp.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(HighlightCardContentSpacingDp.dp),
        ) {
            Text(
                text = overlineText(metric.label),
                style = RipDpiThemeTokens.type.sectionTitle,
                color = contentColor.copy(alpha = HighlightCardLabelAlpha),
            )
            Text(
                text = localizedDigits(metric.value),
                style = RipDpiThemeTokens.type.monoValue,
                color = contentColor,
            )
            MetricMeasurementContext(metric, contentColor)
        }
    }
}
