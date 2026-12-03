package com.poyka.ripdpi.ui.feature.diagnostics.network

import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptResult
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainVerdict
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ByteBasis
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Confirmation
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16RepeatReason
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16RepeatVerdict
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Stage
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferAttempt
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferDirection
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferOutcome
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Verdict
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.toDpiSuiteProbeRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.toTcp16UiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.toUiModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DiagnosticsTcp16TransferUiTest {
    private val strings = ResourceStringResolver()
    private val stall =
        Tcp16TransferAttempt(
            Tcp16TransferDirection.DOWNLOAD,
            Tcp16Stage.READ_RESPONSE,
            Tcp16TransferOutcome.STALLED,
            txBytes = 0,
            rxBytes = 16384,
            rxElapsedMs = 912,
            peerIp = "192.0.2.15",
        )

    @Test
    fun domainReportsShowWhichTransferStalledAndWhichRecovered() {
        val complete = stall.copy(outcome = Tcp16TransferOutcome.COMPLETE, rxBytes = 32768, rxElapsedMs = 42)
        val evidence = Tcp16Confirmation(Tcp16RepeatVerdict.ISOLATED, stall, complete, complete.copy(rxElapsedMs = 51))
        val tls = AttemptResult(AttemptStatus.TCP16_BAND_TIMEOUT, confirmation = evidence)
        val ok = AttemptResult(AttemptStatus.OK)
        val results =
            listOf(DomainReachabilityResult("example.test", emptyList(), tls, ok, ok, DomainVerdict.TCP16_BAND))

        val standalone =
            results
                .toUiModel(0, strings)
                .rows
                .single()
                .tls13
        val suite = DpiSuiteProbeResult.DomainReachability(results).toDpiSuiteProbeRowUiModel(strings)
        assertEquals(standalone, suite.detailRows.single().detail)
        assertTrue(standalone.contains("Isolated transfer stall"))
        assertTrue(
            standalone.contains(
                "Initial attempt · Download · Read response · Stalled\nHTTP body · TX 0 B / n/a · RX 16384 B / 912 ms",
            ),
        )
        assertTrue(
            standalone.contains(
                "Repeat attempt · Download · Read response · Complete\nHTTP body · TX 0 B / n/a · RX 32768 B / 42 ms",
            ),
        )
        assertTrue(
            standalone.contains(
                "Control · speed.cloudflare.com · 32 KiB · Download · Read response · Complete\n" +
                    "HTTP body · TX 0 B / n/a · RX 32768 B / 51 ms",
            ),
        )
        assertFalse(standalone.contains("192.0.2.15"))
    }

    @Test
    fun trainReportsShowMeasuredHeaderBlocksAndUnavailableComparisons() {
        val train =
            stall.copy(
                direction = Tcp16TransferDirection.REQUEST_TRAIN,
                stage = Tcp16Stage.WRITE_REQUEST,
                byteBasis = Tcp16ByteBasis.HTTP1_HEADERS,
                txBytes = 15123,
                txElapsedMs = 17,
                rxBytes = null,
                rxElapsedMs = null,
            )
        val confirmation =
            Tcp16Confirmation(
                Tcp16RepeatVerdict.INCONCLUSIVE,
                train,
                null,
                null,
                Tcp16RepeatReason.NETWORK_SCOPE,
            )
        val target =
            Tcp16ProbeResult(
                targetId = "test",
                asn = "AS64500",
                provider = "Test",
                ip = "192.0.2.1",
                port = 443,
                alive = true,
                verdict = Tcp16Verdict.PADDED_TRAIN_INTERRUPTED,
                meanResponseMs = null,
                errorDetail = null,
                connectionCount = 1,
                confirmation = confirmation,
            )
        val results = listOf(target)

        val standalone = results.toTcp16UiModel(strings).transferDetails.single()
        val suite = DpiSuiteProbeResult.Tcp16(results).toDpiSuiteProbeRowUiModel(strings)
        assertEquals(standalone, suite.detailRows.single())
        assertTrue(standalone.detail.contains("Insufficient evidence\nCould not verify the same network"))
        assertTrue(standalone.detail.contains("Initial attempt · HEAD request train · Send request · Stalled"))
        assertTrue(standalone.detail.contains("HTTP/1 header blocks · TX 15123 B / 17 ms · RX n/a / n/a"))
        assertTrue(standalone.detail.contains("Repeat attempt · n/a\nControl · speed.cloudflare.com · 32 KiB · n/a"))

        val completed =
            listOf(
                target.copy(
                    verdict = Tcp16Verdict.OK,
                    transfer = train.copy(outcome = Tcp16TransferOutcome.COMPLETE),
                    confirmation = null,
                ),
            )
        val measured =
            DpiSuiteProbeResult
                .Tcp16(completed)
                .toDpiSuiteProbeRowUiModel(strings)
                .detailRows
                .single()
        assertEquals(DiagnosticsTone.Positive, measured.tone)
        assertTrue(measured.detail.contains("Initial attempt · HEAD request train · Send request · Complete"))
    }

    @Test
    fun reproducedTrainStallShowsIndependentDownloadControl() {
        val train =
            stall.copy(
                direction = Tcp16TransferDirection.REQUEST_TRAIN,
                byteBasis = Tcp16ByteBasis.HTTP1_HEADERS,
            )
        val control = stall.copy(outcome = Tcp16TransferOutcome.COMPLETE, rxBytes = 32768)
        val evidence = Tcp16Confirmation(Tcp16RepeatVerdict.REPRODUCED, train, train, control)
        val text = "".withTransferEvidence(train, evidence, strings)
        assertTrue(text.contains("Transfer stall reproduced"))
        assertTrue(text.contains("Repeat attempt · HEAD request train · Read response · Stalled"))
        assertTrue(text.contains("Control · speed.cloudflare.com · 32 KiB · Download · Read response · Complete"))
    }
}
