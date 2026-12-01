package com.poyka.ripdpi.diagnostics.strategy

import com.poyka.ripdpi.diagnostics.application.execution.scanReportWithStrategyProbe
import com.poyka.ripdpi.diagnostics.finalization.scanReportWithStrategyProbe
import com.poyka.ripdpi.diagnostics.finalization.scanWorkflowAuditAssessment
import com.poyka.ripdpi.diagnostics.finalization.validRecommendedProxyConfigJson
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditAssessment
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeDomainOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticsBackgroundAutoPersistEligibilityTest {
    @Test
    fun `high confidence strong coverage is eligible`() {
        assertEquals(BackgroundAutoPersistEligibility.Eligible, eligibility())
    }

    @Test
    fun `not applicable candidates do not reduce measured coverage`() {
        val assessment =
            scanWorkflowAuditAssessment().copy(
                coverage =
                    scanWorkflowAuditAssessment().coverage.copy(
                        tcpCandidatesPlanned = 4,
                        tcpCandidatesExecuted = 2,
                        tcpCandidatesNotApplicable = 2,
                        quicCandidatesPlanned = 3,
                        quicCandidatesExecuted = 2,
                        quicCandidatesNotApplicable = 1,
                    ),
            )

        assertEquals(BackgroundAutoPersistEligibility.Eligible, eligibility(assessment))
    }

    @Test
    fun `planned control label without successful control outcome is rejected`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                auditAssessment = scanWorkflowAuditAssessment(),
                pilotBucketLabels = listOf("control:neutral:success"),
                tcpDomainOutcomes = emptyList(),
            )

        val eligibility =
            evaluateBackgroundAutoPersistEligibility(
                requireNotNull(report.strategyProbeReport),
            )

        assertEquals(
            BackgroundAutoPersistEligibility.Rejected(
                BackgroundAutoPersistRejectionReason.MISSING_CONTROL_EVIDENCE,
            ),
            eligibility,
        )
    }

    @Test
    fun `failed control outcome is rejected`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                auditAssessment = scanWorkflowAuditAssessment(),
                tcpDomainOutcomes =
                    listOf(
                        StrategyProbeDomainOutcome(
                            domain = "control.example",
                            succeeded = false,
                            isControl = true,
                        ),
                    ),
            )

        assertRejected(
            BackgroundAutoPersistRejectionReason.MISSING_CONTROL_EVIDENCE,
            evaluateBackgroundAutoPersistEligibility(
                requireNotNull(report.strategyProbeReport),
            ),
        )
    }

    @Test
    fun `successful non control outcome is rejected`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                auditAssessment = scanWorkflowAuditAssessment(),
                tcpDomainOutcomes =
                    listOf(
                        StrategyProbeDomainOutcome(
                            domain = "blocked.example",
                            succeeded = true,
                            isControl = false,
                        ),
                    ),
            )

        assertRejected(
            BackgroundAutoPersistRejectionReason.MISSING_CONTROL_EVIDENCE,
            evaluateBackgroundAutoPersistEligibility(
                requireNotNull(report.strategyProbeReport),
            ),
        )
    }

    @Test
    fun `missing audit assessment is rejected`() {
        assertRejected(
            reason = BackgroundAutoPersistRejectionReason.MISSING_AUDIT_ASSESSMENT,
            actual = eligibility(assessment = null),
        )
    }

    @Test
    fun `medium confidence is rejected`() {
        val assessment = scanWorkflowAuditAssessment().withConfidence(StrategyProbeAuditConfidenceLevel.MEDIUM)
        assertRejected(
            BackgroundAutoPersistRejectionReason.LOW_CONFIDENCE,
            eligibility(assessment),
        )
    }

    @Test
    fun `low confidence is rejected`() {
        val assessment = scanWorkflowAuditAssessment().withConfidence(StrategyProbeAuditConfidenceLevel.LOW)
        assertRejected(
            BackgroundAutoPersistRejectionReason.LOW_CONFIDENCE,
            eligibility(assessment),
        )
    }

    @Test
    fun `insufficient matrix coverage is rejected`() {
        val assessment = scanWorkflowAuditAssessment().withCoverage(matrixCoveragePercent = 74)
        assertRejected(
            BackgroundAutoPersistRejectionReason.INSUFFICIENT_MATRIX_COVERAGE,
            eligibility(assessment),
        )
    }

    @Test
    fun `insufficient winner coverage is rejected`() {
        val assessment = scanWorkflowAuditAssessment().withCoverage(winnerCoveragePercent = 49)
        assertRejected(
            BackgroundAutoPersistRejectionReason.INSUFFICIENT_WINNER_COVERAGE,
            eligibility(assessment),
        )
    }

    @Test
    fun `missing winner target success is rejected`() {
        assertRejected(
            BackgroundAutoPersistRejectionReason.NO_WINNER_TARGET_SUCCESS,
            eligibility(tcpSucceededTargets = 0, quicSucceededTargets = 0),
        )
    }

    private fun eligibility(
        assessment: StrategyProbeAuditAssessment? = scanWorkflowAuditAssessment(),
        tcpSucceededTargets: Int = 1,
        quicSucceededTargets: Int = 1,
    ): BackgroundAutoPersistEligibility {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                auditAssessment = assessment,
                tcpSucceededTargets = tcpSucceededTargets,
                quicSucceededTargets = quicSucceededTargets,
            )
        return evaluateBackgroundAutoPersistEligibility(
            requireNotNull(report.strategyProbeReport),
        )
    }

    private fun assertRejected(
        reason: BackgroundAutoPersistRejectionReason,
        actual: BackgroundAutoPersistEligibility,
    ) {
        assertEquals(BackgroundAutoPersistEligibility.Rejected(reason), actual)
    }

    private fun StrategyProbeAuditAssessment.withConfidence(level: StrategyProbeAuditConfidenceLevel) =
        copy(confidence = confidence.copy(level = level))

    private fun StrategyProbeAuditAssessment.withCoverage(
        matrixCoveragePercent: Int = coverage.matrixCoveragePercent,
        winnerCoveragePercent: Int = coverage.winnerCoveragePercent,
    ) = copy(
        coverage =
            coverage.copy(
                matrixCoveragePercent = matrixCoveragePercent,
                winnerCoveragePercent = winnerCoveragePercent,
            ),
    )
}
