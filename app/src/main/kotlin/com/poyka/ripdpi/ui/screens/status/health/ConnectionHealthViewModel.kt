package com.poyka.ripdpi.ui.screens.status.health

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.poyka.ripdpi.data.LatencyDistributions
import com.poyka.ripdpi.data.LatencyPercentiles
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthBucket
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthDestinationClass
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthObservationPolicy
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthRepository
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthSnapshot
import com.poyka.ripdpi.service.telemetry.snapshot.DnsCounterSnapshot
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeMeasurementSource
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryInsights
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryInsightsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class ConnectionHealthUiState(
    val rows: ImmutableList<ConnectionHealthRowUiState> =
        ConnectionHealthDestinationClass.entries
            .map { destinationClass ->
                ConnectionHealthRowUiState(destinationClass = destinationClass)
            }.toImmutableList(),
    val qualityLossPercent: Float? = null,
    val qualityRttP50Ms: Long? = null,
    val qualityRttP95Ms: Long? = null,
    val qualityJitterMs: Long? = null,
    val qualitySampleCount: Long? = null,
    val qualityWindowStartAtMs: Long? = null,
    val qualitySource: RuntimeMeasurementSource? = null,
    val latencySource: RuntimeMeasurementSource? = null,
    val dnsSource: RuntimeMeasurementSource? = null,
    val observationWindowMillis: Long = ConnectionHealthObservationPolicy.WindowMillis,
    val observationLimit: Int = ConnectionHealthObservationPolicy.Limit,
    val latencyDistributions: ImmutableList<LatencyDistributionUiState> = persistentListOf(),
    val dnsCounters: DnsCountersUiState? = null,
    val observedAt: Long = 0L,
) {
    val hasData: Boolean
        get() =
            rows.any { it.totalCount > 0L } || qualityLossPercent != null || qualityRttP50Ms != null ||
                hasRuntimeTelemetry

    val hasRuntimeTelemetry: Boolean
        get() = latencyDistributions.isNotEmpty() || dnsCounters != null
}

enum class LatencyDistributionKind { DnsResolution, TcpConnect, TlsHandshake }

/**
 * One latency-distribution histogram (DNS / TCP / TLS) projected from
 * [com.poyka.ripdpi.data.LatencyPercentiles]. All values are milliseconds; percentiles are
 * HdrHistogram bucket-quantised, so they are an approximate distribution rather than raw samples.
 */
data class LatencyDistributionUiState(
    val kind: LatencyDistributionKind,
    val p50Ms: Long,
    val p95Ms: Long,
    val p99Ms: Long,
    val minMs: Long,
    val maxMs: Long,
    val count: Long,
) {
    /** Upper bound used to normalise the percentile bars; never zero so the bar math is safe. */
    val scaleMs: Long
        get() = maxOf(p99Ms, maxMs, 1L)
}

data class DnsCountersUiState(
    val queriesTotal: Long,
    val cacheHits: Long,
    val cacheMisses: Long,
    val failuresTotal: Long,
) {
    val cacheHitRatePercent: Int?
        get() = (cacheHits + cacheMisses).takeIf { it > 0L }?.let { lookups -> ((cacheHits * 100L) / lookups).toInt() }
}

data class ConnectionHealthRowUiState(
    val destinationClass: ConnectionHealthDestinationClass,
    val activeStrategy: String? = null,
    val successCount: Long = 0L,
    val failureCount: Long = 0L,
    val attributedCount: Long = 0L,
    val lastUpdatedAt: Long = 0L,
) {
    val totalCount: Long
        get() = successCount + failureCount

    val successRatePercent: Int?
        get() = totalCount.takeIf { it > 0L }?.let { total -> ((successCount * 100L) / total).toInt() }
}

@HiltViewModel
class ConnectionHealthViewModel
    @Inject
    constructor(
        repository: ConnectionHealthRepository,
        runtimeTelemetryInsightsRepository: RuntimeTelemetryInsightsRepository,
    ) : ViewModel() {
        val uiState: StateFlow<ConnectionHealthUiState> =
            combine(
                repository.snapshots,
                runtimeTelemetryInsightsRepository.insights,
            ) { snapshot, insights -> toUiState(snapshot, insights) }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5_000),
                    initialValue = ConnectionHealthUiState(),
                )
    }

private fun toUiState(
    snapshot: ConnectionHealthSnapshot,
    insights: RuntimeTelemetryInsights,
): ConnectionHealthUiState {
    // Without a connect sample or nonzero loss, the window holds only the retransmit tracker's
    // zero-segment 0%, which is no estimate; the card then shows its waiting state instead.
    val quality = snapshot.quality?.takeIf { it.sampleCount > 0L || it.lossPct > 0f }
    return ConnectionHealthUiState(
        rows = snapshot.buckets.map(ConnectionHealthBucket::toRowUiState).toImmutableList(),
        qualityLossPercent = quality?.lossPct,
        qualityRttP50Ms = quality?.takeIf { it.sampleCount > 0L }?.rttP50Ms,
        qualityRttP95Ms = quality?.takeIf { it.sampleCount > 0L }?.rttP95Ms,
        qualityJitterMs = quality?.takeIf { it.sampleCount > 0L }?.jitterMs,
        qualitySampleCount = quality?.sampleCount,
        qualityWindowStartAtMs = quality?.windowStartAtMs?.takeIf { it > 0L },
        qualitySource = snapshot.qualitySource,
        latencySource = insights.latencySource,
        dnsSource = insights.dnsSource,
        observationWindowMillis = snapshot.observationWindowMillis,
        observationLimit = snapshot.observationLimit,
        latencyDistributions = insights.latencyDistributions.toUiStates().toImmutableList(),
        dnsCounters = insights.dnsCounters?.takeIf { it.hasData }?.toUiState(),
        observedAt = snapshot.observedAt,
    )
}

private fun LatencyDistributions?.toUiStates(): List<LatencyDistributionUiState> {
    if (this == null) return emptyList()
    return buildList {
        dnsResolution?.toUiState(LatencyDistributionKind.DnsResolution)?.let(::add)
        tcpConnect?.toUiState(LatencyDistributionKind.TcpConnect)?.let(::add)
        tlsHandshake?.toUiState(LatencyDistributionKind.TlsHandshake)?.let(::add)
    }
}

private fun LatencyPercentiles.toUiState(kind: LatencyDistributionKind): LatencyDistributionUiState? =
    takeIf { count > 0L }?.let {
        LatencyDistributionUiState(
            kind = kind,
            p50Ms = p50,
            p95Ms = p95,
            p99Ms = p99,
            minMs = min,
            maxMs = max,
            count = count,
        )
    }

private fun DnsCounterSnapshot.toUiState(): DnsCountersUiState =
    DnsCountersUiState(
        queriesTotal = queriesTotal,
        cacheHits = cacheHits,
        cacheMisses = cacheMisses,
        failuresTotal = failuresTotal,
    )

private fun ConnectionHealthBucket.toRowUiState(): ConnectionHealthRowUiState =
    ConnectionHealthRowUiState(
        destinationClass = destinationClass,
        activeStrategy = activeStrategy,
        successCount = successCount,
        failureCount = failureCount,
        attributedCount = attributedCount,
        lastUpdatedAt = lastUpdatedAt,
    )
