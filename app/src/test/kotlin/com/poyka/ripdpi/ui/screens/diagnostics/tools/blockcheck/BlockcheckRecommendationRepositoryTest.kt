package com.poyka.ripdpi.ui.screens.diagnostics.tools.blockcheck

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.fakes.FakeAppSettingsRepository
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.effectiveTcpChainSteps
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeCandidate
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BlockcheckRecommendationRepositoryTest {
    @Test
    fun `a second activation waits for rollback after a thrown reload`() =
        runTest {
            val store = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val release = CompletableDeferred<Unit>()
            val delayed =
                object : AppSettingsRepository by store {
                    override suspend fun update(transform: AppSettings.Builder.() -> Unit) {
                        store.update(transform)
                        release.await()
                    }
                }
            val throwing =
                object : BlockcheckStrategyReloader {
                    override fun reloadConfig(): String? = error("reload failed")
                }
            val first = DefaultBlockcheckRecommendationRepository(delayed, throwing)
            val second = DefaultBlockcheckRecommendationRepository(store, FakeBlockcheckStrategyReloader())
            val failed = async { first.applyStrategy("fake", candidates()) }
            runCurrent()
            val applied = async { second.applyStrategy("split", candidates()) }
            runCurrent()
            assertEquals(
                TcpChainStepKind.Fake,
                store
                    .snapshot()
                    .effectiveTcpChainSteps()
                    .single()
                    .kind,
            )
            release.complete(Unit)
            assertEquals(BlockcheckApplyOutcome.ReloadFailed(null), failed.await())
            assertEquals(BlockcheckApplyOutcome.Applied, applied.await())
            assertEquals(
                TcpChainStepKind.Split,
                store
                    .snapshot()
                    .effectiveTcpChainSteps()
                    .single()
                    .kind,
            )
        }

    @Test
    fun `applyStrategy writes winner config and reloads`() =
        runTest {
            val settings = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val reloader = FakeBlockcheckStrategyReloader()
            val repository = DefaultBlockcheckRecommendationRepository(settings, reloader)

            val outcome =
                repository.applyStrategy(
                    strategyId = "fake",
                    candidates = candidates(),
                )

            assertEquals(BlockcheckApplyOutcome.Applied, outcome)
            assertEquals(1, reloader.reloadCount)
            val appliedStep =
                settings
                    .snapshot()
                    .effectiveTcpChainSteps()
                    .single()
            assertEquals(TcpChainStepKind.Fake, appliedStep.kind)
        }

    @Test
    fun `applyStrategy sets chain steps from configDsl when present`() =
        runTest {
            val settings = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val reloader = FakeBlockcheckStrategyReloader()
            val repository = DefaultBlockcheckRecommendationRepository(settings, reloader)

            repository.applyStrategy(
                strategyId = "fake",
                candidates = listOf(StrategyProbeCandidate("fake", "Fake packet", "[tcp]\nfake auto(host)")),
            )

            // configDsl is parsed into the persisted TCP chain (setRawStrategyChainDsl).
            val steps = settings.snapshot().effectiveTcpChainSteps()
            assertTrue(steps.any { it.kind == TcpChainStepKind.Fake })
        }

    @Test
    fun `applyStrategy returns Unregistered without touching settings or reloader`() =
        runTest {
            val settings = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val reloader = FakeBlockcheckStrategyReloader()
            val repository = DefaultBlockcheckRecommendationRepository(settings, reloader)
            val before = settings.snapshot()

            val outcome =
                repository.applyStrategy(
                    strategyId = "missing",
                    candidates = candidates(),
                )

            assertEquals(BlockcheckApplyOutcome.Unregistered, outcome)
            assertEquals(0, reloader.reloadCount)
            assertEquals(before, settings.snapshot())
        }

    @Test
    fun `applyStrategy returns ReloadFailed when reload reports an error`() =
        runTest {
            val settings = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val before = settings.snapshot()
            val reloader = FakeBlockcheckStrategyReloader(reloadError = "native reload failed")
            val repository = DefaultBlockcheckRecommendationRepository(settings, reloader)

            val outcome =
                repository.applyStrategy(
                    strategyId = "fake",
                    candidates = candidates(),
                )

            assertEquals(before, settings.snapshot())
            assertEquals(BlockcheckApplyOutcome.ReloadFailed("native reload failed"), outcome)
            assertEquals(1, reloader.reloadCount)
        }

    @Test
    fun `applyStrategy writes class-matched recommended candidate`() =
        runTest {
            val settings = FakeAppSettingsRepository(AppSettings.getDefaultInstance())
            val reloader = FakeBlockcheckStrategyReloader()
            val repository = DefaultBlockcheckRecommendationRepository(settings, reloader)

            val outcome =
                repository.applyStrategy(
                    strategyId = "tlsrec_split",
                    candidates =
                        listOf(
                            StrategyProbeCandidate("fake", "Fake packet", "[tcp]\nfake auto(host)"),
                            StrategyProbeCandidate(
                                "tlsrec_split",
                                "TLS record split",
                                "[tcp]\ntlsrec sniext+1\nsplit host",
                            ),
                        ),
                )

            assertEquals(BlockcheckApplyOutcome.Applied, outcome)
            val steps = settings.snapshot().effectiveTcpChainSteps()
            assertTrue(steps.any { it.kind == TcpChainStepKind.TlsRec })
        }
}

private fun candidates(): List<StrategyProbeCandidate> =
    listOf(
        StrategyProbeCandidate("split", "Split", "[tcp]\nsplit auto(balanced)"),
        StrategyProbeCandidate("fake", "Fake packet", "[tcp]\nfake auto(host)"),
    )
