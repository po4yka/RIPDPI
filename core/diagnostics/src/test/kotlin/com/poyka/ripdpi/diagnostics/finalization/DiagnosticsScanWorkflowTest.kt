package com.poyka.ripdpi.diagnostics.finalization

import com.poyka.ripdpi.core.RipDpiChainConfig
import com.poyka.ripdpi.core.RipDpiProtocolConfig
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiQuicConfig
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileFirefoxEchStable
import com.poyka.ripdpi.data.strategy.UdpChainStepModel
import com.poyka.ripdpi.data.strategy.strategyFamily
import com.poyka.ripdpi.data.strategy.strategyLabel
import com.poyka.ripdpi.diagnostics.evidence.DirectPathHealthState
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.evidence.directPathHealthState
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ResolverRecommendation
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.ScanTerminationReason
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditAssessment
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidence
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditCoverage
import com.poyka.ripdpi.diagnostics.model.StrategyProbeCompletionKind
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRecommendation
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionConcurrencyAssessment
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyEmitterTier
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeDomainOutcome
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus
import com.poyka.ripdpi.diagnostics.model.strategy.isExternalEmitter
import com.poyka.ripdpi.diagnostics.presentation.displaySummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsScanWorkflowTest {
    private val settings = defaultDiagnosticsAppSettings()
    private val json = diagnosticsTestJson()

    @Test
    fun `valid recommendation config yields derived families and strategy signature`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
            )

        val enriched =
            DiagnosticsScanWorkflow.enrichScanReport(
                report = report,
                settings = settings,
                preferredDnsPath = null,
            )

        val recommendation = requireNotNull(requireNotNull(enriched.strategyProbeReport).recommendation)
        val strategySignature = requireNotNull(recommendation.strategySignature)
        val activeDns = settings.activeDnsSettings()
        assertEquals("tcp-1", recommendation.tcpCandidateId)
        assertEquals("quic-1", recommendation.quicCandidateId)
        assertEquals("tlsrec_split", recommendation.tcpCandidateFamily)
        assertEquals("quic_realistic_burst", recommendation.quicCandidateFamily)
        assertEquals(activeDns.strategyFamily(), recommendation.dnsStrategyFamily)
        assertEquals(activeDns.strategyLabel(), recommendation.dnsStrategyLabel)
        assertEquals("tlsrec_split", strategySignature.tcpStrategyFamily)
        assertEquals("quic_realistic_burst", strategySignature.quicStrategyFamily)
        assertEquals(activeDns.strategyFamily(), strategySignature.dnsStrategyFamily)
    }

    @Test
    fun `proxy mode flags browser-native ECH suppression on enriched recommendation`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "ech_tlsrec",
                quicFamily = "quic_realistic_burst",
            )
        val proxyEchSettings =
            settings
                .toBuilder()
                .setRipdpiMode(Mode.Proxy.preferenceValue)
                .setTlsFingerprintProfile(TlsFingerprintProfileFirefoxEchStable)
                .build()

        val enriched =
            DiagnosticsScanWorkflow.enrichScanReport(
                report = report,
                settings = proxyEchSettings,
                preferredDnsPath = null,
            )

        val recommendation = requireNotNull(requireNotNull(enriched.strategyProbeReport).recommendation)
        assertTrue(recommendation.tlsPathSuppressed)
        assertEquals("proxy_mode_browser_native_ech_suppressed", recommendation.tlsPathSuppressionReason)
        assertEquals(
            "Proxy mode leaves browser-originated TLS and ECH under the browser/OS stack; " +
                "the selected ECH-aware template applies only to traffic the app originates itself.",
            recommendation.tlsPathSuppressionSummary,
        )
    }

    @Test
    fun `vpn mode does not flag browser-native suppression`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
            )

        val enriched =
            DiagnosticsScanWorkflow.enrichScanReport(
                report = report,
                settings = settings,
                preferredDnsPath = null,
            )

        val recommendation = requireNotNull(requireNotNull(enriched.strategyProbeReport).recommendation)
        assertFalse(recommendation.tlsPathSuppressed)
        assertNull(recommendation.tlsPathSuppressionReason)
        assertNull(recommendation.tlsPathSuppressionSummary)
    }

    @Test
    fun `georgia clean network fixture does not recommend strategy for synthetic fat header attention`() {
        val enriched =
            DiagnosticsScanWorkflow.enrichScanReport(
                report = georgiaCleanNetworkReportShape(),
                settings = settings,
                preferredDnsPath = null,
            )

        assertNull(enriched.strategyRecommendation)
        assertNull(enriched.directModeVerdict)
        assertEquals(
            DirectPathHealthState.DIRECT_PATH_HEALTHY_WITH_SYNTHETIC_ATTENTION,
            enriched.directPathHealthState(),
        )
    }

    @Test
    fun `unreliable strategy audit cannot report transparent direct mode`() {
        val unreliableAssessment =
            scanWorkflowAuditAssessment().copy(
                coverage = scanWorkflowAuditAssessment().coverage.copy(winnerCoveragePercent = 0),
                confidence =
                    scanWorkflowAuditAssessment().confidence.copy(
                        level = StrategyProbeAuditConfidenceLevel.LOW,
                    ),
            )
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                auditAssessment = unreliableAssessment,
                pilotBucketLabels = emptyList(),
            ).copy(
                results =
                    listOf(
                        ProbeResult(
                            probeType = "strategy_https",
                            target = "Current strategy · example.org",
                            outcome = "tls_ok",
                            details =
                                listOf(
                                    ProbeDetail("candidateId", "baseline_plain_direct"),
                                    ProbeDetail("targetHost", "example.org"),
                                ),
                        ),
                    ),
            )

        val enriched =
            DiagnosticsScanWorkflow.enrichScanReport(
                report = report,
                settings = settings,
                preferredDnsPath = null,
            )

        assertNull(enriched.directModeVerdict)
        assertFalse(enriched.displaySummary().contains("transparent", ignoreCase = true))
    }

    @Test
    fun `legacy recommended proxy config leaves derived metadata null`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson =
                    """
                    {
                      "kind":"ui",
                      "ip":"127.0.0.1",
                      "port":1080,
                      "desyncMethod":"disorder"
                    }
                    """.trimIndent(),
                tcpFamily = "split",
                quicFamily = "quic_burst",
                auditAssessment = scanWorkflowAuditAssessment(),
            )

        val enriched =
            DiagnosticsScanWorkflow.enrichScanReport(
                report = report,
                settings = settings,
                preferredDnsPath = null,
            )

        val recommendation = requireNotNull(requireNotNull(enriched.strategyProbeReport).recommendation)
        assertEquals("tcp-1", recommendation.tcpCandidateId)
        assertEquals("TCP candidate", recommendation.tcpCandidateLabel)
        assertEquals("quic-1", recommendation.quicCandidateId)
        assertEquals("QUIC candidate", recommendation.quicCandidateLabel)
        assertEquals("best path", recommendation.rationale)
        assertNull(recommendation.tcpCandidateFamily)
        assertNull(recommendation.quicCandidateFamily)
        assertNull(recommendation.dnsStrategyFamily)
        assertNull(recommendation.dnsStrategyLabel)
        assertNull(recommendation.strategySignature)
        assertNotNull(requireNotNull(enriched.strategyProbeReport).auditAssessment)
    }

    @Test
    fun `mismatched config fails validation and is not remembered`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "split",
                quicFamily = "quic_burst",
            )

        val enriched =
            DiagnosticsScanWorkflow.enrichScanReport(
                report = report,
                settings = settings,
                preferredDnsPath = null,
            )

        val recommendation = requireNotNull(requireNotNull(enriched.strategyProbeReport).recommendation)
        assertEquals("tcp-1", recommendation.tcpCandidateId)
        assertEquals("quic-1", recommendation.quicCandidateId)
        assertEquals("best path", recommendation.rationale)
        assertNull(recommendation.tcpCandidateFamily)
        assertNull(recommendation.quicCandidateFamily)
        assertNull(recommendation.dnsStrategyFamily)
        assertNull(recommendation.dnsStrategyLabel)
        assertNull(recommendation.strategySignature)

        val rememberedPolicy =
            DiagnosticsScanWorkflow.buildRememberedNetworkPolicy(
                strategyProbe = requireNotNull(report.strategyProbeReport),
                settings = settings,
                fingerprint = networkFingerprint(),
                hostAutolearnStorePath = null,
                json = json,
            )

        assertNull(rememberedPolicy)
    }

    @Test
    fun `full matrix recommendation remains non persisted when valid`() {
        val report =
            scanReportWithStrategyProbe(
                suiteId = "full_matrix_v1",
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                auditAssessment = scanWorkflowAuditAssessment(),
            )

        val rememberedPolicy =
            DiagnosticsScanWorkflow.buildRememberedNetworkPolicy(
                strategyProbe = requireNotNull(report.strategyProbeReport),
                settings = settings,
                fingerprint = networkFingerprint(),
                hostAutolearnStorePath = null,
                json = json,
            )

        assertNull(rememberedPolicy)
    }

    @Test
    fun `temporary resolver override applied when no strategy probe and conditions met`() {
        val report = scanReportWithResolverRecommendation()
        val plainUdpSettings = settingsWithPlainUdpDns()

        assertTrue(
            DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                report = report,
                settings = plainUdpSettings,
                serviceStatus = AppStatus.Running,
                serviceMode = Mode.VPN,
                pathMode = ScanPathMode.RAW_PATH,
            ),
        )
    }

    @Test
    fun `advisory recommendation and a terminated report cannot apply resolver override`() {
        val complete = scanReportWithResolverRecommendation()
        val advisory = complete.copy(resolverRecommendation = resolverRecommendation().copy(persistable = false))
        val terminated = complete.copy(terminationReason = ScanTerminationReason.DEADLINE_EXCEEDED)

        listOf(advisory, terminated).forEach { report ->
            assertFalse(
                DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                    report = report,
                    settings = settingsWithPlainUdpDns(),
                    serviceStatus = AppStatus.Running,
                    serviceMode = Mode.VPN,
                    pathMode = ScanPathMode.RAW_PATH,
                ),
            )
        }
    }

    @Test
    fun `temporary resolver override blocked when strategy probe completed normally`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.NORMAL,
            ).copy(resolverRecommendation = resolverRecommendation())
        val plainUdpSettings = settingsWithPlainUdpDns()

        assertFalse(
            DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                report = report,
                settings = plainUdpSettings,
                serviceStatus = AppStatus.Running,
                serviceMode = Mode.VPN,
                pathMode = ScanPathMode.RAW_PATH,
            ),
        )
    }

    @Test
    fun `temporary resolver override skipped for system DNS failure after partial strategy completion`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.PARTIAL_RESULTS,
            ).copy(
                resolverRecommendation =
                    resolverRecommendation().copy(triggerOutcome = "dns_system_resolution_failed"),
            )
        val plainUdpSettings = settingsWithPlainUdpDns()

        assertFalse(
            DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                report = report,
                settings = plainUdpSettings,
                serviceStatus = AppStatus.Running,
                serviceMode = Mode.VPN,
                pathMode = ScanPathMode.RAW_PATH,
            ),
        )
    }

    @Test
    fun `temporary resolver override applied when strategy probe dns short circuited`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.DNS_SHORT_CIRCUITED,
            ).copy(resolverRecommendation = resolverRecommendation())
        val plainUdpSettings = settingsWithPlainUdpDns()

        assertTrue(
            DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                report = report,
                settings = plainUdpSettings,
                serviceStatus = AppStatus.Running,
                serviceMode = Mode.VPN,
                pathMode = ScanPathMode.RAW_PATH,
            ),
        )
    }

    @Test
    fun `temporary resolver override applied on raw path when service is halted`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.DNS_TAMPERING_WITH_FALLBACK,
            ).copy(resolverRecommendation = resolverRecommendation())
        val plainUdpSettings = settingsWithPlainUdpDns()

        assertTrue(
            DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                report = report,
                settings = plainUdpSettings,
                serviceStatus = AppStatus.Halted,
                serviceMode = Mode.VPN,
                pathMode = ScanPathMode.RAW_PATH,
            ),
        )
    }

    @Test
    fun `temporary resolver override skipped when resolver recommendation is null`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.DNS_SHORT_CIRCUITED,
            )
        val plainUdpSettings = settingsWithPlainUdpDns()

        assertFalse(
            DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                report = report,
                settings = plainUdpSettings,
                serviceStatus = AppStatus.Running,
                serviceMode = Mode.VPN,
                pathMode = ScanPathMode.RAW_PATH,
            ),
        )
    }

    @Test
    fun `reprobe recommended when DNS short-circuited and override applied on RAW_PATH`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.DNS_SHORT_CIRCUITED,
            ).copy(resolverRecommendation = resolverRecommendation())

        assertTrue(
            DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                report = report,
                pathMode = ScanPathMode.RAW_PATH,
                resolverOverrideApplied = true,
            ),
        )
    }

    @Test
    fun `reprobe recommended when DNS fallback completed and override applied on RAW_PATH`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.DNS_TAMPERING_WITH_FALLBACK,
            ).copy(resolverRecommendation = resolverRecommendation())

        assertTrue(
            DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                report = report,
                pathMode = ScanPathMode.RAW_PATH,
                resolverOverrideApplied = true,
            ),
        )
    }

    @Test
    fun `reprobe not recommended when path mode is IN_PATH`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.DNS_SHORT_CIRCUITED,
            )

        assertFalse(
            DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                report = report,
                pathMode = ScanPathMode.IN_PATH,
                resolverOverrideApplied = true,
            ),
        )
    }

    @Test
    fun `reprobe not recommended when resolver override was not applied`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.DNS_SHORT_CIRCUITED,
            )

        assertFalse(
            DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                report = report,
                pathMode = ScanPathMode.RAW_PATH,
                resolverOverrideApplied = false,
            ),
        )
    }

    @Test
    fun `reprobe not recommended when completion is normal`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.NORMAL,
            )

        assertFalse(
            DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                report = report,
                pathMode = ScanPathMode.RAW_PATH,
                resolverOverrideApplied = true,
            ),
        )
    }

    @Test
    fun `reprobe skipped for system DNS failure after partial strategy completion`() {
        val report =
            scanReportWithStrategyProbe(
                proxyConfigJson = validRecommendedProxyConfigJson(),
                tcpFamily = "tlsrec_split",
                quicFamily = "quic_realistic_burst",
                completionKind = StrategyProbeCompletionKind.PARTIAL_RESULTS,
            ).copy(
                resolverRecommendation =
                    resolverRecommendation().copy(triggerOutcome = "dns_system_resolution_failed"),
            )

        assertFalse(
            DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                report = report,
                pathMode = ScanPathMode.RAW_PATH,
                resolverOverrideApplied = true,
            ),
        )
    }

    @Test
    fun `confirmed DNS evidence stays advisory when the strategy is partial`() {
        for (outcome in listOf("dns_nxdomain_mismatch", "dns_sinkhole_substitution")) {
            val report =
                scanReportWithStrategyProbe(
                    proxyConfigJson = validRecommendedProxyConfigJson(),
                    tcpFamily = "tlsrec_split",
                    quicFamily = "quic_realistic_burst",
                    completionKind = StrategyProbeCompletionKind.PARTIAL_RESULTS,
                ).copy(resolverRecommendation = resolverRecommendation().copy(triggerOutcome = outcome))

            assertFalse(
                DiagnosticsScanWorkflow.shouldApplyTemporaryResolverOverride(
                    report = report,
                    settings = settingsWithPlainUdpDns(),
                    serviceStatus = AppStatus.Halted,
                    serviceMode = Mode.VPN,
                    pathMode = ScanPathMode.RAW_PATH,
                ),
            )
            assertFalse(
                DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                    report = report,
                    pathMode = ScanPathMode.RAW_PATH,
                    resolverOverrideApplied = true,
                ),
            )
        }
    }

    @Test
    fun `reprobe not recommended when no strategy probe report`() {
        val report = scanReportWithResolverRecommendation()

        assertFalse(
            DiagnosticsScanWorkflow.shouldReprobeWithCorrectedDns(
                report = report,
                pathMode = ScanPathMode.RAW_PATH,
                resolverOverrideApplied = true,
            ),
        )
    }
}

