package com.poyka.ripdpi.diagnostics.presentation

import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.diagnostics.domain.decodeStoredEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toSessionProjection
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRedactor
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanTerminationReason
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditAssessment
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidence
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditCoverage
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRecommendation
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeTargetSelection
import com.poyka.ripdpi.diagnostics.model.network.SystemPrivateDnsStatus
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyEmitterTier
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.serialization.RipDpiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsSummaryProjectorTest {
    @Test
    fun `export preserves control outcomes in current partial and legacy reports`() {
        val legacyDiagnosis = """{"code":"quic_initial_unobserved","summary":"No Initial reply"}"""
        val currentDiagnoses =
            """
            {"code":"verified","summary":"Recorded control","controlValidated":true},
            {"code":"failed","summary":"Recorded control","controlValidated":false},
            {"code":"partial","summary":"No control","controlValidated":null}
            """.trimIndent()
        val current = renderStoredReport(schemaVersion = 11, diagnoses = currentDiagnoses, terminated = true)
        assertEquals(
            listOf("controlStatus=passed", "controlStatus=failed", "controlStatus=unknown"),
            current.lineSequence().filter { it.startsWith("controlStatus=") }.toList(),
        )
        assertTrue("completionKind=TERMINATED" in current)
        assertFalse("quicInitialLimit=" in current)

        val legacy = renderStoredReport(schemaVersion = 10, diagnoses = legacyDiagnosis, terminated = false)
        assertTrue("controlStatus=unknown" in legacy)
        val initialLimit = "QUIC Initial exchange only. This probe does not test a complete HTTP/3 request."
        assertTrue("quicInitialLimit=$initialLimit" in legacy)
    }

    @Test
    fun `partial export labels QUIC Initial even when only probe rows survived`() {
        val probe = ProbeResultEntity("result", "scan", "quic_reachability", "example.test", "quic_timeout", "[]", 1L)
        val document = project(selectedResults = listOf(probe))
        assertTrue(document.reportMetadata.lines.any { it.startsWith("quicInitialLimit=") })
        assertFalse(
            project(selectedResults = listOf(probe.copy(probeType = "http3")))
                .reportMetadata.lines
                .any { it.startsWith("quicInitialLimit=") },
        )
    }

    @Test
    fun `export distinguishes interface MTU and unknown capabilities on legacy snapshots`() {
        val snapshot =
            NetworkSnapshotModel(
                transport = "wifi",
                capabilities = emptyList(),
                dnsServers = emptyList(),
                privateDnsMode = "system",
                mtu = 1500,
                localAddresses = emptyList(),
                publicIp = null,
                publicAsn = null,
                captivePortalDetected = false,
                networkValidated = false,
                systemPrivateDnsStatus = SystemPrivateDnsStatus.ABSENT.wireValue,
                capturedAt = 1L,
            )
        val legacy = project(snapshot = snapshot).environment.lines
        assertTrue("interfaceMtuBytes=1500" in legacy)
        assertTrue("interfaceMtuLimit=Path MTU is outside the scope of this snapshot." in legacy)
        assertTrue("validated=unknown" in legacy)
        assertTrue("captivePortal=unknown" in legacy)
        assertTrue("privateDns=unknown" in legacy)
        val redactor = DiagnosticsArchiveRedactor(RipDpiJson)
        val redactedLegacy = redactor.redact(snapshot)
        assertEquals("unknown", redactedLegacy.privateDnsMode)
        assertEquals(SystemPrivateDnsStatus.UNKNOWN.wireValue, redactedLegacy.systemPrivateDnsStatus)

        val off = snapshot.copy(privateDnsMode = "off")
        assertTrue("privateDns=off" in project(snapshot = off).environment.lines)
        assertEquals("off", redactor.redact(off).privateDnsMode)

        val strict = snapshot.copy(privateDnsMode = "resolver.example.test")
        assertTrue("privateDns=strict" in project(snapshot = strict).environment.lines)

        val observed = snapshot.copy(pathValidation = NetworkPathValidationEvidence(captureStatus = "captured"))
        val current = project(snapshot = observed).environment.lines
        assertTrue("validated=false" in current)
        assertTrue("captivePortal=false" in current)

        val missing = project(snapshot = observed.copy(transport = "unavailable", mtu = null)).environment.lines
        assertTrue("validated=unknown" in missing)
        assertTrue("captivePortal=unknown" in missing)
        assertFalse(missing.any { it.startsWith("interfaceMtu") })
    }

    private fun renderStoredReport(
        schemaVersion: Int,
        diagnoses: String,
        terminated: Boolean,
    ): String {
        val completion = if (terminated) "TERMINATED" else "NORMAL"
        val json = RipDpiJson
        val report =
            json.decodeStoredEngineScanReportWire(
                """
                {"schemaVersion":$schemaVersion,"sessionId":"scan","profileId":"p","pathMode":"RAW_PATH",
                "startedAt":0,"finishedAt":1,"summary":"scan","completionKind":"$completion",
                "diagnoses":[$diagnoses]}
                """.trimIndent(),
            )
        val redacted = DiagnosticsArchiveRedactor(json).redact(report)?.toSessionProjection()
        return DiagnosticsSummaryTextRenderer.render(project(report = redacted))
    }

    private fun project(
        report: DiagnosticsSessionProjection? = null,
        snapshot: NetworkSnapshotModel? = null,
        selectedResults: List<ProbeResultEntity> = emptyList(),
    ) = DiagnosticsSummaryProjector().project(
        session = null,
        report = report,
        latestSnapshotModel = snapshot,
        latestContextModel = null,
        latestTelemetry = null,
        selectedResults = selectedResults,
        warnings = emptyList(),
    )

    @Test
    fun `standalone termination is included in report metadata`() {
        val document =
            DiagnosticsSummaryProjector().project(
                session = null,
                report =
                    DiagnosticsSessionProjection(
                        completionKind = ScanCompletionKind.TERMINATED,
                        terminationReason = ScanTerminationReason.WORKER_PANICKED,
                    ),
                latestSnapshotModel = null,
                latestContextModel = null,
                latestTelemetry = null,
                selectedResults = emptyList(),
                warnings = emptyList(),
            )

        assertTrue(document.reportMetadata.lines.contains("completionKind=TERMINATED"))
        assertTrue(document.reportMetadata.lines.contains("terminationReason=WORKER_PANICKED"))
    }

    @Test
    @Suppress("detekt.LongMethod")
    fun `strategy probe audit assessment is included in report metadata`() {
        val document =
            DiagnosticsSummaryProjector().project(
                session = null,
                report =
                    DiagnosticsSessionProjection(
                        strategyProbeReport =
                            StrategyProbeReport(
                                suiteId = "full_matrix_v1",
                                tcpCandidates =
                                    listOf(
                                        StrategyProbeCandidateSummary(
                                            id = "tcp-1",
                                            label = "TCP candidate",
                                            family = "tlsrec_seqovl",
                                            emitterTier = StrategyEmitterTier.ROOTED_PRODUCTION,
                                            requiresExternalEmitter = true,
                                            emitterDowngraded = true,
                                            outcome = "success",
                                            rationale = "winner",
                                            succeededTargets = 3,
                                            totalTargets = 3,
                                            weightedSuccessScore = 9,
                                            totalWeight = 9,
                                            qualityScore = 9,
                                        ),
                                    ),
                                quicCandidates =
                                    listOf(
                                        StrategyProbeCandidateSummary(
                                            id = "quic-1",
                                            label = "QUIC candidate",
                                            family = "quic_multi_initial_realistic",
                                            emitterTier = StrategyEmitterTier.NON_ROOT_PRODUCTION,
                                            outcome = "success",
                                            rationale = "winner",
                                            succeededTargets = 1,
                                            totalTargets = 1,
                                            weightedSuccessScore = 2,
                                            totalWeight = 2,
                                            qualityScore = 2,
                                        ),
                                    ),
                                recommendation =
                                    StrategyProbeRecommendation(
                                        tcpCandidateId = "tcp-1",
                                        tcpCandidateLabel = "TCP candidate",
                                        quicCandidateId = "quic-1",
                                        quicCandidateLabel = "QUIC candidate",
                                        rationale = "best path",
                                        recommendedProxyConfigJson = "{}",
                                    ),
                                auditAssessment =
                                    StrategyProbeAuditAssessment(
                                        dnsShortCircuited = false,
                                        coverage =
                                            StrategyProbeAuditCoverage(
                                                tcpCandidatesPlanned = 11,
                                                tcpCandidatesExecuted = 8,
                                                tcpCandidatesSkipped = 1,
                                                tcpCandidatesNotApplicable = 0,
                                                quicCandidatesPlanned = 2,
                                                quicCandidatesExecuted = 2,
                                                quicCandidatesSkipped = 0,
                                                quicCandidatesNotApplicable = 0,
                                                tcpWinnerSucceededTargets = 3,
                                                tcpWinnerTotalTargets = 3,
                                                quicWinnerSucceededTargets = 1,
                                                quicWinnerTotalTargets = 1,
                                                matrixCoveragePercent = 77,
                                                winnerCoveragePercent = 100,
                                            ),
                                        confidence =
                                            StrategyProbeAuditConfidence(
                                                level = StrategyProbeAuditConfidenceLevel.MEDIUM,
                                                score = 75,
                                                rationale = "Audit rationale",
                                            ),
                                    ),
                                targetSelection =
                                    StrategyProbeTargetSelection(
                                        cohortId = "manual-sensitive",
                                        cohortLabel = "Manual sensitive",
                                        domainHosts = listOf("telegram.org", "signal.org", "www.whatsapp.com"),
                                        quicHosts = listOf("discord.com", "www.whatsapp.com"),
                                    ),
                                pilotBucketLabels = listOf("foreign:cloudflare:ech=yes", "domestic:domesticcdn:ech=no"),
                            ),
                    ),
                latestSnapshotModel = null,
                latestContextModel = null,
                latestTelemetry = null,
                selectedResults = emptyList(),
                warnings = emptyList(),
            )

        assertTrue(document.reportMetadata.lines.contains("strategyTargetCohort=manual-sensitive"))
        assertTrue(
            document.reportMetadata.lines.contains("strategyTargetDomains=telegram.org|signal.org|www.whatsapp.com"),
        )
        assertTrue(document.reportMetadata.lines.contains("strategyTargetQuicHosts=discord.com|www.whatsapp.com"))
        assertTrue(
            document.reportMetadata.lines.contains(
                "strategyPilotBuckets=foreign:cloudflare:ech=yes|domestic:domesticcdn:ech=no",
            ),
        )
        assertTrue(document.reportMetadata.lines.contains("strategyConfidence=MEDIUM"))
        assertTrue(document.reportMetadata.lines.contains("strategyConfidenceScore=75"))
        assertTrue(document.reportMetadata.lines.contains("strategyMatrixCoverage=77"))
        assertTrue(document.reportMetadata.lines.contains("strategyWinnerCoverage=100"))
        assertTrue(document.reportMetadata.lines.contains("strategyRecommendedTcpEmitterTier=ROOTED_PRODUCTION"))
        assertTrue(document.reportMetadata.lines.contains("strategyRecommendedTcpRequiresRoot=true"))
        assertTrue(document.reportMetadata.lines.contains("strategyRecommendedTcpDowngraded=true"))
        assertTrue(document.reportMetadata.lines.contains("strategyRecommendedQuicEmitterTier=NON_ROOT_PRODUCTION"))
    }
}
