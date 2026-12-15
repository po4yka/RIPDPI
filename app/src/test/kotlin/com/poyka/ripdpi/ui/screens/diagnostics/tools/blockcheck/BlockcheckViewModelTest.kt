package com.poyka.ripdpi.ui.screens.diagnostics.tools.blockcheck

import com.poyka.ripdpi.R
import com.poyka.ripdpi.core.detection.verdict.BlockLayer
import com.poyka.ripdpi.core.detection.verdict.BypassStrategyClass
import com.poyka.ripdpi.data.fakes.FakeAppSettingsRepository
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.effectiveTcpChainSteps
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeCandidate
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeCandidateProvider
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeResult
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeService
import com.poyka.ripdpi.diagnostics.strategy.summarizeStrategyProbeResults
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BlockcheckViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `verification requires every original target on the same completed vpn path`() {
        val targets = listOf("a.example", "b.example")
        val rows = targets.map { ProbeResult("domain_reachability", it, "tls_ok") }
        val session =
            DiagnosticScanSession(
                id = "measured",
                profileId = "default",
                pathMode = "IN_PATH",
                serviceMode = "VPN",
                status = "completed",
                summary = "",
                report = DiagnosticsSessionProjection(results = rows),
                startedAt = 10L,
                finishedAt = 20L,
                networkScopeKey = "network",
            )
        assertTrue(session.confirmsReachability(targets, "network"))
        assertFalse(session.confirmsReachability(targets, "other"))
        assertFalse(session.confirmsReachability(targets + "c.example", "network"))
        assertFalse(session.copy(status = "failed").confirmsReachability(targets, "network"))
        assertFalse(session.copy(pathMode = "RAW_PATH").confirmsReachability(targets, "network"))
        val conflict = rows + ProbeResult("domain_reachability", "a.example", "tls_timeout")
        val mixed = session.copy(report = DiagnosticsSessionProjection(results = conflict))
        assertFalse(mixed.confirmsReachability(targets, "network"))
    }

    @Test
    fun `failed probes cannot update settings`() =
        runTest {
            val repository = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val viewModel =
                testViewModel(
                    repository = repository,
                    results = listOf(result("fake", success = false, latencyMs = 90)),
                )
            viewModel.updateDomainsText("youtube.com")
            viewModel.startProbe()
            advanceUntilIdle()
            assertEquals(null, viewModel.uiState.value.bestStrategy)
            assertEquals(null, viewModel.uiState.value.recommendedStrategyId)
            viewModel.applyBestStrategy()
            viewModel.applyRecommendedStrategy()
            advanceUntilIdle()
            assertEquals(AppSettings.getDefaultInstance(), repository.snapshot())
        }

    @Test
    fun `startProbe ranks emitted results as they arrive`() =
        runTest {
            val viewModel =
                testViewModel(
                    results =
                        listOf(
                            result("split", success = false, latencyMs = 300),
                            result("fake", success = true, latencyMs = 90),
                        ),
                )

            viewModel.updateDomainsText("youtube.com")
            viewModel.startProbe()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(BlockcheckRunState.Complete, state.runState)
            assertEquals("fake", state.bestStrategy?.strategyId)
            assertEquals(2, state.results.size)
        }

    @Test
    fun `startProbe updates ranked strategies incrementally while stream is running`() =
        runTest {
            val probeService = StreamingStrategyProbeService()
            val viewModel =
                testViewModel(
                    probeService = probeService,
                    results = emptyList(),
                )
            val emittedResults =
                listOf(
                    result("split", success = false, latencyMs = 300),
                    result("fake", success = false, latencyMs = 100),
                    result("split", success = true, latencyMs = 50),
                )

            viewModel.startProbe()
            advanceUntilIdle()
            assertTrue(probeService.emit(emittedResults[0]))
            advanceUntilIdle()
            assertEquals(
                listOf("split"),
                viewModel.uiState.value.rankedStrategies
                    .map { it.strategyId },
            )
            assertEquals(1, viewModel.uiState.value.results.size)

            assertTrue(probeService.emit(emittedResults[1]))
            advanceUntilIdle()
            assertEquals(
                listOf("fake", "split"),
                viewModel.uiState.value.rankedStrategies
                    .map { it.strategyId },
            )
            assertEquals(2, viewModel.uiState.value.results.size)

            assertTrue(probeService.emit(emittedResults[2]))
            advanceUntilIdle()
            assertEquals(
                summarizeStrategyProbeResults(emittedResults).rankedStrategies,
                viewModel.uiState.value.rankedStrategies,
            )
            assertEquals(3, viewModel.uiState.value.results.size)

            viewModel.cancelProbe()
            advanceUntilIdle()
        }

    @Test
    fun `probe results do not revert domains edited during a run`() =
        runTest {
            val probeService = StreamingStrategyProbeService()
            val viewModel =
                testViewModel(
                    probeService = probeService,
                    results = emptyList(),
                )
            viewModel.updateDomainsText("a.example")

            viewModel.startProbe()
            advanceUntilIdle()
            viewModel.updateDomainsText("b.example\nc.example\n")
            assertTrue(probeService.emit(result("split", success = true, latencyMs = 140).copy(domain = "a.example")))
            advanceUntilIdle()

            assertEquals("b.example\nc.example\n", viewModel.uiState.value.domainsText)
            assertEquals(listOf("a.example"), viewModel.uiState.value.domains)
            assertEquals(1, viewModel.uiState.value.results.size)

            viewModel.cancelProbe()
            advanceUntilIdle()
            val report = Json.parseToJsonElement(viewModel.exportReport()).jsonObject
            assertEquals(listOf("a.example"), report.getValue("domains").jsonArray.map { it.jsonPrimitive.content })
            val confirmed =
                report
                    .getValue("all_target_profiles")
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("split", confirmed.getValue("strategy_id").jsonPrimitive.content)
            assertTrue(report.getValue("coverage_incomplete").jsonPrimitive.boolean)
        }

    @Test
    fun `cancel during diagnosis exports the unmeasured target plan`() =
        runTest {
            val runner =
                object : BlockcheckDiagnosisRunner {
                    override suspend fun diagnose(domains: List<String>): List<BlockcheckSiteDiagnosis> =
                        awaitCancellation()
                }
            val viewModel = testViewModel(results = emptyList(), diagnosisRunner = runner)
            viewModel.updateDomainsText("one.example")
            viewModel.startProbe()
            advanceUntilIdle()
            viewModel.cancelProbe()
            val report = Json.parseToJsonElement(viewModel.exportReport()).jsonObject
            assertEquals(2, viewModel.uiState.value.totalExpectedResults)
            assertTrue(report.getValue("coverage_incomplete").jsonPrimitive.boolean)
            assertTrue(report.getValue("all_target_profiles").jsonArray.isEmpty())
        }

    @Test
    fun `cancelProbe keeps partial results`() =
        runTest {
            val probeService = StreamingStrategyProbeService()
            val viewModel =
                testViewModel(
                    probeService = probeService,
                    results = emptyList(),
                )

            viewModel.startProbe()
            advanceUntilIdle()
            assertTrue(
                probeService.emit(result("split", success = true, latencyMs = 140).copy(domain = "a.example")),
            )
            advanceUntilIdle()
            viewModel.cancelProbe()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(BlockcheckRunState.Complete, state.runState)
            assertEquals(1, state.results.size)
            assertEquals("split", state.rankedStrategies.first().strategyId)
            assertEquals(null, state.bestStrategy)
        }

    @Test
    fun `startProbe shows empty state when no candidates are registered`() =
        runTest {
            val viewModel =
                testViewModel(
                    candidateProvider = FakeStrategyProbeCandidateProvider(emptyList()),
                    results = emptyList(),
                )

            viewModel.startProbe()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(BlockcheckRunState.Complete, state.runState)
            assertTrue(state.noStrategiesRegistered)
        }

    @Test
    fun `applyBestStrategy writes winner config and reloads native config`() =
        runTest {
            val repository = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val reloader = FakeBlockcheckStrategyReloader()
            val viewModel =
                testViewModel(
                    repository = repository,
                    reloader = reloader,
                    results = listOf(result("fake", success = true, latencyMs = 90)),
                )

            viewModel.updateDomainsText("youtube.com")
            viewModel.startProbe()
            advanceUntilIdle()
            viewModel.applyBestStrategy()
            advanceUntilIdle()

            val appliedStep =
                repository
                    .snapshot()
                    .effectiveTcpChainSteps()
                    .single()
            assertEquals(TcpChainStepKind.Fake, appliedStep.kind)
            assertEquals(1, reloader.reloadCount)
            assertEquals(R.string.blockcheck_message_strategy_applied, viewModel.uiState.value.messageRes)
            assertEquals(false, viewModel.uiState.value.verified)
            assertTrue(viewModel.uiState.value.canUndo)
            viewModel.undo()
            advanceUntilIdle()
            assertEquals(AppSettings.getDefaultInstance(), repository.snapshot())
            assertFalse(viewModel.uiState.value.canUndo)
            assertEquals(2, reloader.reloadCount)
        }

    @Test
    fun `startProbe maps diagnosis to matching recommended strategy class`() =
        runTest {
            val viewModel =
                testViewModel(
                    results =
                        listOf(
                            result("split", success = false, latencyMs = 300),
                            result("tlsrec_split", success = true, latencyMs = 90),
                        ),
                    diagnosisRunner =
                        FakeBlockcheckDiagnosisRunner(
                            listOf(
                                diagnosis(
                                    domain = "youtube.com",
                                    layer = BlockLayer.SNI_BASED_RESET,
                                    bypassClass = BypassStrategyClass.TLS_RECORD_SPLIT,
                                ),
                            ),
                        ),
                    candidateProvider =
                        FakeStrategyProbeCandidateProvider(
                            listOf(
                                StrategyProbeCandidate("fake", "Fake packet", "[tcp]\nfake auto(host)"),
                                StrategyProbeCandidate("tlsrec_split", "TLS record split", "[tcp]\ntlsrec split"),
                            ),
                        ),
                )

            viewModel.updateDomainsText("youtube.com")
            viewModel.startProbe()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(BlockLayer.SNI_BASED_RESET, state.primaryDiagnosis?.diagnosis?.layer)
            assertEquals(BypassStrategyClass.TLS_RECORD_SPLIT, state.primaryDiagnosis?.diagnosis?.bypassClass)
            assertEquals("tlsrec_split", state.recommendedStrategyId)
            assertEquals("TLS record split", state.recommendedStrategyLabel)
        }

    @Test
    fun `applyRecommendedStrategy writes matching class strategy`() =
        runTest {
            val repository = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val reloader = FakeBlockcheckStrategyReloader()
            val viewModel =
                testViewModel(
                    repository = repository,
                    reloader = reloader,
                    results = listOf(result("fake", success = true, latencyMs = 90)),
                    diagnosisRunner =
                        FakeBlockcheckDiagnosisRunner(
                            listOf(
                                diagnosis(
                                    domain = "youtube.com",
                                    layer = BlockLayer.IP_BLOCK,
                                    bypassClass = BypassStrategyClass.FAKE_PACKET_TTL,
                                ),
                            ),
                        ),
                )

            viewModel.updateDomainsText("youtube.com")
            viewModel.startProbe()
            advanceUntilIdle()
            viewModel.applyRecommendedStrategy()
            advanceUntilIdle()

            val appliedStep =
                repository
                    .snapshot()
                    .effectiveTcpChainSteps()
                    .single()
            assertEquals(TcpChainStepKind.Fake, appliedStep.kind)
            assertEquals(1, reloader.reloadCount)
        }

    @Test
    fun `only profiles with clean results on all original targets qualify`() =
        runTest {
            val first = result("split", success = true, latencyMs = 30).copy(domain = "a.example")
            val second = first.copy(domain = "b.example")
            val fake = first.copy(strategyId = "fake", strategyLabel = "Fake")
            val viewModel =
                testViewModel(results = listOf(first, first, second, fake, fake, fake.copy(domain = "other.example")))
            viewModel.updateDomainsText(" a.example \nb.example\na.example")
            viewModel.startProbe()
            advanceUntilIdle()
            val state = viewModel.uiState.value
            assertEquals(listOf("a.example", "b.example"), state.domains)
            assertEquals(listOf("split"), state.targetCoverage().confirmed.map { it.strategyId })
            assertTrue(state.targetCoverage().incomplete)
            val measured =
                state.copy(
                    results = (state.results + fake.copy(domain = "b.example", success = false)).toImmutableList(),
                )
            assertFalse(measured.targetCoverage().incomplete)
            val conflicting =
                measured.copy(
                    results = (measured.results + second.copy(dnsTampered = true)).toImmutableList(),
                )
            assertTrue(conflicting.targetCoverage().confirmed.isEmpty())
            val both = state.copy(results = (state.results + fake.copy(domain = "b.example")).toImmutableList())
            assertEquals(
                setOf("split", "fake"),
                both
                    .targetCoverage()
                    .confirmed
                    .map { it.strategyId }
                    .toSet(),
            )
        }

    @Test
    fun `exportReport includes raw results and ranked summary`() {
        val report =
            encodeBlockcheckReport(
                BlockcheckUiState(
                    runState = BlockcheckRunState.Complete,
                    diagnoses =
                        listOf(
                            diagnosis(
                                domain = "youtube.com",
                                layer = BlockLayer.DNS_POISONING,
                                bypassClass = BypassStrategyClass.ENCRYPTED_DNS,
                            ),
                        ).toImmutableList(),
                    results = listOf(result("fake", success = true, latencyMs = 90)).toImmutableList(),
                    rankedStrategies =
                        listOf(
                            com.poyka.ripdpi.diagnostics.strategy.RankedStrategyProbeResult(
                                strategyId = "fake",
                                strategyLabel = "Fake packet",
                                total = 1,
                                successes = 1,
                                successRate = 1.0,
                                averageLatencyMs = 90,
                                dnsTamperedCount = 0,
                            ),
                        ).toImmutableList(),
                ),
            )

        assertTrue(report.contains("\"strategy_id\": \"fake\""))
        assertTrue(report.contains("\"ranked_strategies\""))
        assertTrue(report.contains("\"layer\": \"dns_poisoning\""))
        assertTrue(report.contains("\"bypass_class\": \"encrypted_dns\""))
    }

    private fun testViewModel(
        repository: FakeAppSettingsRepository = FakeAppSettingsRepository(AppSettings.getDefaultInstance()),
        reloader: FakeBlockcheckStrategyReloader = FakeBlockcheckStrategyReloader(),
        probeService: StrategyProbeService? = null,
        candidateProvider: StrategyProbeCandidateProvider = FakeStrategyProbeCandidateProvider(),
        diagnosisRunner: BlockcheckDiagnosisRunner = FakeBlockcheckDiagnosisRunner(),
        results: List<StrategyProbeResult>,
    ): BlockcheckViewModel =
        BlockcheckViewModel(
            recheck =
                object : BlockcheckRecheck {
                    override suspend fun network(): String = "test-network"

                    override suspend fun verify(
                        domains: List<String>,
                        network: String,
                    ): Boolean = false
                },
            orchestrator =
                BlockcheckProbeOrchestrator(
                    probeService = probeService ?: FakeStrategyProbeService(results),
                    candidateProvider = candidateProvider,
                    diagnosisRunner = diagnosisRunner,
                ),
            recommendationRepository =
                DefaultBlockcheckRecommendationRepository(
                    appSettingsRepository = repository,
                    reloader = reloader,
                ),
        )
}

private fun diagnosis(
    domain: String,
    layer: BlockLayer,
    bypassClass: BypassStrategyClass,
): BlockcheckSiteDiagnosis = blockcheckDiagnosis(domain = domain, layer = layer, bypassClass = bypassClass)

private fun result(
    strategyId: String,
    success: Boolean,
    latencyMs: Long,
): StrategyProbeResult = blockcheckProbeResult(strategyId = strategyId, success = success, latencyMs = latencyMs)
