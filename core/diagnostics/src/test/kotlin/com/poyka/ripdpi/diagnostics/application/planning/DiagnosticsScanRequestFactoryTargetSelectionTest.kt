package com.poyka.ripdpi.diagnostics.application.planning

import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.data.network.PreferredEdgeIpVersionV4
import com.poyka.ripdpi.data.network.PreferredEdgeTransportQuic
import com.poyka.ripdpi.data.network.PreferredEdgeTransportTcp
import com.poyka.ripdpi.data.network.PreferredEdgeTransportThroughput
import com.poyka.ripdpi.diagnostics.application.DiagnosticsScanRequestFactory
import com.poyka.ripdpi.diagnostics.application.selectStrategyProbeTargetsForSession
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsScanOrigin
import com.poyka.ripdpi.diagnostics.domain.ExecutionPolicy
import com.poyka.ripdpi.diagnostics.domain.ScanContext
import com.poyka.ripdpi.diagnostics.domain.StrategyProbeTargetCohortSpec
import com.poyka.ripdpi.diagnostics.evidence.context.DiagnosticsProfileTargets
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkMetadataProvider
import com.poyka.ripdpi.diagnostics.evidence.context.TestContext
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsProfileRequestJson
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.model.ThroughputTarget
import com.poyka.ripdpi.diagnostics.model.probe.strategyProbeIntent
import com.poyka.ripdpi.diagnostics.model.strategy.strategyProbeContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsScanRequestFactoryTargetSelectionTest {
    @Test
    fun `automatic request encodes the learned compact target set before prefix budgeting`() =
        runTest {
            val settings = defaultDiagnosticsAppSettings()
            val optimizer = DiagnosticsTargetOptimizer()
            val hosts = listOf("control.example", "slow.example", "fast.example", "other.example")
            val fingerprint = FakeNetworkFingerprintProvider().capture().scopeKey()
            val now = System.currentTimeMillis()
            repeat(3) { index ->
                optimizer.record(
                    fingerprint,
                    ScanReport(
                        sessionId = "$index",
                        profileId = "ru-dpi-strategy",
                        pathMode = ScanPathMode.RAW_PATH,
                        startedAt = now - 10,
                        finishedAt = now - index,
                        summary = "",
                        strategyProbeReport = StrategyProbeReport("quick_v1"),
                        results =
                            hosts.map { host ->
                                ProbeResult(
                                    "strategy_https",
                                    "Plain direct · $host",
                                    "tls_ok",
                                    listOf(
                                        ProbeDetail("candidateId", "baseline_plain_direct"),
                                        ProbeDetail("latencyMs", if (host == "slow.example") "100" else "1"),
                                    ),
                                )
                            },
                    ),
                    settings.toBuilder().setDiagnosticsActiveProfileId("ru-dpi-strategy").build(),
                )
            }
            val request =
                prepareStrategyProbeRequest(
                    settings = settings,
                    profileId = "automatic-probing",
                    domainTargets = hosts.map { DomainTarget(it, isControl = it == "control.example") },
                    quicTargets = emptyList(),
                    scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    targetOptimizer = optimizer,
                )
            assertEquals(
                listOf("control.example", "fast.example", "other.example"),
                request.domainTargets.map { it.host },
            )
            assertEquals(
                request.domainTargets.map { it.host },
                request.probeTasks
                    .filter {
                        it.family ==
                            com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskFamily.WEB
                    }.map { it.targetId },
            )
        }

    @Test
    fun `automatic audit request selects one cohort and records target selection`() =
        runTest {
            val request =
                prepareStrategyProbeRequest(
                    settings = defaultDiagnosticsAppSettings(),
                    profileId = "automatic-audit",
                    family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                    suiteId = "full_matrix_v1",
                    scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    strategyProbeTargetCohorts =
                        listOf(
                            auditCohort(
                                id = "safe-default",
                                label = "Safe default",
                                domainHosts = listOf("www.youtube.com", "discord.com", "proton.me"),
                                quicHosts = listOf("www.youtube.com", "discord.com"),
                            ),
                            auditCohort(
                                id = "manual-sensitive",
                                label = "Manual sensitive",
                                domainHosts = listOf("telegram.org", "signal.org", "www.whatsapp.com"),
                                quicHosts = listOf("discord.com", "www.whatsapp.com"),
                            ),
                        ),
                )

            val selection = requireNotNull(request.strategyProbe?.targetSelection)

            assertEquals(3, request.domainTargets.size)
            assertEquals(2, request.quicTargets.size)
            assertTrue(selection.cohortId in listOf("safe-default", "manual-sensitive"))
            assertEquals(request.domainTargets.map(DomainTarget::host), selection.domainHosts)
            assertEquals(request.quicTargets.map(QuicTarget::host), selection.quicHosts)
        }

    @Test
    fun `different session ids can produce different automatic audit cohorts`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-audit",
                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                suiteId = "full_matrix_v1",
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "safe-default",
                            label = "Safe default",
                            domainHosts = listOf("www.youtube.com", "discord.com", "proton.me"),
                            quicHosts = listOf("www.youtube.com", "discord.com"),
                        ),
                        auditCohort(
                            id = "manual-sensitive",
                            label = "Manual sensitive",
                            domainHosts = listOf("telegram.org", "signal.org", "www.whatsapp.com"),
                            quicHosts = listOf("discord.com", "www.whatsapp.com"),
                        ),
                    ),
            )

        val firstSelection =
            requireNotNull(
                selectStrategyProbeTargetsForSession("audit-session-1", intent).strategyProbe?.targetSelection,
            )
        val secondSelection =
            generateSequence(2) { it + 1 }
                .map { attempt ->
                    requireNotNull(
                        selectStrategyProbeTargetsForSession(
                            "audit-session-$attempt",
                            intent,
                        ).strategyProbe?.targetSelection,
                    )
                }.first { selection -> selection.cohortId != firstSelection.cohortId }

        assertNotEquals(firstSelection.cohortId, secondSelection.cohortId)
    }

    @Test
    fun `automatic audit falls back to fixed targets when cohorts are invalid`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-audit",
                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                suiteId = "full_matrix_v1",
                domainTargets =
                    listOf(
                        DomainTarget(host = "fallback-a.example"),
                        DomainTarget(host = "fallback-b.example"),
                        DomainTarget(host = "fallback-c.example"),
                    ),
                quicTargets =
                    listOf(
                        QuicTarget(host = "fallback-quic-a.example"),
                        QuicTarget(host = "fallback-quic-b.example"),
                    ),
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "invalid",
                            label = "Invalid",
                            domainHosts = listOf("only-one.example"),
                            quicHosts = listOf("only-one-quic.example"),
                        ),
                    ),
            )

        val selected = selectStrategyProbeTargetsForSession("audit-session", intent)

        assertEquals(intent.domainTargets.map(DomainTarget::host), selected.domainTargets.map(DomainTarget::host))
        assertEquals(intent.quicTargets.map(QuicTarget::host), selected.quicTargets.map(QuicTarget::host))
        assertNull(selected.strategyProbe?.targetSelection)
    }

    @Test
    fun `automatic audit fallback targets are capped when cohorts are invalid`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-audit",
                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                suiteId = "full_matrix_v1",
                domainTargets = (1..5).map { index -> DomainTarget(host = "fallback-$index.example") },
                quicTargets = (1..4).map { index -> QuicTarget(host = "fallback-quic-$index.example") },
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "invalid",
                            label = "Invalid",
                            domainHosts = listOf("only-one.example"),
                            quicHosts = listOf("only-one-quic.example"),
                        ),
                    ),
            )

        val selected = selectStrategyProbeTargetsForSession("audit-session", intent)

        assertEquals(3, selected.domainTargets.size)
        assertEquals(2, selected.quicTargets.size)
        assertNull(selected.strategyProbe?.targetSelection)
    }

    @Test
    fun `automatic strategy request caps target overrides and max candidates`() =
        runTest {
            val request =
                prepareStrategyProbeRequest(
                    settings = defaultDiagnosticsAppSettings(),
                    domainTargets = (1..6).map { index -> DomainTarget(host = "domain-$index.example") },
                    quicTargets = (1..4).map { index -> QuicTarget(host = "quic-$index.example") },
                    scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    maxCandidates = 99,
                )

            assertEquals(3, request.domainTargets.size)
            assertEquals(2, request.quicTargets.size)
            assertEquals(5, request.strategyProbe?.maxCandidates)
        }

    @Test
    fun `manual analysis merges all valid cohorts`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-audit",
                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                suiteId = "full_matrix_v1",
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "safe-default",
                            label = "Safe default",
                            domainHosts = listOf("www.youtube.com", "discord.com", "proton.me"),
                            quicHosts = listOf("www.youtube.com", "discord.com"),
                        ),
                        auditCohort(
                            id = "manual-sensitive",
                            label = "Manual sensitive",
                            domainHosts = listOf("telegram.org", "signal.org", "www.whatsapp.com"),
                            quicHosts = listOf("discord.com", "www.whatsapp.com"),
                        ),
                    ),
            )

        val selected = selectStrategyProbeTargetsForSession("session-1", intent, isManual = true)
        val selection = requireNotNull(selected.strategyProbe?.targetSelection)

        assertEquals("all", selection.cohortId)
        assertEquals("All cohorts", selection.cohortLabel)
        assertEquals(6, selected.domainTargets.size)
        assertEquals(3, selected.quicTargets.size)
        assertEquals(6, selection.domainHosts.size)
        assertEquals(3, selection.quicHosts.size)
    }

    @Test
    fun `manual analysis deduplicates overlapping hosts`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-audit",
                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                suiteId = "full_matrix_v1",
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "safe-default",
                            label = "Safe default",
                            domainHosts = listOf("shared-a.example", "shared-b.example", "unique-a.example"),
                            quicHosts = listOf("shared-quic.example", "unique-quic-a.example"),
                        ),
                        auditCohort(
                            id = "lab-only",
                            label = "Lab only",
                            domainHosts = listOf("shared-a.example", "shared-b.example", "unique-b.example"),
                            quicHosts = listOf("shared-quic.example", "unique-quic-b.example"),
                        ),
                    ),
            )

        val selected = selectStrategyProbeTargetsForSession("session-2", intent, isManual = true)
        val selection = requireNotNull(selected.strategyProbe?.targetSelection)

        assertEquals("all", selection.cohortId)
        assertEquals("All cohorts", selection.cohortLabel)
        val domainHosts = selected.domainTargets.map(DomainTarget::host)
        assertEquals(4, domainHosts.size)
        assertTrue(domainHosts.contains("shared-a.example"))
        assertTrue(domainHosts.contains("shared-b.example"))
        assertTrue(domainHosts.contains("unique-a.example"))
        assertTrue(domainHosts.contains("unique-b.example"))
        val quicHosts = selected.quicTargets.map(QuicTarget::host)
        assertEquals(3, quicHosts.size)
        assertTrue(quicHosts.contains("shared-quic.example"))
        assertTrue(quicHosts.contains("unique-quic-a.example"))
        assertTrue(quicHosts.contains("unique-quic-b.example"))
    }

    @Test
    fun `non-manual analysis still rotates cohorts`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-audit",
                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                suiteId = "full_matrix_v1",
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "safe-default",
                            label = "Safe default",
                            domainHosts = listOf("www.youtube.com", "discord.com", "proton.me"),
                            quicHosts = listOf("www.youtube.com", "discord.com"),
                        ),
                        auditCohort(
                            id = "manual-sensitive",
                            label = "Manual sensitive",
                            domainHosts = listOf("telegram.org", "signal.org", "www.whatsapp.com"),
                            quicHosts = listOf("discord.com", "www.whatsapp.com"),
                        ),
                    ),
            )

        val selected = selectStrategyProbeTargetsForSession("session-1", intent, isManual = false)
        val selection = requireNotNull(selected.strategyProbe?.targetSelection)

        assertNotEquals("all", selection.cohortId)
        assertTrue(selection.cohortId in listOf("safe-default", "manual-sensitive"))
        assertEquals(3, selected.domainTargets.size)
        assertEquals(2, selected.quicTargets.size)
    }

    @Test
    fun `manual analysis with invalid cohorts falls back`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-audit",
                family = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
                suiteId = "full_matrix_v1",
                domainTargets =
                    listOf(
                        DomainTarget(host = "fallback-a.example"),
                        DomainTarget(host = "fallback-b.example"),
                        DomainTarget(host = "fallback-c.example"),
                    ),
                quicTargets =
                    listOf(
                        QuicTarget(host = "fallback-quic-a.example"),
                        QuicTarget(host = "fallback-quic-b.example"),
                    ),
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "invalid",
                            label = "Invalid",
                            domainHosts = listOf("only-one.example"),
                            quicHosts = listOf("only-one-quic.example"),
                        ),
                    ),
            )

        val selected = selectStrategyProbeTargetsForSession("audit-session", intent, isManual = true)

        assertEquals(intent.domainTargets.map(DomainTarget::host), selected.domainTargets.map(DomainTarget::host))
        assertEquals(intent.quicTargets.map(QuicTarget::host), selected.quicTargets.map(QuicTarget::host))
        assertNull(selected.strategyProbe?.targetSelection)
    }

    @Test
    fun `quick strategy probe ignores audit cohorts`() {
        val intent =
            strategyProbeIntent(
                settings = defaultDiagnosticsAppSettings(),
                baseProxyConfigJson = null,
                profileId = "automatic-probing",
                family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                suiteId = "quick_v1",
                strategyProbeTargetCohorts =
                    listOf(
                        auditCohort(
                            id = "safe-default",
                            label = "Safe default",
                            domainHosts = listOf("www.youtube.com", "discord.com", "proton.me"),
                            quicHosts = listOf("www.youtube.com", "discord.com"),
                        ),
                    ),
            )

        val selected = selectStrategyProbeTargetsForSession("probe-session", intent)

        assertEquals(intent.domainTargets.map(DomainTarget::host), selected.domainTargets.map(DomainTarget::host))
        assertNull(selected.strategyProbe?.targetSelection)
    }

    @Test
    fun `preferred edges populate ordered connect ips for planner targets`() =
        runTest {
            val request =
                prepareStrategyProbeRequest(
                    settings = defaultDiagnosticsAppSettings(),
                    domainTargets = listOf(DomainTarget(host = "example.org")),
                    quicTargets = listOf(QuicTarget(host = "example.org")),
                    throughputTargets =
                        listOf(
                            ThroughputTarget(
                                id = "throughput",
                                label = "Throughput",
                                url = "https://example.org/file.bin",
                            ),
                        ),
                    preferredEdges =
                        mapOf(
                            "example.org" to
                                listOf(
                                    PreferredEdgeCandidate(
                                        ip = "203.0.113.10",
                                        transportKind = PreferredEdgeTransportTcp,
                                        ipVersion = PreferredEdgeIpVersionV4,
                                    ),
                                    PreferredEdgeCandidate(
                                        ip = "203.0.113.20",
                                        transportKind = PreferredEdgeTransportTcp,
                                        ipVersion = PreferredEdgeIpVersionV4,
                                    ),
                                    PreferredEdgeCandidate(
                                        ip = "203.0.113.30",
                                        transportKind = PreferredEdgeTransportQuic,
                                        ipVersion = PreferredEdgeIpVersionV4,
                                    ),
                                    PreferredEdgeCandidate(
                                        ip = "203.0.113.40",
                                        transportKind = PreferredEdgeTransportThroughput,
                                        ipVersion = PreferredEdgeIpVersionV4,
                                    ),
                                ),
                        ),
                )

            assertEquals(listOf("203.0.113.10", "203.0.113.20"), request.domainTargets.single().connectIps)
            assertEquals("203.0.113.10", request.domainTargets.single().connectIp)
            assertEquals(listOf("203.0.113.30"), request.quicTargets.single().connectIps)
            assertEquals("203.0.113.30", request.quicTargets.single().connectIp)
            assertEquals(listOf("203.0.113.40"), request.throughputTargets.single().connectIps)
            assertEquals("203.0.113.40", request.throughputTargets.single().connectIp)
        }

    private fun strategyProbeIntent(
        settings: com.poyka.ripdpi.proto.AppSettings,
        baseProxyConfigJson: String?,
        profileId: String = "strategy-probe",
        family: DiagnosticProfileFamily = DiagnosticProfileFamily.AUTOMATIC_PROBING,
        suiteId: String = "quick_v1",
        domainTargets: List<DomainTarget> = listOf(DomainTarget(host = "example.org")),
        quicTargets: List<QuicTarget> = listOf(QuicTarget(host = "example.org")),
        throughputTargets: List<ThroughputTarget> = emptyList(),
        strategyProbeTargetCohorts: List<StrategyProbeTargetCohortSpec> = emptyList(),
    ) = DiagnosticsIntent(
        profileId = profileId,
        displayName = "Strategy probe",
        settings = settings,
        kind = ScanKind.STRATEGY_PROBE,
        family = family,
        regionTag = null,
        executionPolicy =
            ExecutionPolicy(
                manualOnly = false,
                allowBackground = false,
                requiresRawPath = true,
                probePersistencePolicy = ProbePersistencePolicy.MANUAL_ONLY,
            ),
        packRefs = emptyList(),
        domainTargets = domainTargets,
        dnsTargets = emptyList(),
        tcpTargets = emptyList(),
        quicTargets = quicTargets,
        serviceTargets = emptyList(),
        circumventionTargets = emptyList(),
        throughputTargets = throughputTargets,
        whitelistSni = emptyList(),
        telegramTarget = null,
        strategyProbe = StrategyProbeRequest(suiteId = suiteId, baseProxyConfigJson = baseProxyConfigJson),
        strategyProbeTargetCohorts = strategyProbeTargetCohorts,
        requestedPathMode = ScanPathMode.RAW_PATH,
    )

    private fun auditCohort(
        id: String,
        label: String,
        domainHosts: List<String>,
        quicHosts: List<String>,
    ) = StrategyProbeTargetCohortSpec(
        id = id,
        label = label,
        domainTargets = domainHosts.map { host -> DomainTarget(host = host) },
        quicTargets = quicHosts.map { host -> QuicTarget(host = host) },
    )

    private suspend fun prepareStrategyProbeRequest(
        settings: com.poyka.ripdpi.proto.AppSettings,
        preferredDnsPath: com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate? = null,
        baseProxyConfigJson: String? = null,
        profileId: String = "strategy-probe",
        family: DiagnosticProfileFamily = DiagnosticProfileFamily.AUTOMATIC_PROBING,
        suiteId: String = "quick_v1",
        domainTargets: List<DomainTarget> = listOf(DomainTarget(host = "example.org")),
        quicTargets: List<QuicTarget> = listOf(QuicTarget(host = "example.org")),
        throughputTargets: List<ThroughputTarget> = emptyList(),
        preferredEdges: Map<String, List<PreferredEdgeCandidate>> = emptyMap(),
        strategyProbeTargetCohorts: List<StrategyProbeTargetCohortSpec> = emptyList(),
        scanOrigin: DiagnosticsScanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
        maxCandidates: Int? = null,
        targetOptimizer: DiagnosticsTargetOptimizer = DiagnosticsTargetOptimizer(),
    ): com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire {
        val json = diagnosticsTestJson()
        val intent =
            strategyProbeIntent(
                settings = settings,
                baseProxyConfigJson = baseProxyConfigJson,
                profileId = profileId,
                family = family,
                suiteId = suiteId,
                domainTargets = domainTargets,
                quicTargets = quicTargets,
                throughputTargets = throughputTargets,
                strategyProbeTargetCohorts = strategyProbeTargetCohorts,
            )
        val context = strategyProbeContext(settings, preferredDnsPath, preferredEdges)
        val factory =
            DiagnosticsScanRequestFactory(
                networkEpochProvider = FakeDiagnosticsNetworkEpochProvider(),
                networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                context = TestContext(),
                networkMetadataProvider = FakeNetworkMetadataProvider(),
                intentResolver =
                    object : DiagnosticsIntentResolver {
                        override suspend fun resolve(
                            profileId: String,
                            pathMode: ScanPathMode,
                        ): DiagnosticsIntent = intent
                    },
                scanContextCollector =
                    object : ScanContextCollector {
                        override suspend fun collect(intent: DiagnosticsIntent): ScanContext = context
                    },
                diagnosticsPlanner = DefaultDiagnosticsPlanner(),
                engineRequestEncoder = DefaultEngineRequestEncoder(),
                activeProbeSafetyPolicy = ActiveProbeSafetyPolicy(),
                targetOptimizer = targetOptimizer,
                json = json,
            )

        val prepared =
            factory.prepareScan(
                profile =
                    com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity(
                        id = profileId,
                        name = "Strategy probe",
                        source = "test",
                        version = 1,
                        requestJson =
                            diagnosticsProfileRequestJson(
                                json = json,
                                profileId = profileId,
                                displayName = "Strategy probe",
                                kind = ScanKind.STRATEGY_PROBE,
                                family = family,
                                targets =
                                    DiagnosticsProfileTargets(
                                        strategyProbe = StrategyProbeRequest(suiteId = suiteId),
                                    ),
                                allowBackground = true,
                            ),
                        updatedAt = 1L,
                    ),
                settings = settings,
                pathMode = ScanPathMode.RAW_PATH,
                scanOrigin = scanOrigin,
                exposeProgress = false,
                registerActiveBridge = false,
                maxCandidates = maxCandidates,
            )

        return json.decodeFromString(
            EngineScanRequestWire.serializer(),
            prepared.requestJson,
        )
    }
}