private fun settingsWithPlainUdpDns() =
    defaultDiagnosticsAppSettings()
        .toBuilder()
        .setDnsMode(DnsModePlainUdp)
        .build()

private fun scanReportWithResolverRecommendation(): ScanReport =
    ScanReport(
        sessionId = "session-1",
        profileId = "automatic-probing",
        pathMode = ScanPathMode.RAW_PATH,
        startedAt = 10L,
        finishedAt = 20L,
        summary = "connectivity scan",
        resolverRecommendation = resolverRecommendation(),
    )

private fun georgiaCleanNetworkReportShape(): ScanReport =
    ScanReport(
        sessionId = "session-1",
        profileId = "automatic-probing",
        pathMode = ScanPathMode.RAW_PATH,
        startedAt = 10L,
        finishedAt = 20L,
        summary = "connectivity scan",
        results =
            listOf(
                domainTlsOkProbe("youtube.com"),
                domainTlsOkProbe("discord.com"),
                domainTlsOkProbe("proton.me"),
                domainTlsOkProbe(
                    target = "www.google.com",
                    details = listOf(ProbeDetail("httpError", "response_too_large")),
                ),
                dnsCompatibleDivergenceProbe("google.com"),
                dnsCompatibleDivergenceProbe("youtube.com"),
                tcpFatHeaderProbe(target = "172.67.70.222:443 (Cloudflare)", outcome = "tcp_16kb_blocked"),
                tcpFatHeaderProbe(target = "8.8.8.8:443 (Google DNS)", outcome = "tcp_reset"),
                tcpFatHeaderProbe(target = "9.9.9.9:443 (Quad9)", outcome = "tcp_reset"),
            ),
    )

