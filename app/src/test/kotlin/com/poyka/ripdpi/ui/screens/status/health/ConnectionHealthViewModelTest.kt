package com.poyka.ripdpi.ui.screens.status.health

import app.cash.turbine.test
import com.poyka.ripdpi.data.LatencyDistributions
import com.poyka.ripdpi.data.LatencyPercentiles
import com.poyka.ripdpi.data.status.ConnectionQualitySnapshot
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthBucket
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthDestinationClass
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthRepository
import com.poyka.ripdpi.service.telemetry.snapshot.ConnectionHealthSnapshot
import com.poyka.ripdpi.service.telemetry.snapshot.DnsCounterSnapshot
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryInsights
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetryInsightsRepository
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionHealthViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `empty quality does not assert zero loss or data`() =
        runTest {
            val viewModel =
                ConnectionHealthViewModel(
                    FakeConnectionHealthRepository(ConnectionHealthSnapshot(quality = ConnectionQualitySnapshot())),
                    FakeRuntimeTelemetryInsightsRepository(),
                )
            viewModel.uiState.test {
                val state = awaitItem()
                assertFalse(state.hasData)
                assertNull(state.qualityLossPercent)
                assertNull(state.qualitySampleCount)
                assertNull(state.qualityRttP50Ms)
                assertNull(state.qualityRttP95Ms)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `ui state maps seeded repository rates and quality`() =
        runTest {
            val repository =
                FakeConnectionHealthRepository(
                    ConnectionHealthSnapshot(
                        buckets =
                            listOf(
                                ConnectionHealthBucket(
                                    destinationClass = ConnectionHealthDestinationClass.YOUTUBE,
                                    activeStrategy = "quic:sni_split",
                                    successCount = 9,
                                    failureCount = 1,
                                    attributedCount = 4,
                                    lastUpdatedAt = 1_000L,
                                ),
                            ),
                        quality =
                            ConnectionQualitySnapshot(
                                lossPct = 10f,
                                rttP50Ms = 55,
                                rttP95Ms = 90,
                                sampleCount = 9,
                            ),
                        observedAt = 1_000L,
                    ),
                )
            val viewModel = ConnectionHealthViewModel(repository, FakeRuntimeTelemetryInsightsRepository())

            viewModel.uiState.test {
                val state = awaitItem()
                val youtube = state.rows.single()
                assertEquals(ConnectionHealthDestinationClass.YOUTUBE, youtube.destinationClass)
                assertEquals(90, youtube.successRatePercent)
                assertEquals("quic:sni_split", youtube.activeStrategy)
                assertEquals(10f, state.qualityLossPercent)
                assertEquals(55L, state.qualityRttP50Ms)
                assertEquals(90L, state.qualityRttP95Ms)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `ui state projects latency distributions and dns counters`() =
        runTest {
            val repository = FakeConnectionHealthRepository(ConnectionHealthSnapshot(observedAt = 2_000L))
            val insightsRepository =
                FakeRuntimeTelemetryInsightsRepository(
                    RuntimeTelemetryInsights(
                        latencyDistributions =
                            LatencyDistributions(
                                dnsResolution =
                                    LatencyPercentiles(p50 = 18, p95 = 44, p99 = 91, min = 6, max = 102, count = 312),
                                // tlsHandshake present but empty (count 0) must be filtered out.
                                tlsHandshake =
                                    LatencyPercentiles(p50 = 0, p95 = 0, p99 = 0, min = 0, max = 0, count = 0),
                            ),
                        dnsCounters =
                            DnsCounterSnapshot(
                                queriesTotal = 1_204,
                                cacheHits = 938,
                                cacheMisses = 266,
                                failuresTotal = 12,
                            ),
                    ),
                )
            val viewModel = ConnectionHealthViewModel(repository, insightsRepository)

            viewModel.uiState.test {
                val state = awaitItem()
                assertTrue(state.hasData)
                assertEquals(1, state.latencyDistributions.size)
                val dns = state.latencyDistributions.single()
                assertEquals(LatencyDistributionKind.DnsResolution, dns.kind)
                assertEquals(91L, dns.p99Ms)
                assertEquals(102L, dns.scaleMs)
                assertEquals(77, state.dnsCounters?.cacheHitRatePercent)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `zero loss window without samples is not an estimate`() =
        runTest {
            val viewModel =
                ConnectionHealthViewModel(
                    FakeConnectionHealthRepository(
                        ConnectionHealthSnapshot(quality = ConnectionQualitySnapshot(windowStartAtMs = 1_000L)),
                    ),
                    FakeRuntimeTelemetryInsightsRepository(),
                )
            viewModel.uiState.test {
                val state = awaitItem()
                assertFalse(state.hasData)
                assertNull(state.qualityLossPercent)
                assertNull(state.qualitySampleCount)
                assertNull(state.qualityWindowStartAtMs)
                assertNull(state.qualityRttP50Ms)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `loss only quality preserves fractions without inventing rtt samples`() =
        runTest {
            val viewModel =
                ConnectionHealthViewModel(
                    FakeConnectionHealthRepository(
                        ConnectionHealthSnapshot(
                            quality = ConnectionQualitySnapshot(lossPct = 0.25f, rttP50Ms = 99L, sampleCount = 0L),
                        ),
                    ),
                    FakeRuntimeTelemetryInsightsRepository(),
                )
            viewModel.uiState.test {
                val state = awaitItem()
                assertTrue(state.hasData)
                assertEquals(0.25f, state.qualityLossPercent)
                assertEquals(0L, state.qualitySampleCount)
                assertNull(state.qualityRttP50Ms)
                assertNull(state.qualityJitterMs)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `dns only snapshot counts as data and retains independent metadata`() =
        runTest {
            val source =
                com.poyka.ripdpi.service.telemetry.snapshot.RuntimeMeasurementSource(
                    "tunnel",
                    5_000L,
                    com.poyka.ripdpi.data.status.AppStatus.Halted,
                    com.poyka.ripdpi.data.status.RuntimeTelemetryStatus.NoData,
                )
            val viewModel =
                ConnectionHealthViewModel(
                    FakeConnectionHealthRepository(ConnectionHealthSnapshot()),
                    FakeRuntimeTelemetryInsightsRepository(
                        RuntimeTelemetryInsights(dnsCounters = DnsCounterSnapshot(1, 0, 1, 0), dnsSource = source),
                    ),
                )
            viewModel.uiState.test {
                val state = awaitItem()
                assertTrue(state.hasData)
                assertEquals(source, state.dnsSource)
                assertNull(state.latencySource)
                cancelAndIgnoreRemainingEvents()
            }
        }
}

private class FakeConnectionHealthRepository(
    initial: ConnectionHealthSnapshot,
) : ConnectionHealthRepository {
    override val snapshots: StateFlow<ConnectionHealthSnapshot> = MutableStateFlow(initial)
}

private class FakeRuntimeTelemetryInsightsRepository(
    initial: RuntimeTelemetryInsights = RuntimeTelemetryInsights(),
) : RuntimeTelemetryInsightsRepository {
    override val insights: StateFlow<RuntimeTelemetryInsights> = MutableStateFlow(initial)
}
