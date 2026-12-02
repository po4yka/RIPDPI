package com.poyka.ripdpi.ui.screens.status.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthDestinationClass
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeMeasurementSource
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.chrome.RipDpiEmptyState
import com.poyka.ripdpi.ui.components.chrome.RipDpiPanelHeader
import com.poyka.ripdpi.ui.components.foundation.localizedInteger
import com.poyka.ripdpi.ui.components.indicators.RipDpiCompactMetrics
import com.poyka.ripdpi.ui.components.indicators.RipDpiProgressBar
import com.poyka.ripdpi.ui.components.scaffold.RipDpiContentScreenScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import kotlinx.collections.immutable.persistentListOf
import java.text.NumberFormat

private const val MillisPerMinute = 60_000L
private const val LossFractionDigits = 9

@Composable
fun ConnectionHealthRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ConnectionHealthViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ConnectionHealthScreen(
        uiState = uiState,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun ConnectionHealthScreen(
    uiState: ConnectionHealthUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RipDpiContentScreenScaffold(
        title = stringResource(R.string.title_connection_health),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = onBack,
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.ConnectionHealth)),
    ) {
        if (!uiState.hasData) {
            // Nothing is measured yet: one empty state stands in for every section.
            RipDpiEmptyState(
                icon = RipDpiIcons.NetworkCheck,
                fillViewport = true,
                title = stringResource(R.string.connection_health_empty_title),
                body = stringResource(R.string.connection_health_empty_body),
            )
        } else {
            ConnectionHealthSummary(uiState)
            // A card states its source only when no card above it has stated the same source.
            val stated = mutableListOf<RuntimeMeasurementSource?>()
            if (uiState.qualitySampleCount != null) stated += uiState.qualitySource
            if (uiState.latencyDistributions.isNotEmpty()) {
                LatencyDistributionsCard(
                    distributions = uiState.latencyDistributions,
                    source = uiState.latencySource,
                    showSource = uiState.latencySource !in stated,
                )
                stated += uiState.latencySource
            }
            uiState.dnsCounters?.let { counters ->
                DnsCountersCard(counters, uiState.dnsSource, showSource = uiState.dnsSource !in stated)
            }
            DestinationRows(uiState)
        }
    }
}

@Composable
private fun DestinationRows(uiState: ConnectionHealthUiState) {
    // A destination without samples has nothing to show, and the window caption belongs to the rows.
    val rows = uiState.rows.filter { it.totalCount > 0L }
    if (rows.isEmpty()) return
    MeasurementCaption(
        stringResource(
            R.string.measurement_observation_scope,
            uiState.observationWindowMillis / MillisPerMinute,
            uiState.observationLimit,
            uiState.observedAt.takeIf { it > 0L }?.let { measurementTimestamp(it) }
                ?: stringResource(R.string.diagnostics_field_unknown),
        ),
    )
    rows.forEach { row -> ConnectionHealthRow(row = row) }
}

@Composable
private fun ConnectionHealthSummary(uiState: ConnectionHealthUiState) {
    val loss =
        uiState.qualityLossPercent?.let {
            NumberFormat
                .getNumberInstance(LocalLocale.current.platformLocale)
                .apply {
                    maximumFractionDigits = LossFractionDigits
                }.format(it.toString().toBigDecimal())
        }
    val qualityLine =
        when {
            uiState.qualityLossPercent != null && uiState.qualityRttP50Ms != null -> {
                stringResource(
                    R.string.connection_health_quality_format,
                    loss ?: "—",
                    uiState.qualityRttP50Ms,
                )
            }

            uiState.qualityLossPercent != null -> {
                stringResource(R.string.connection_health_quality_loss_format, loss ?: "—")
            }

            uiState.qualityRttP50Ms != null -> {
                stringResource(R.string.measurement_quality_rtt, uiState.qualityRttP50Ms)
            }

            else -> {
                stringResource(R.string.connection_health_quality_waiting)
            }
        }
    RipDpiCard(variant = RipDpiCardVariant.Tonal) {
        RipDpiPanelHeader(title = stringResource(R.string.connection_health_summary_title))
        Text(
            text = qualityLine,
            style = RipDpiThemeTokens.type.body,
            color = RipDpiThemeTokens.colors.mutedForeground,
        )
        if (uiState.qualitySampleCount != null) {
            MeasurementCaption(
                pluralStringResource(
                    R.plurals.measurement_quality_samples,
                    uiState.qualitySampleCount.toInt(),
                    uiState.qualitySampleCount,
                    uiState.qualityJitterMs?.toString() ?: "—",
                ),
            )
            MeasurementCaption(
                uiState.qualityWindowStartAtMs?.let {
                    stringResource(R.string.measurement_quality_window, measurementTimestamp(it))
                } ?: stringResource(R.string.measurement_window_unknown),
            )
            uiState.qualityRttP95Ms?.let {
                MeasurementCaption(stringResource(R.string.measurement_quality_p95, it))
            }
            MeasurementSource(uiState.qualitySource)
            MeasurementHelp(stringResource(R.string.measurement_quality_meaning))
        }
    }
}