private fun domainTlsOkProbe(
    target: String,
    details: List<ProbeDetail> = listOf(ProbeDetail("targetHost", target)),
): ProbeResult =
    ProbeResult(
        probeType = "domain_reachability",
        target = target,
        outcome = "tls_ok",
        details = details,
    )

private fun dnsCompatibleDivergenceProbe(target: String): ProbeResult =
    ProbeResult(
        probeType = "dns_integrity",
        target = target,
        outcome = "dns_compatible_divergence",
        details = listOf(ProbeDetail("dnsSelectedResolverRole", "secondary")),
    )

private fun tcpFatHeaderProbe(
    target: String,
    outcome: String,
): ProbeResult =
    ProbeResult(
        probeType = "tcp_fat_header",
        target = target,
        outcome = outcome,
    )

private fun resolverRecommendation(): ResolverRecommendation =
    ResolverRecommendation(
        triggerOutcome = "dns_substitution",
        selectedResolverId = "cloudflare",
        selectedProtocol = "doh",
        selectedEndpoint = "https://cloudflare-dns.com/dns-query",
        rationale = "DNS tampering detected",
        persistable = true,
    )

internal fun scanReportWithStrategyProbe(
    proxyConfigJson: String,
    tcpFamily: String,
    quicFamily: String,
    suiteId: String = "quick_v1",
    auditAssessment: StrategyProbeAuditAssessment? = null,
    completionKind: StrategyProbeCompletionKind = StrategyProbeCompletionKind.NORMAL,
    connectionConcurrencyAssessment: ConnectionConcurrencyAssessment? = null,
    tcpSucceededTargets: Int = 1,
    quicSucceededTargets: Int = 1,
    pilotBucketLabels: List<String> = listOf("control:cloudflare:ech=yes"),
    tcpDomainOutcomes: List<StrategyProbeDomainOutcome> =
        listOf(StrategyProbeDomainOutcome(domain = "control.example", succeeded = true, isControl = true)),
): ScanReport =
    ScanReport(
        sessionId = "session-1",
        profileId = "automatic-probing",
        pathMode = ScanPathMode.RAW_PATH,
        startedAt = 10L,
        finishedAt = 20L,
        summary = "strategy probe",
        strategyProbeReport =
            StrategyProbeReport(
                suiteId = suiteId,
                tcpCandidates =
                    listOf(
                        strategyCandidateSummary(
                            id = "tcp-1",
                            label = "TCP candidate",
                            family = tcpFamily,
                            proxyConfigJson = proxyConfigJson,
                            succeededTargets = tcpSucceededTargets,
                            domainOutcomes = tcpDomainOutcomes,
                        ),
                    ),
                quicCandidates =
                    listOf(
                        strategyCandidateSummary(
                            id = "quic-1",
                            label = "QUIC candidate",
                            family = quicFamily,
                            proxyConfigJson = proxyConfigJson,
                            succeededTargets = quicSucceededTargets,
                        ),
                    ),
                recommendation =
                    StrategyProbeRecommendation(
                        tcpCandidateId = "tcp-1",
                        tcpCandidateLabel = "TCP candidate",
                        quicCandidateId = "quic-1",
                        quicCandidateLabel = "QUIC candidate",
                        rationale = "best path",
                        recommendedProxyConfigJson = proxyConfigJson,
                    ),
                completionKind = completionKind,
                auditAssessment = auditAssessment,
                connectionConcurrencyAssessment = connectionConcurrencyAssessment,
                pilotBucketLabels = pilotBucketLabels,
            ),
    )

