package com.poyka.ripdpi.diagnostics.strategy.direct

import com.poyka.ripdpi.data.network.DirectModeOutcome
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.data.network.DnsMode
import com.poyka.ripdpi.data.network.PreferredStack
import com.poyka.ripdpi.data.network.QuicMode
import com.poyka.ripdpi.data.network.TcpFamily
import com.poyka.ripdpi.data.network.TransportPolicy
import com.poyka.ripdpi.data.network.TransportPolicyEnvelope
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityRecord
import com.poyka.ripdpi.diagnostics.application.execution.scanReportWithStrategyProbe
import com.poyka.ripdpi.diagnostics.finalization.scanReportWithStrategyProbe
import com.poyka.ripdpi.diagnostics.finalization.scanWorkflowAuditAssessment
import com.poyka.ripdpi.diagnostics.finalization.validRecommendedProxyConfigJson
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectModePolicyPersistenceTest {
    @Test
    fun `dns plus one successful active attempt confirms transparent policy`() {
        val persisted =
            buildPersistableDirectPathObservations(
                report =
                    ScanReport(
                        sessionId = "session",
                        profileId = "profile",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = 10L,
                        finishedAt = 200L,
                        summary = "summary",
                        results =
                            listOf(
                                ProbeResult(
                                    probeType = "dns_integrity",
                                    target = "example.org",
                                    outcome = "dns_match",
                                    details =
                                        listOf(
                                            ProbeDetail("targetHost", "example.org"),
                                            ProbeDetail("dnsClassification", "CLEAN"),
                                            ProbeDetail("dnsAnswerClass", "CLEAN"),
                                        ),
                                ),
                                ProbeResult(
                                    probeType = "strategy_https",
                                    target = "example.org",
                                    outcome = "tls_ok",
                                    details =
                                        listOf(
                                            ProbeDetail("candidateId", "baseline_plain_direct"),
                                            ProbeDetail("targetHost", "example.org"),
                                        ),
                                ),
                            ),
                    ).withAcceptedStrategyEvidence(),
                existingRecords = emptyList(),
            ).single()
                .second

        assertEquals(DirectModeOutcome.TRANSPARENT_OK, persisted.transportPolicy?.outcome)
        assertEquals(200L, persisted.policyConfirmedAt)
        assertEquals(0, persisted.policyFailureCount)
    }

    @Test
    fun `candidate QUIC Initial reply does not persist a direct policy`() {
        val persisted =
            buildPersistableDirectPathObservations(
                report =
                    ScanReport(
                        sessionId = "session",
                        profileId = "profile",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = 10L,
                        finishedAt = 200L,
                        summary = "summary",
                        results =
                            listOf(
                                ProbeResult(
                                    probeType = "strategy_quic",
                                    target = "Candidate · example.org",
                                    outcome = "quic_initial_response",
                                    details =
                                        listOf(
                                            ProbeDetail("candidateId", "quic_sni_split"),
                                            ProbeDetail("targetHost", "example.org"),
                                        ),
                                ),
                            ),
                    ).withAcceptedStrategyEvidence(),
                existingRecords = emptyList(),
            )

        assertTrue(persisted.isEmpty())
    }

    @Test
    fun `single failed attempt only increments failure budget for previously confirmed policy`() {
        val persisted =
            buildPersistableDirectPathObservations(
                report =
                    ScanReport(
                        sessionId = "session",
                        profileId = "profile",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = 10L,
                        finishedAt = 200L,
                        summary = "summary",
                        results =
                            listOf(
                                ProbeResult(
                                    probeType = "strategy_https",
                                    target = "example.org",
                                    outcome = "tls_handshake_failed",
                                    details =
                                        listOf(
                                            ProbeDetail("candidateId", "baseline_plain_direct"),
                                            ProbeDetail("targetHost", "example.org"),
                                        ),
                                ),
                            ),
                    ).withAcceptedStrategyEvidence(),
                existingRecords =
                    listOf(
                        ServerCapabilityRecord(
                            scope = "direct_path",
                            fingerprintHash = "fp",
                            authority = "example.org",
                            transportPolicyEnvelope =
                                TransportPolicyEnvelope(
                                    policy =
                                        TransportPolicy(
                                            quicMode = QuicMode.HARD_DISABLE,
                                            preferredStack = PreferredStack.H2,
                                            dnsMode = DnsMode.SYSTEM,
                                            tcpFamily = TcpFamily.REC_PRE_SNI,
                                            outcome = DirectModeOutcome.TRANSPARENT_OK,
                                        ),
                                    ipSetDigest = "feedface",
                                    transportClass = DirectTransportClass.SNI_TLS_SUSPECT,
                                    reasonCode = DirectModeReasonCode.TCP_POST_CLIENT_HELLO_FAILURE,
                                ),
                            policyConfirmedAt = 50L,
                            policyFailureCount = 0,
                            updatedAt = 50L,
                        ),
                    ),
            ).single()
                .second

        assertNull(persisted.transportPolicy)
        assertEquals("feedface", persisted.ipSetDigest)
        assertEquals(1, persisted.policyFailureCount)
        assertNull(persisted.policyConfirmedAt)
    }

    @Test
    fun `two failed active attempts confirm no direct solution policy`() {
        val persisted =
            buildPersistableDirectPathObservations(
                report =
                    ScanReport(
                        sessionId = "session",
                        profileId = "profile",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = 10L,
                        finishedAt = 200L,
                        summary = "summary",
                        results =
                            listOf(
                                ProbeResult(
                                    probeType = "strategy_https",
                                    target = "example.org",
                                    outcome = "tls_handshake_failed",
                                    details =
                                        listOf(
                                            ProbeDetail("candidateId", "baseline_plain_direct"),
                                            ProbeDetail("targetHost", "example.org"),
                                        ),
                                ),
                                ProbeResult(
                                    probeType = "service_gateway",
                                    target = "example.org",
                                    outcome = "unreachable",
                                    details = listOf(ProbeDetail("targetHost", "example.org")),
                                ),
                            ),
                    ).withAcceptedStrategyEvidence(),
                existingRecords = emptyList(),
            ).single()
                .second

        assertNotNull(persisted.transportPolicy)
        assertEquals(DirectModeOutcome.NO_DIRECT_SOLUTION, persisted.transportPolicy?.outcome)
        assertEquals(200L, persisted.policyConfirmedAt)
        assertEquals(0, persisted.policyFailureCount)
    }

    @Test
    fun `partial evidence does not persist transport policy`() {
        val persisted =
            buildPersistableDirectPathObservations(
                report =
                    ScanReport(
                        sessionId = "session",
                        profileId = "dpi-detector-full",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = 10L,
                        finishedAt = 200L,
                        summary = "partial",
                        completionKind = ScanCompletionKind.PARTIAL_RESULTS,
                        results =
                            listOf(
                                ProbeResult(
                                    probeType = "strategy_quic",
                                    target = "example.org",
                                    outcome = "quic_error",
                                    details =
                                        listOf(
                                            ProbeDetail("candidateId", "baseline_plain_direct"),
                                            ProbeDetail("targetHost", "example.org"),
                                        ),
                                ),
                            ),
                    ),
                existingRecords = emptyList(),
            )

        assertTrue(persisted.isEmpty())
    }
}

private fun ScanReport.withAcceptedStrategyEvidence(): ScanReport =
    copy(
        strategyProbeReport =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                auditAssessment = scanWorkflowAuditAssessment(),
            ).strategyProbeReport,
    )