@Composable
private fun ConnectionHealthRow(row: ConnectionHealthRowUiState) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val rate = row.successRatePercent
    RipDpiCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Column {
                Text(
                    text = row.destinationClass.label(),
                    style = RipDpiThemeTokens.type.bodyEmphasis,
                    color = colors.foreground,
                )
                Text(
                    text = row.activeStrategy ?: stringResource(R.string.connection_health_strategy_waiting),
                    style = RipDpiThemeTokens.type.secondaryBody,
                    color = colors.mutedForeground,
                )
            }
            Text(
                text =
                    rate?.let { stringResource(R.string.connection_health_rate_format, it) }
                        ?: stringResource(R.string.connection_health_rate_unknown),
                style = RipDpiThemeTokens.type.screenTitleEmphasis,
                color = colors.foreground,
            )
        }
        RipDpiProgressBar(progress = (rate ?: 0) / 100f)
        RipDpiCompactMetrics(
            metrics =
                persistentListOf(
                    stringResource(R.string.connection_health_successes) to localizedInteger(row.successCount),
                    stringResource(R.string.connection_health_failures) to localizedInteger(row.failureCount),
                    stringResource(R.string.connection_health_samples) to localizedInteger(row.totalCount),
                ),
        )
    }
}

@Composable
private fun ConnectionHealthDestinationClass.label(): String =
    when (this) {
        ConnectionHealthDestinationClass.VK -> {
            stringResource(R.string.connection_health_destination_vk)
        }

        ConnectionHealthDestinationClass.YOUTUBE -> {
            stringResource(R.string.connection_health_destination_youtube)
        }

        ConnectionHealthDestinationClass.TELEGRAM -> {
            stringResource(R.string.connection_health_destination_telegram)
        }

        ConnectionHealthDestinationClass.GENERIC_TLS -> {
            stringResource(R.string.connection_health_destination_generic_tls)
        }
    }

@Composable
private fun LatencyDistributionsCard(
    distributions: List<LatencyDistributionUiState>,
    source: RuntimeMeasurementSource?,
    showSource: Boolean,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    RipDpiCard {
        RipDpiPanelHeader(title = stringResource(R.string.connection_health_latency_section_title))
        if (showSource) MeasurementSource(source)
        MeasurementHelp(
            stringResource(R.string.connection_health_latency_caption),
            stringResource(R.string.measurement_percentiles_meaning),
            stringResource(R.string.measurement_runtime_scope),
        )
        distributions.forEach { distribution ->
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Text(
                    text = distribution.kind.label(),
                    style = RipDpiThemeTokens.type.bodyEmphasis,
                    color = colors.foreground,
                )
                PercentileBar(label = "p50", valueMs = distribution.p50Ms, scaleMs = distribution.scaleMs)
                PercentileBar(label = "p95", valueMs = distribution.p95Ms, scaleMs = distribution.scaleMs)
                PercentileBar(label = "p99", valueMs = distribution.p99Ms, scaleMs = distribution.scaleMs)
                Text(
                    text =
                        pluralStringResource(
                            R.plurals.connection_health_latency_range_format,
                            distribution.count.toInt(),
                            distribution.minMs,
                            distribution.maxMs,
                            distribution.count,
                        ),
                    style = RipDpiThemeTokens.type.caption,
                    color = colors.mutedForeground,
                )
            }
        }
    }
}

@Composable
private fun PercentileBar(
    label: String,
    valueMs: Long,
    scaleMs: Long,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val fraction = (valueMs.toFloat() / scaleMs.toFloat()).coerceIn(0f, 1f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = RipDpiThemeTokens.type.monoSmall,
            color = colors.mutedForeground,
        )
        RipDpiProgressBar(
            progress = fraction,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.connection_health_latency_value_ms, valueMs),
            style = RipDpiThemeTokens.type.monoSmall,
            color = colors.foreground,
        )
    }
}

@Composable
private fun DnsCountersCard(
    counters: DnsCountersUiState,
    source: RuntimeMeasurementSource?,
    showSource: Boolean,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    RipDpiCard {
        RipDpiPanelHeader(title = stringResource(R.string.connection_health_dns_section_title))
        if (showSource) MeasurementSource(source)
        MeasurementHelp(stringResource(R.string.measurement_runtime_scope))
        counters.cacheHitRatePercent?.let { rate ->
            Text(
                text = stringResource(R.string.connection_health_dns_hit_rate_format, rate),
                style = RipDpiThemeTokens.type.caption,
                color = colors.mutedForeground,
            )
        }
        RipDpiCompactMetrics(
            metrics =
                persistentListOf(
                    stringResource(R.string.connection_health_dns_queries) to counters.queriesTotal.toString(),
                    stringResource(R.string.connection_health_dns_cache_hits) to counters.cacheHits.toString(),
                    stringResource(R.string.connection_health_dns_cache_misses) to counters.cacheMisses.toString(),
                    stringResource(R.string.connection_health_dns_failures) to counters.failuresTotal.toString(),
                ),
            modifier = Modifier.padding(top = spacing.xs),
        )
    }
}

@Composable
private fun LatencyDistributionKind.label(): String =
    when (this) {
        LatencyDistributionKind.DnsResolution -> stringResource(R.string.connection_health_latency_dns)
        LatencyDistributionKind.TcpConnect -> stringResource(R.string.connection_health_latency_tcp)
        LatencyDistributionKind.TlsHandshake -> stringResource(R.string.connection_health_latency_tls)
    }

@Preview(
    showBackground = true,
    widthDp = 420,
    heightDp = 900,
)
@Composable
private fun ConnectionHealthScreenPreview() {
    RipDpiTheme {
        ConnectionHealthScreen(uiState = previewConnectionHealthUiState(), onBack = {})
    }
}
