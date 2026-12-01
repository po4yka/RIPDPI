package com.poyka.ripdpi.diagnostics.application.home

import com.poyka.ripdpi.core.RipDpiListenConfig
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.diagnostics.evidence.context.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeResolverOverrideStore
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServerCapabilityStore
import com.poyka.ripdpi.diagnostics.evidence.context.MutableNetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.finalization.productionEmitterForTests
import com.poyka.ripdpi.diagnostics.finalization.validRecommendedProxyConfigJson
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditAssessment
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidence
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditCoverage
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRecommendation
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeDomainOutcome
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus

internal fun createHomeWorkflowService(
    stores: FakeDiagnosticsHistoryStores,
    appSettingsRepository: FakeAppSettingsRepository,
    networkFingerprintProvider: MutableNetworkFingerprintProvider = MutableNetworkFingerprintProvider(),
    serverCapabilityStore: FakeServerCapabilityStore = FakeServerCapabilityStore(),
    resolverOverrideStore: FakeResolverOverrideStore = FakeResolverOverrideStore(),
): DefaultDiagnosticsHomeWorkflowService {
    val json = diagnosticsTestJson()
    return DefaultDiagnosticsHomeWorkflowService(
        scanRecordStore = stores,
        artifactQueryStore = stores,
        networkFingerprintProvider = networkFingerprintProvider,
        recommendationApplier = DiagnosticsHomeRecommendationApplier(appSettingsRepository),
        resolverOverrideStore = resolverOverrideStore,
        capabilityEvidenceSummarizer = DiagnosticsHomeCapabilityEvidenceSummarizer(serverCapabilityStore),
        auditOutcomeBuilder = DiagnosticsHomeAuditOutcomeBuilder(),
        json = json,
    )
}

internal fun strategyAuditReport(
    sessionId: String,
    recommendedProxyConfigJson: String =
        RipDpiProxyUIPreferences(
            listen = RipDpiListenConfig(ip = "127.0.0.1", port = 1088),
        ).homeStrategyConfigJson(),
    confidenceLevel: StrategyProbeAuditConfidenceLevel = StrategyProbeAuditConfidenceLevel.HIGH,
): ScanReport =
    ScanReport(
        sessionId = sessionId,
        profileId = "automatic-audit",
        pathMode = ScanPathMode.RAW_PATH,
        startedAt = 10L,
        finishedAt = 20L,
        summary = "Audit complete",
        strategyProbeReport =
            StrategyProbeReport(
                suiteId = "full_matrix_v1",
                tcpCandidates =
                    listOf(
                        StrategyProbeCandidateSummary(
                            id = "tcp-tlsrec-split",
                            label = "TCP TLS record split",
                            family = "tlsrec_split",
                            emitterTier = productionEmitterForTests,
                            outcome = "ok",
                            proxyConfigJson = recommendedProxyConfigJson,
                            executionEvidenceComplete = true,
                            runtimeTerminalStatus = StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN,
                            rationale = "TCP path worked",
                            succeededTargets = 3,
                            totalTargets = 4,
                            weightedSuccessScore = 75,
                            totalWeight = 100,
                            qualityScore = 80,
                            domainOutcomes =
                                listOf(
                                    StrategyProbeDomainOutcome(
                                        domain = "control.example",
                                        succeeded = true,
                                        isControl = true,
                                    ),
                                ),
                        ),
                    ),
                quicCandidates =
                    listOf(
                        StrategyProbeCandidateSummary(
                            id = "quic-realistic",
                            label = "QUIC realistic",
                            family = "quic_realistic_burst",
                            emitterTier = productionEmitterForTests,
                            outcome = "ok",
                            proxyConfigJson = recommendedProxyConfigJson,
                            executionEvidenceComplete = true,
                            runtimeTerminalStatus = StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN,
                            rationale = "QUIC path worked",
                            succeededTargets = 2,
                            totalTargets = 3,
                            weightedSuccessScore = 66,
                            totalWeight = 100,
                            qualityScore = 70,
                            domainOutcomes =
                                listOf(
                                    StrategyProbeDomainOutcome(
                                        domain = "control.example",
                                        succeeded = true,
                                        isControl = true,
                                    ),
                                ),
                        ),
                    ),
                recommendation =
                    StrategyProbeRecommendation(
                        tcpCandidateId = "tcp-tlsrec-split",
                        tcpCandidateLabel = "TCP TLS record split",
                        quicCandidateId = "quic-realistic",
                        quicCandidateLabel = "QUIC realistic",
                        rationale = "Best combined result",
                        recommendedProxyConfigJson = recommendedProxyConfigJson,
                    ),
                auditAssessment = strategyAuditAssessment(confidenceLevel),
                pilotBucketLabels = listOf("control:neutral:success"),
            ),
    )

private fun strategyAuditAssessment(confidenceLevel: StrategyProbeAuditConfidenceLevel) =
    StrategyProbeAuditAssessment(
        coverage =
            StrategyProbeAuditCoverage(
                tcpCandidatesPlanned = 1,
                tcpCandidatesExecuted = 1,
                tcpCandidatesSkipped = 0,
                tcpCandidatesNotApplicable = 0,
                quicCandidatesPlanned = 1,
                quicCandidatesExecuted = 1,
                quicCandidatesSkipped = 0,
                quicCandidatesNotApplicable = 0,
                tcpWinnerSucceededTargets = 3,
                tcpWinnerTotalTargets = 4,
                quicWinnerSucceededTargets = 2,
                quicWinnerTotalTargets = 3,
                matrixCoveragePercent = 90,
                winnerCoveragePercent = 80,
                tcpWinnerCoveragePercent = 75,
                quicWinnerCoveragePercent = 66,
            ),
        confidence =
            StrategyProbeAuditConfidence(
                level = confidenceLevel,
                score = if (confidenceLevel == StrategyProbeAuditConfidenceLevel.HIGH) 92 else 65,
                rationale = "Sufficient evidence",
            ),
    )

internal fun RipDpiProxyUIPreferences.homeStrategyConfigJson(): String {
    val measured = requireNotNull(decodeRipDpiProxyUiPreferences(validRecommendedProxyConfigJson()))
    return RipDpiProxyUIPreferences(
        listen = listen,
        hosts = hosts,
        warp = warp,
        fakePackets = fakePackets,
        adaptiveFallback = adaptiveFallback,
        protocols = protocols.copy(desyncUdp = true),
        chains = measured.chains,
        quic = measured.quic,
    ).toNativeConfigJson()
}
