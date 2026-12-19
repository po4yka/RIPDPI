package com.poyka.ripdpi.diagnostics.export

import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRedactor
import com.poyka.ripdpi.diagnostics.model.ConnectivityAssessment
import com.poyka.ripdpi.diagnostics.model.ConnectivityAssessmentCode
import com.poyka.ripdpi.diagnostics.model.ConnectivityServiceRuntimeAssessment
import com.poyka.ripdpi.diagnostics.model.RuntimeComponentSummary
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityActivePathCoverage
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityComparedStage
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityPathComparison
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityStageMeasurement
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityStageOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DiagnosticsArchivePathComparisonRedactionTest {
    private val json = diagnosticsTestJson()
    private val redactor = DiagnosticsArchiveRedactor(json)

    @Test
    fun `path comparison export keeps outcomes and counts and redacts target identities`() {
        val target = "private-recovery.example"
        val stage =
            ConnectivityComparedStage(
                target = target,
                stage = "http",
                control = false,
                raw = ConnectivityStageMeasurement(ConnectivityStageOutcome.FAILED, 2),
                inPath = ConnectivityStageMeasurement(ConnectivityStageOutcome.SUCCEEDED, 1),
            )
        val assessment =
            ConnectivityAssessment(
                assessmentCode = ConnectivityAssessmentCode.RAW_NETWORK_SELECTIVE_BLOCKING,
                assessmentSummary = "Paired observations",
                confidence = "medium",
                pathComparison =
                    ConnectivityPathComparison(
                        completeRawReports = 2,
                        incompleteRawReports = 0,
                        activePathCoverage = ConnectivityActivePathCoverage.COMPLETE,
                        stages = listOf(stage),
                        unmeasuredTargets = listOf("missing-private.example"),
                        httpRecoveredTargets = listOf(target),
                    ),
            )

        val sanitized = requireNotNull(redactor.redact(assessment))
        val comparison = requireNotNull(sanitized.pathComparison)

        assertEquals(stage.copy(target = "redacted"), comparison.stages.single())
        assertEquals(1, comparison.httpRecoveredTargets.size)
        val encoded = json.encodeToString(sanitized)
        assertFalse(encoded.contains(target))
        assertFalse(encoded.contains("missing-private.example"))
    }

    @Test
    fun `connectivity export redacts runtime component addresses and errors`() {
        val relayServer = "relay-private.example:443"
        val relayIp = "198.51.100.7"
        val component =
            RuntimeComponentSummary(
                state = "running",
                lastError = "handshake with $relayIp failed",
                protocolKind = "vless",
                listenerAddress = "127.0.0.1:10808",
                upstreamAddress = relayServer,
            )
        val assessment =
            ConnectivityAssessment(
                assessmentCode = ConnectivityAssessmentCode.RAW_NETWORK_SELECTIVE_BLOCKING,
                assessmentSummary = "Paired observations",
                confidence = "medium",
                serviceRuntimeAssessment =
                    ConnectivityServiceRuntimeAssessment(
                        proxy = component,
                        tunnel = component,
                        relay = component,
                        warp = component,
                    ),
            )

        val sanitized = requireNotNull(redactor.redact(assessment))
        val encoded = json.encodeToString(sanitized)

        assertFalse(encoded.contains("relay-private.example"))
        assertFalse(encoded.contains(relayIp))
        assertFalse(encoded.contains("127.0.0.1:10808"))
        assertEquals("vless", sanitized.serviceRuntimeAssessment.relay?.protocolKind)
        assertEquals("redacted", sanitized.serviceRuntimeAssessment.relay?.upstreamAddress)
    }
}