private fun strategyCandidateSummary(
    id: String,
    label: String,
    family: String,
    proxyConfigJson: String? = null,
    succeededTargets: Int = 1,
    domainOutcomes: List<StrategyProbeDomainOutcome> = emptyList(),
): StrategyProbeCandidateSummary =
    StrategyProbeCandidateSummary(
        id = id,
        label = label,
        family = family,
        emitterTier = productionEmitterForTests,
        proxyConfigJson = proxyConfigJson,
        outcome = "success",
        rationale = "best",
        succeededTargets = succeededTargets,
        totalTargets = 1,
        weightedSuccessScore = 10,
        totalWeight = 10,
        qualityScore = 10,
        executionEvidenceComplete = true,
        runtimeTerminalStatus = StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN,
        domainOutcomes = domainOutcomes,
    )

internal val productionEmitterForTests =
    StrategyEmitterTier.entries.single { it.isProductionEmitter && !it.isExternalEmitter }

internal fun validRecommendedProxyConfigJson(): String =
    RipDpiProxyUIPreferences(
        protocols = RipDpiProtocolConfig(desyncUdp = true),
        chains =
            RipDpiChainConfig(
                tcpSteps =
                    listOf(
                        TcpChainStepModel(
                            kind = TcpChainStepKind.TlsRec,
                            marker = "extlen",
                        ),
                        TcpChainStepModel(
                            kind = TcpChainStepKind.Split,
                            marker = "midsld",
                        ),
                    ),
                udpSteps = listOf(UdpChainStepModel(count = 4)),
            ),
        quic = RipDpiQuicConfig(fakeProfile = "realistic_initial"),
    ).toNativeConfigJson()

