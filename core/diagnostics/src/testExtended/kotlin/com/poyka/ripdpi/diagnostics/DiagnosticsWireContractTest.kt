package com.poyka.ripdpi.diagnostics

import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectModeVerdictResult
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.diagnostics.contract.engine.DiagnosticsEngineSchemaVersion
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeResultWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskFamily
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProgressWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.contract.engine.GoldenContractSupport
import com.poyka.ripdpi.diagnostics.contract.engine.ScanReportDisposition
import com.poyka.ripdpi.diagnostics.contract.engine.repoFixture
import com.poyka.ripdpi.diagnostics.domain.decodeEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.decodeStoredEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toScanReport
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DirectModeVerdict
import com.poyka.ripdpi.diagnostics.model.ExecutionPlanProbeTaskFamily
import com.poyka.ripdpi.diagnostics.model.ExecutionPlanSnapshot
import com.poyka.ripdpi.diagnostics.model.ExecutionPlanTargetCounts
import com.poyka.ripdpi.diagnostics.model.ExecutionStageSnapshot
import com.poyka.ripdpi.diagnostics.model.ObservationFact
import com.poyka.ripdpi.diagnostics.model.ObservationKind
import com.poyka.ripdpi.diagnostics.model.ResolverRecommendation
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.StrategyCandidatePlanSnapshot
import com.poyka.ripdpi.diagnostics.model.StrategyExecutionPlanSnapshot
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditAssessment
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidence
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditCoverage
import com.poyka.ripdpi.diagnostics.model.StrategyProbeCompletionKind
import com.poyka.ripdpi.diagnostics.model.StrategyProbeProgressLane
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRecommendation
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeTargetSelection
import com.poyka.ripdpi.diagnostics.model.StrategyRecommendation
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionConcurrencyAssessment
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionConcurrencyCellStatus
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionConcurrencyObservationFact
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionConcurrencyVerdict
import com.poyka.ripdpi.diagnostics.model.strategy.CandidateRuntimeCleanupDetail
import com.poyka.ripdpi.diagnostics.model.strategy.CandidateRuntimeCleanupOutcome
import com.poyka.ripdpi.diagnostics.model.strategy.CandidateRuntimeCleanupReceipt
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiEvidence
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiEvidenceSource
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiVerdict
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiVerdictStatus
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyActivePathAuthority
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyActivePathObservation
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyDesyncExecutionReceipt
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyEmitterTier
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionDisposition
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionFamily
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionTransport
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyOffsetMarkerBase
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeAttemptExecutionEvidence
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeObservationRole
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeResponseStage
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRouteFeature
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyTlsPreludeKind
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyUdpIpv6ExtensionProfile
import com.poyka.ripdpi.diagnostics.model.strategy.TransportFamily
import com.poyka.ripdpi.diagnostics.model.strategy.TransportPivotRecommendation
import com.poyka.ripdpi.diagnostics.model.strategy.TransportPivotViability
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsWireContractTest {
    private val contractJson =
        Json {
            encodeDefaults = true
            explicitNulls = true
        }

    @Test
    fun `execution plan accepts a missing emitter requirement flag`() {
        val plan = sampleCandidatePlan("baseline_current")
        val encoded = contractJson.encodeToJsonElement(plan).jsonObject
        assertEquals(JsonPrimitive(false), encoded["exactEmitterRequiresRoot"])
        val decoded =
            contractJson.decodeFromJsonElement<StrategyCandidatePlanSnapshot>(
                JsonObject(encoded - "exactEmitterRequiresRoot"),
            )
        assertEquals(plan, decoded)
    }

    @Test
    fun `candidate cap omissions are optional and distinct from deadline skips`() {
        val stage = ExecutionStageSnapshot("strategy_tcp_candidates", 1, 1, 0, 0)
        val legacy = contractJson.encodeToJsonElement(stage).jsonObject
        assertFalse(legacy.containsKey("candidateIdsOmittedByCap"))
        assertEquals(stage, contractJson.decodeFromJsonElement<ExecutionStageSnapshot>(legacy))

        val capped = stage.copy(candidateIdsOmittedByCap = listOf("other-candidate"))
        val encoded = contractJson.encodeToJsonElement(capped).jsonObject
        assertEquals(JsonArray(listOf(JsonPrimitive("other-candidate"))), encoded["candidateIdsOmittedByCap"])
        assertEquals(capped, contractJson.decodeFromJsonElement<ExecutionStageSnapshot>(encoded))
    }

    @Test
    fun `candidate plan decodes when the exact emitter flag is absent`() {
        val candidate = sampleCandidatePlan("baseline_current")
        val encoded = contractJson.encodeToJsonElement(candidate).jsonObject
        val encodedWithoutFlag = JsonObject(encoded - "exactEmitterRequiresRoot")
        assertEquals(candidate, contractJson.decodeFromJsonElement<StrategyCandidatePlanSnapshot>(encodedWithoutFlag))
    }

    @Test
    fun `http mutation receipt evidence keeps absence false and true distinct`() {
        val legacy =
            StrategyDesyncExecutionReceipt(
                disposition = StrategyExecutionDisposition.ACTIVATION_SKIPPED,
                plannedSteps = 0,
                attemptedActions = 1,
                completedActions = 1,
                realWritesCommitted = 1,
                completedAwaits = 0,
                payloadBytesCommitted = 37,
            )
        val encodedLegacy = contractJson.encodeToJsonElement(legacy).jsonObject
        assertFalse(encodedLegacy.containsKey("httpMutated"))
        assertNull(contractJson.decodeFromJsonElement<StrategyDesyncExecutionReceipt>(encodedLegacy).httpMutated)
        for (value in listOf(false, true)) {
            val encoded = contractJson.encodeToJsonElement(legacy.copy(httpMutated = value)).jsonObject
            assertEquals(JsonPrimitive(value), encoded["httpMutated"])
            val decoded = contractJson.decodeFromJsonElement<StrategyDesyncExecutionReceipt>(encoded)
            assertEquals(value, decoded.httpMutated)
            assertEquals(StrategyExecutionDisposition.ACTIVATION_SKIPPED, decoded.disposition)
        }
    }

    @Test
    fun `diagnostics schema version matches contract fixture`() {
        val fixture = GoldenContractSupport.readSharedFixture("diagnostics_schema_version.json")
        val contract = Json.decodeFromString<JsonObject>(fixture.trim())
        val rustVersion = (contract["schemaVersion"] as JsonPrimitive).content.toInt()
        assertEquals("Diagnostics schema version mismatch", DiagnosticsEngineSchemaVersion, rustVersion)
    }

    @Test
    fun `kotlin diagnostics progress fields match contract fixture`() {
        val rustFields = readFieldManifest("diagnostics_progress_fields.json")
        val kotlinFields = extractProgressFields()
        assertEquals("EngineProgressWire field mismatch", rustFields.sorted(), kotlinFields.sorted())
    }

    @Test
    fun `kotlin diagnostics report fields are superset of contract fixture`() {
        val rustFields = readFieldManifest("diagnostics_scan_report_fields.json")
        val kotlinFields = extractReportFields()
        val missing = rustFields - kotlinFields
        assertTrue("Kotlin EngineScanReportWire is missing fields: $missing", missing.isEmpty())
    }

    @Test
    fun `cleanup receipt survives kotlin wire codec`() {
        val report = buildSampleReportForFieldExtraction()

        val decoded = contractJson.decodeFromJsonElement<EngineScanReportWire>(contractJson.encodeToJsonElement(report))

        assertEquals(report.candidateRuntimeCleanup, decoded.candidateRuntimeCleanup)
    }

    @Test
    fun `report execution plan decodes every probe family the engine accepts`() {
        val requestFamilies = EngineProbeTaskFamily.entries.map { it.name }
        val report = contractJson.encodeToJsonElement(buildSampleReportForFieldExtraction()) as JsonObject
        val plan = report.getValue("executionPlan") as JsonObject
        val families = JsonArray(requestFamilies.map(::JsonPrimitive))
        val payload =
            JsonObject(report + ("executionPlan" to JsonObject(plan + ("probeTaskFamilies" to families)))).toString()

        val decoded = contractJson.decodeEngineScanReportWire(payload)

        assertEquals(requestFamilies, decoded.executionPlan?.probeTaskFamilies?.map { it.name })
    }

    @Test
    fun `stored schema eight report decodes as unverified while live decoder rejects it`() {
        val legacyPayload = repoFixture("diagnostics-contract-fixtures/engine_report_schema_v8.json").readText()

        val stored = contractJson.decodeStoredEngineScanReportWire(legacyPayload).toScanReport()
        val liveDecode = runCatching { contractJson.decodeEngineScanReportWire(legacyPayload) }

        assertEquals(8, contractJson.decodeStoredEngineScanReportWire(legacyPayload).schemaVersion)
        assertNull(stored.strategyProbeReport)
        assertFalse(liveDecode.isSuccess)
    }

    @Test
    fun `stored schema ten report stays readable after the schema eleven bump`() {
        val current = repoFixture("diagnostics-contract-fixtures/engine_report_current.json").readText()
        val schemaTen =
            current.replaceFirst(
                "\"schemaVersion\": $DiagnosticsEngineSchemaVersion,",
                "\"schemaVersion\": 10,",
            )

        assertEquals(10, contractJson.decodeStoredEngineScanReportWire(schemaTen).schemaVersion)
        assertFalse(runCatching { contractJson.decodeEngineScanReportWire(schemaTen) }.isSuccess)
        assertFalse(
            runCatching {
                contractJson.decodeStoredEngineScanReportWire(
                    schemaTen.replaceFirst("\"schemaVersion\": 10,", "\"schemaVersion\": 9,"),
                )
            }.isSuccess,
        )
    }

    @Test
    fun `stored schema eight strategy candidate without receipts remains unverified`() {
        val current = contractJson.encodeToJsonElement(buildSampleReportForFieldExtraction()) as JsonObject
        val strategy = current.getValue("strategyProbeReport") as JsonObject
        val legacyCandidateFields =
            setOf(
                "activeSnapshotFaithful",
                "desyncExecutionRequired",
                "runtimeTerminalStatus",
                "executionEvidenceComplete",
                "executionAttempts",
                "routeFeatures",
                "observationRole",
            )

        fun legacyCandidates(key: String): JsonArray =
            JsonArray(
                (strategy.getValue(key) as JsonArray).map { candidate ->
                    JsonObject((candidate as JsonObject).filterKeys { it !in legacyCandidateFields })
                },
            )
        val legacyStrategy =
            JsonObject(
                strategy
                    .filterKeys { it != "activePathObservation" }
                    .plus("tcpCandidates" to legacyCandidates("tcpCandidates"))
                    .plus("quicCandidates" to legacyCandidates("quicCandidates")),
            )
        val legacyPayload =
            JsonObject(
                current
                    .plus("schemaVersion" to JsonPrimitive(8))
                    .plus("strategyProbeReport" to legacyStrategy),
            ).toString()

        val stored = contractJson.decodeStoredEngineScanReportWire(legacyPayload).toScanReport()
        val strategyProbe = requireNotNull(stored.strategyProbeReport)
        val baseline = strategyProbe.tcpCandidates.single { it.id == "baseline_current" }

        assertFalse(baseline.activeSnapshotFaithful)
        assertEquals(StrategyProbeRuntimeTerminalStatus.UNAVAILABLE, baseline.runtimeTerminalStatus)
        assertFalse(baseline.executionEvidenceComplete)
        assertTrue(baseline.executionAttempts.isEmpty())
        assertNull(strategyProbe.activePathObservation)
    }

    private fun readFieldManifest(filename: String): Set<String> {
        val fixture = GoldenContractSupport.readSharedFixture(filename)
        val array = Json.decodeFromString<JsonArray>(fixture.trim())
        return array.map { (it as JsonPrimitive).content }.toSet()
    }

    private fun extractProgressFields(): Set<String> {
        val progress =
            EngineProgressWire(
                sessionId = "s",
                phase = "p",
                completedSteps = 5,
                totalSteps = 10,
                message = "m",
                latestProbeTarget = "t",
                latestProbeOutcome = "o",
            )
        return extractFieldPaths(contractJson.encodeToJsonElement(progress))
    }

    private fun extractReportFields(): Set<String> {
        val report = buildSampleReportForFieldExtraction()
        return extractFieldPaths(contractJson.encodeToJsonElement(report))
    }

    private fun buildSampleReportForFieldExtraction(): EngineScanReportWire {
        val dnsShortCircuitRationale =
            "Baseline DNS tampering short-circuited the audit before fallback candidates ran"
        return EngineScanReportWire(
            sessionId = "s",
            profileId = "p",
            reportDisposition = ScanReportDisposition.CHECKPOINT,
            pathMode = ScanPathMode.RAW_PATH,
            startedAt = 1000,
            finishedAt = 2000,
            summary = "ok",
            candidateRuntimeCleanup = sampleCandidateRuntimeCleanup(),
            results =
                listOf(
                    EngineProbeResultWire(
                        probeType = "dns",
                        target = "t",
                        outcome = "o",
                        probeRetryCount = 0,
                    ),
                ),
            resolverRecommendation =
                ResolverRecommendation(
                    triggerOutcome = "dns_tampering",
                    selectedResolverId = "cloudflare",
                    selectedProtocol = "doh",
                    selectedEndpoint = "1.1.1.1:443",
                    selectedBootstrapIps = listOf("1.1.1.1"),
                    selectedHost = "cloudflare-dns.com",
                    selectedPort = 443,
                    selectedTlsServerName = "cloudflare-dns.com",
                    selectedDohUrl = "https://cloudflare-dns.com/dns-query",
                    rationale = "DNS tampering detected",
                    persistable = true,
                ),
            strategyRecommendation =
                StrategyRecommendation(
                    triggerOutcomes = listOf("tls_blocked"),
                    recommendedFamily = "tlsrec_split",
                    blockingPattern = "sni_tls_suspect",
                    rationale = "Escalate to TLS record split families",
                    evidence = listOf("tls_post_client_hello_failure"),
                ),
            directModeVerdict =
                DirectModeVerdict(
                    result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                    reasonCode = DirectModeReasonCode.IP_BLOCKED,
                    transportClass = DirectTransportClass.IP_BLOCK_SUSPECT,
                    authority = "example.org",
                    cooldownUntil = 2600,
                ),
            strategyProbeReport = buildSampleStrategyProbeReport(dnsShortCircuitRationale),
            confirmGoodDpiVerdict =
                ConfirmGoodDpiVerdict(
                    status = ConfirmGoodDpiVerdictStatus.SUSPECTED,
                    evidence = confirmGoodEvidence(),
                ),
            observations = listOf(connectionConcurrencyObservation()),
            engineAnalysisVersion = "1.0",
            classifierVersion = "1.0",
            packVersions = mapOf("core" to 1),
            executionPlan = sampleExecutionPlan(),
        )
    }

    private fun sampleCandidateRuntimeCleanup() =
        CandidateRuntimeCleanupReceipt(
            started = 1,
            stopped = 1,
            joined = 1,
            forcedAbort = 0,
            candidates =
                listOf(
                    CandidateRuntimeCleanupDetail(
                        scanSessionId = "s",
                        candidateId = "candidate",
                        lane = StrategyProbeProgressLane.TCP,
                        outcome = CandidateRuntimeCleanupOutcome.GRACEFUL,
                        addressAttemptCount = 1,
                        connectionRefusedCount = 0,
                        duplicateRefusalCount = 0,
                        drainLatencyMs = 1,
                        forcedAbort = false,
                    ),
                ),
            duplicateRefusalCount = 0,
            addressAttemptCount = 1,
            connectionRefusedCount = 0,
            drainLatencyMs = 1,
            cleanupOutcome = CandidateRuntimeCleanupOutcome.GRACEFUL,
        )

    private fun sampleExecutionPlan() =
        ExecutionPlanSnapshot(
            planVersion = "execution_plan_v1",
            scanKind = ScanKind.STRATEGY_PROBE,
            profileFamily = DiagnosticProfileFamily.AUTOMATIC_AUDIT,
            pathMode = ScanPathMode.RAW_PATH,
            transportKind = "direct",
            stageOrder = listOf("strategy_probe"),
            totalSteps = 1,
            scanDeadlineMs = 300_000,
            packRefs = listOf("default"),
            probeTaskFamilies = listOf(ExecutionPlanProbeTaskFamily.WEB),
            targetCounts =
                ExecutionPlanTargetCounts(
                    domainTargetCount = 1,
                    dnsTargetCount = 1,
                    tcpTargetCount = 1,
                    quicTargetCount = 1,
                    serviceTargetCount = 1,
                    circumventionTargetCount = 1,
                    throughputTargetCount = 1,
                    whitelistSniCount = 1,
                    telegramTargetCount = 1,
                    strategySelectedDomainCount = 1,
                    strategySelectedQuicCount = 1,
                ),
            strategy =
                StrategyExecutionPlanSnapshot(
                    suiteId = "full_matrix_v1",
                    inventorySemantics = "ordered_pre_runtime_filter_pool",
                    probeSeed = "18446744073709551615",
                    maxCandidates = 44,
                    tcpCandidates = listOf(sampleCandidatePlan("baseline_current")),
                    quicCandidates = listOf(sampleCandidatePlan("quic_disabled")),
                    shortCircuitHostfake = true,
                    shortCircuitQuicBurst = true,
                    familyFailureThreshold = 2,
                ),
            stageExecutions =
                listOf(
                    ExecutionStageSnapshot(
                        stageId = "strategy_tcp_candidates",
                        plannedSteps = 2,
                        executedSteps = 1,
                        skippedByStageBudgetSteps = 0,
                        skippedByGlobalDeadlineSteps = 1,
                    ),
                ),
        )

    private fun sampleCandidatePlan(id: String) =
        StrategyCandidatePlanSnapshot(
            id = id,
            label = "Candidate",
            family = "baseline",
            emitterTier = StrategyEmitterTier.NON_ROOT_PRODUCTION,
            requiresExternalEmitter = false,
            approximateFallbackFamily = "split",
            quicLayoutFamily = "initial",
            eligibility = "always",
            warmup = "none",
            preserveAdaptiveFakeTtl = false,
            requiresFakeTtl = false,
            requiresTcpFastOpen = false,
            requiredCapabilities = listOf("ttl_write"),
        )

    private fun connectionConcurrencyObservation() =
        ObservationFact(
            kind = ObservationKind.CONNECTION_CONCURRENCY,
            target = "control.example",
            connectionConcurrency =
                ConnectionConcurrencyObservationFact(
                    cohortId = "global-platform-control-v1",
                    tlsProfileId = "firefox_stable",
                    requestedParallelism = 4,
                    observedPeakParallelism = 4,
                    launchSpreadMs = 20,
                    burstWindowMs = 400,
                    successes = 0,
                    failures = 4,
                    blockSignals = listOf("silent_drop"),
                    status = ConnectionConcurrencyCellStatus.BLOCKED,
                ),
            evidence = listOf("same_profile_parallel_failure"),
        )

    private fun skippedCandidate(
        id: String,
        label: String,
        family: String,
        totalTargets: Int,
        totalWeight: Int,
    ) = StrategyProbeCandidateSummary(
        id = id,
        label = label,
        family = family,
        outcome = "skipped",
        rationale = "DNS tampering detected before fallback; strategy escalation skipped",
        succeededTargets = 0,
        totalTargets = totalTargets,
        weightedSuccessScore = 0,
        totalWeight = totalWeight,
        qualityScore = 0,
        skipped = true,
    )

    private fun buildSampleStrategyProbeReport(dnsShortCircuitRationale: String): StrategyProbeReport =
        StrategyProbeReport(
            suiteId = "full_matrix_v1",
            tcpCandidates = listOf(sampleTcpCandidateWithEvidence()),
            quicCandidates = listOf(sampleQuicCandidateWithEvidence()),
            recommendation =
                StrategyProbeRecommendation(
                    tcpCandidateId = "baseline_current",
                    tcpCandidateLabel = "Current strategy",
                    quicCandidateId = "quic_ipfrag2_profiled",
                    quicCandidateLabel = "QUIC profiled fragmentation",
                    rationale = "Resolver override recommended",
                    recommendedProxyConfigJson = "{}",
                    transportPivot =
                        TransportPivotRecommendation(
                            reasonCode = "confirm_good_dpi_suspected",
                            preferredFamily = TransportFamily.UDP_QUIC,
                            viability = TransportPivotViability.CONFIRMED,
                            selectedRelayRole = "hysteria2",
                        ),
                ),
            completionKind = StrategyProbeCompletionKind.DNS_SHORT_CIRCUITED,
            connectionConcurrencyAssessment =
                ConnectionConcurrencyAssessment(
                    verdict = ConnectionConcurrencyVerdict.CONJUNCTION_CONFIRMED,
                    selectedProfileId = "firefox_stable",
                    safeCap = 4,
                    plannedCells = 36,
                    cleanCells = 30,
                    affectedTargets = 2,
                    healthyCapsByProfile = mapOf("firefox_stable" to 4),
                    warnings = listOf("Cohort-scoped evidence only"),
                ),
            auditAssessment =
                StrategyProbeAuditAssessment(
                    dnsShortCircuited = true,
                    coverage =
                        StrategyProbeAuditCoverage(
                            tcpCandidatesPlanned = 11,
                            tcpCandidatesExecuted = 0,
                            tcpCandidatesSkipped = 1,
                            tcpCandidatesNotApplicable = 0,
                            quicCandidatesPlanned = 2,
                            quicCandidatesExecuted = 0,
                            quicCandidatesSkipped = 1,
                            quicCandidatesNotApplicable = 0,
                            tcpWinnerSucceededTargets = 0,
                            tcpWinnerTotalTargets = 6,
                            quicWinnerSucceededTargets = 0,
                            quicWinnerTotalTargets = 2,
                            matrixCoveragePercent = 0,
                            winnerCoveragePercent = 0,
                        ),
                    confidence =
                        StrategyProbeAuditConfidence(
                            level = StrategyProbeAuditConfidenceLevel.LOW,
                            score = 35,
                            rationale = dnsShortCircuitRationale,
                            warnings = listOf("$dnsShortCircuitRationale."),
                        ),
                ),
            targetSelection =
                StrategyProbeTargetSelection(
                    cohortId = "global-core",
                    cohortLabel = "Global core",
                    domainHosts = listOf("www.youtube.com", "discord.com"),
                    quicHosts = listOf("www.youtube.com"),
                ),
            activePathObservation =
                StrategyActivePathObservation(
                    role = StrategyProbeObservationRole.ACTIVE_SERVICE_IN_PATH,
                    responseStage = StrategyProbeResponseStage.RESPONSE_OBSERVED,
                    activePathAuthority = StrategyActivePathAuthority.OWNED_ROUTE_LEASE_AT_SCAN,
                    attemptedTargets = 2,
                    routeReachedTargets = 1,
                    responseObservedTargets = 1,
                    successfulTargets = 1,
                ),
        )

    private fun sampleTcpCandidateWithEvidence() =
        skippedCandidate("baseline_current", "Current strategy", "baseline_current", 6, 18).copy(
            activeSnapshotFaithful = true,
            runtimeTerminalStatus = StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN,
            executionEvidenceComplete = true,
            executionAttempts =
                listOf(
                    StrategyProbeAttemptExecutionEvidence(
                        probeSucceeded = true,
                        complete = true,
                        responseStage = StrategyProbeResponseStage.RESPONSE_OBSERVED,
                        receipts =
                            listOf(
                                StrategyDesyncExecutionReceipt(
                                    connectionOrdinal = 1,
                                    transport = StrategyExecutionTransport.TCP,
                                    disposition = StrategyExecutionDisposition.APPLIED,
                                    configuredFamily = StrategyExecutionFamily.TLS_RECORD_SPLIT,
                                    effectiveFamily = StrategyExecutionFamily.TLS_RECORD_SPLIT,
                                    markerBase = StrategyOffsetMarkerBase.HOST,
                                    markerDelta = 1,
                                    resolvedOffset = 42,
                                    plannedSteps = 1,
                                    attemptedActions = 3,
                                    completedActions = 3,
                                    realWritesCommitted = 2,
                                    completedAwaits = 1,
                                    payloadBytesCommitted = 128,
                                    tlsRecordPreludeApplied = true,
                                    tlsPreludeConfiguredCount = 1,
                                    tlsPreludeAppliedCount = 1,
                                    tlsPreludeKind = StrategyTlsPreludeKind.TLS_REC,
                                    tlsPreludeMarkerBase = StrategyOffsetMarkerBase.EXT_LEN,
                                    tlsPreludeMarkerDelta = 0,
                                    tlsPreludeResolvedOffset = 37,
                                ),
                            ),
                    ),
                ),
            routeFeatures = listOf(StrategyProbeRouteFeature.UPSTREAM_RELAY),
        )

    private fun sampleQuicCandidateWithEvidence() =
        skippedCandidate(
            "quic_ipfrag2_profiled",
            "QUIC profiled fragmentation",
            "quic_ipfrag2_ipv6_ext",
            2,
            4,
        ).copy(
            outcome = "success",
            succeededTargets = 1,
            skipped = false,
            activeSnapshotFaithful = true,
            desyncExecutionRequired = true,
            runtimeTerminalStatus = StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN,
            executionEvidenceComplete = true,
            executionAttempts =
                listOf(
                    StrategyProbeAttemptExecutionEvidence(
                        probeSucceeded = true,
                        complete = true,
                        responseStage = StrategyProbeResponseStage.RESPONSE_OBSERVED,
                        receipts =
                            listOf(
                                StrategyDesyncExecutionReceipt(
                                    connectionOrdinal = 1,
                                    transport = StrategyExecutionTransport.UDP,
                                    disposition = StrategyExecutionDisposition.APPLIED,
                                    configuredFamily = StrategyExecutionFamily.QUIC_IP_FRAGMENT2,
                                    effectiveFamily = StrategyExecutionFamily.QUIC_IP_FRAGMENT2,
                                    plannedSteps = 1,
                                    attemptedActions = 2,
                                    completedActions = 2,
                                    realWritesCommitted = 1,
                                    completedAwaits = 0,
                                    payloadBytesCommitted = 128,
                                    udpIpv6ExtensionProfile =
                                        StrategyUdpIpv6ExtensionProfile.HOP_BY_HOP_DESTINATION_OPTIONS,
                                ),
                            ),
                    ),
                ),
        )

    private fun confirmGoodEvidence() =
        ConfirmGoodDpiEvidence(
            source = ConfirmGoodDpiEvidenceSource.MIXED,
            stalledFlowCount = 2,
            distinctTargetCount = 2,
            catalogProfileValidated = true,
            realityHandshakeConfirmed = true,
            applicationResponseBytes = 0,
            quicControlSucceeded = true,
        )

    private fun extractFieldPaths(
        element: JsonElement,
        prefix: String = "",
    ): Set<String> {
        val paths = mutableSetOf<String>()
        if (element !is JsonObject) return paths
        for ((key, child) in element) {
            val path = if (prefix.isEmpty()) key else "$prefix.$key"
            paths.addAll(resolveChildFieldPaths(child, path))
        }
        return paths
    }

    private fun resolveChildFieldPaths(
        child: JsonElement,
        path: String,
    ): Set<String> =
        when (child) {
            is JsonObject -> {
                extractFieldPaths(child, path)
            }

            is JsonArray -> {
                val first = child.firstOrNull()
                setOf("$path[]") + if (first is JsonObject) extractFieldPaths(first, "$path[]") else emptySet()
            }

            else -> {
                setOf(path)
            }
        }
}
