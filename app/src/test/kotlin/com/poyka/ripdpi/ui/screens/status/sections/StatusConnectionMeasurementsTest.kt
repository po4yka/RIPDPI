package com.poyka.ripdpi.ui.screens.status.sections

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.ConnectionQualitySnapshot
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.status.RuntimeTelemetryStatus
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeMeasurementFreshness
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeMeasurementSource
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.state.RipDpiMeasurementTone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class StatusConnectionMeasurementsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun `measured RTT opens latency evidence`() {
        render(ConnectionQualitySnapshot(sampleCount = 12L, rttP50Ms = 32L, rttP95Ms = 64L), currentSource())
        node(R.string.vpn_quality_metric_rtt_p50).assertHasClickAction().performClick()
        composeRule
            .onNodeWithText(
                RuntimeEnvironment.getApplication().getString(R.string.measurement_quality_p95, 64L),
            ).assertExists()
    }

    @Test
    fun `empty default shows traffic without nominal RTT jitter or sample claims`() {
        render(ConnectionQualitySnapshot())
        node(R.string.status_quality_waiting).assertExists()
        node(R.string.status_quality_traffic_total).assertExists()
        node(R.string.vpn_quality_strip_nominal_title).assertDoesNotExist()
        node(R.string.vpn_quality_metric_loss).assertDoesNotExist()
        node(R.string.vpn_quality_metric_rtt_p50).assertDoesNotExist()
        node(R.string.vpn_quality_metric_jitter).assertDoesNotExist()
        composeRule.onNodeWithText("0 samples", substring = true).assertDoesNotExist()
        // Nothing was measured yet, so the action cannot claim a repeat.
        node(R.string.status_quality_measure).assertExists()
        node(R.string.vpn_quality_strip_reprobe).assertDoesNotExist()
    }

    @Test
    fun `connection health stays reachable when idle with nothing measured`() {
        var opened = 0
        composeRule.setContent {
            RipDpiTheme {
                StatusConnectionMeasurements(
                    quality = null,
                    source = null,
                    connected = false,
                    dataTransferred = 0L,
                    onReprobe = {},
                    onOpenConnectionHealth = { opened++ },
                )
            }
        }
        node(R.string.connection_health_summary_title).assertDoesNotExist()
        composeRule.onNodeWithTag(RipDpiTestTags.StatusConnectionHealthAction).assertHasClickAction().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `measured loss only shows fractional loss but no synthetic RTT or jitter`() {
        render(ConnectionQualitySnapshot(lossPct = 0.25f), currentSource())
        node(R.string.status_quality_partial).assertExists()
        node(R.string.vpn_quality_strip_reprobe).assertExists()
        node(R.string.vpn_quality_metric_loss).assertExists()
        node(R.string.vpn_quality_metric_rtt_p50).assertDoesNotExist()
        node(R.string.vpn_quality_metric_jitter).assertDoesNotExist()
        composeRule
            .onNodeWithText(
                RuntimeEnvironment.getApplication().getString(R.string.status_quality_metric_loss_format, 0.25f),
            ).assertExists()
    }

    @Test
    fun `an empty window with no samples does not claim zero loss`() {
        render(ConnectionQualitySnapshot(windowStartAtMs = 1_000L), currentSource())
        node(R.string.status_quality_partial).assertExists()
        node(R.string.vpn_quality_metric_loss).assertDoesNotExist()
        node(R.string.vpn_quality_metric_rtt_p50).assertDoesNotExist()
        node(R.string.vpn_quality_strip_nominal_title).assertDoesNotExist()
    }

    @Test
    fun `actual RTT samples rounded to zero remain visible`() {
        render(ConnectionQualitySnapshot(sampleCount = 1L), currentSource())
        node(R.string.vpn_quality_metric_rtt_p50).assertExists()
        node(R.string.vpn_quality_metric_jitter).assertExists()
        composeRule
            .onNodeWithText("1 RTT sample")
            .assertExists()
        node(R.string.status_quality_partial).assertExists()
    }

    @Test
    fun `stopped populated source shows last values not connected quality nominal`() {
        render(
            ConnectionQualitySnapshot(sampleCount = 20L, rttP50Ms = 30L),
            currentSource().copy(serviceStatus = AppStatus.Halted),
        )
        node(R.string.status_quality_last_values).assertExists()
        node(R.string.measurement_stopped).assertDoesNotExist()
        node(R.string.vpn_quality_strip_nominal_title).assertDoesNotExist()
        node(R.string.vpn_quality_metric_rtt_p50).assertExists()
    }

    @Test
    fun `only current sufficiently sampled quality can get nominal assessment`() {
        val quality = ConnectionQualitySnapshot(sampleCount = 12L)
        assertEquals(
            R.string.vpn_quality_strip_nominal_title,
            resolveStatusMeasurementSummary(quality, RuntimeMeasurementFreshness.Current).title,
        )
        listOf(
            null,
            RuntimeMeasurementFreshness.Unknown,
            RuntimeMeasurementFreshness.Stopped,
            RuntimeMeasurementFreshness.Stale,
            RuntimeMeasurementFreshness.Error,
        ).forEach {
            assertEquals(R.string.status_quality_last_values, resolveStatusMeasurementSummary(quality, it).body)
        }
        assertEquals(
            R.string.status_quality_partial,
            resolveStatusMeasurementSummary(quality.copy(sampleCount = 11L), RuntimeMeasurementFreshness.Current).body,
        )
    }

    @Test
    fun `waiting partial and historical measurements keep neutral treatment`() {
        val measured = ConnectionQualitySnapshot(sampleCount = 12L, lossPct = 100f)
        listOf(
            resolveStatusMeasurementSummary(null, null),
            resolveStatusMeasurementSummary(
                ConnectionQualitySnapshot(sampleCount = 1L),
                RuntimeMeasurementFreshness.Current,
            ),
            resolveStatusMeasurementSummary(measured, RuntimeMeasurementFreshness.Stopped),
            resolveStatusMeasurementSummary(measured, RuntimeMeasurementFreshness.Stale),
            resolveStatusMeasurementSummary(measured, RuntimeMeasurementFreshness.Unknown),
        ).forEach { assertEquals(RipDpiMeasurementTone.Nominal, it.tone) }
        assertEquals(
            RipDpiMeasurementTone.Critical,
            resolveStatusMeasurementSummary(measured, RuntimeMeasurementFreshness.Current).tone,
        )
        assertEquals(
            RipDpiMeasurementTone.Warning,
            resolveStatusMeasurementSummary(measured.copy(lossPct = 3f), RuntimeMeasurementFreshness.Current).tone,
        )
    }

    private fun render(
        quality: ConnectionQualitySnapshot,
        source: RuntimeMeasurementSource? = null,
    ) {
        composeRule.setContent {
            RipDpiTheme {
                StatusConnectionMeasurements(
                    quality,
                    source,
                    connected = true,
                    dataTransferred = 204_000L,
                    onReprobe = {},
                )
            }
        }
    }

    private fun currentSource() =
        RuntimeMeasurementSource(
            "proxy",
            System.currentTimeMillis(),
            AppStatus.Running,
            RuntimeTelemetryStatus(RuntimeTelemetryState.Snapshot),
        )

    private fun node(resource: Int) =
        composeRule.onNodeWithText(RuntimeEnvironment.getApplication().getString(resource))
}