internal fun scanWorkflowAuditAssessment(): StrategyProbeAuditAssessment =
    StrategyProbeAuditAssessment(
        dnsShortCircuited = false,
        coverage =
            StrategyProbeAuditCoverage(
                tcpCandidatesPlanned = 2,
                tcpCandidatesExecuted = 2,
                tcpCandidatesSkipped = 0,
                tcpCandidatesNotApplicable = 0,
                quicCandidatesPlanned = 2,
                quicCandidatesExecuted = 2,
                quicCandidatesSkipped = 0,
                quicCandidatesNotApplicable = 0,
                tcpWinnerSucceededTargets = 1,
                tcpWinnerTotalTargets = 1,
                quicWinnerSucceededTargets = 1,
                quicWinnerTotalTargets = 1,
                matrixCoveragePercent = 100,
                winnerCoveragePercent = 100,
            ),
        confidence =
            StrategyProbeAuditConfidence(
                level = StrategyProbeAuditConfidenceLevel.HIGH,
                score = 100,
                rationale = "Matrix coverage and winner strength are consistent",
            ),
    )

private fun networkFingerprint(): NetworkFingerprint =
    NetworkFingerprint(
        transport = "wifi",
        networkValidated = true,
        captivePortalDetected = false,
        privateDnsMode = "system",
        dnsServers = listOf("1.1.1.1"),
        wifi =
            WifiNetworkIdentityTuple(
                ssid = "ripdpi-lab",
                bssid = "aa:bb:cc:dd:ee:ff",
                gateway = "192.0.2.1",
            ),
    )
