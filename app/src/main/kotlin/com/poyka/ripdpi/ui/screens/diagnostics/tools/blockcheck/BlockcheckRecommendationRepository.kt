package com.poyka.ripdpi.ui.screens.diagnostics.tools.blockcheck

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.strategy.setRawStrategyChainDsl
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeCandidate
import com.poyka.ripdpi.diagnostics.strategy.toStrategyActivationYaml
import com.poyka.ripdpi.proto.AppSettings
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Outcome of applying a strategy recommendation to the persisted app settings. */
sealed interface BlockcheckApplyOutcome {
    data object Applied : BlockcheckApplyOutcome

    data object Unregistered : BlockcheckApplyOutcome

    data class ReloadFailed(
        val message: String?,
    ) : BlockcheckApplyOutcome
}

/** Persists a chosen strategy candidate and reloads the native config. UI-state free. */
interface BlockcheckRecommendationRepository {
    suspend fun undo(): Boolean

    suspend fun applyStrategy(
        strategyId: String,
        candidates: List<StrategyProbeCandidate>,
    ): BlockcheckApplyOutcome
}

private val activationLock = Mutex()

class DefaultBlockcheckRecommendationRepository
    @Inject
    constructor(
        private val appSettingsRepository: AppSettingsRepository,
        private val reloader: BlockcheckStrategyReloader,
    ) : BlockcheckRecommendationRepository {
        private var rollback: Pair<AppSettings, AppSettings>? = null

        override suspend fun undo(): Boolean =
            activationLock.withLock {
                val (previous, current) = rollback ?: return@withLock false
                withContext(NonCancellable) {
                    if (!restoreStrategy(previous, current)) return@withContext false
                    var restored = false
                    try {
                        restored = reloader.reloadConfig() == null
                        if (restored) rollback = null
                        restored
                    } finally {
                        if (!restored) restoreStrategy(current, previous)
                    }
                }
            }

        override suspend fun applyStrategy(
            strategyId: String,
            candidates: List<StrategyProbeCandidate>,
        ): BlockcheckApplyOutcome {
            val candidate =
                candidates.firstOrNull { it.id == strategyId }
                    ?: return BlockcheckApplyOutcome.Unregistered
            return activationLock.withLock {
                withContext(NonCancellable) { activate(candidate) }
            }
        }

        private suspend fun activate(candidate: StrategyProbeCandidate): BlockcheckApplyOutcome {
            lateinit var before: AppSettings
            lateinit var applied: AppSettings
            appSettingsRepository.update {
                before = build()
                strategyChainYaml = candidate.toStrategyActivationYaml()
                candidate.configDsl?.let(::setRawStrategyChainDsl)
                applied = build()
            }
            var activated = false
            return try {
                val error = reloader.reloadConfig()
                activated = error == null
                if (activated) rollback = before to applied
                if (error == null) BlockcheckApplyOutcome.Applied else BlockcheckApplyOutcome.ReloadFailed(error)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                BlockcheckApplyOutcome.ReloadFailed(null)
            } finally {
                if (!activated) restoreStrategy(before, applied)
            }
        }

        private suspend fun restoreStrategy(
            before: AppSettings,
            applied: AppSettings,
        ): Boolean {
            var restored = false
            appSettingsRepository.update {
                if (strategyChainYaml == applied.strategyChainYaml &&
                    tcpChainStepsList == applied.tcpChainStepsList &&
                    udpChainStepsList == applied.udpChainStepsList
                ) {
                    restored = true
                    strategyChainYaml = before.strategyChainYaml
                    clearTcpChainSteps().addAllTcpChainSteps(before.tcpChainStepsList)
                    clearUdpChainSteps().addAllUdpChainSteps(before.udpChainStepsList)
                }
            }
            return restored
        }
    }

@Module
@InstallIn(ViewModelComponent::class)
abstract class BlockcheckRecommendationModule {
    @Binds
    abstract fun bindRecheck(recheck: ActiveBlockcheckRecheck): BlockcheckRecheck

    @Binds
    abstract fun bindBlockcheckRecommendationRepository(
        repository: DefaultBlockcheckRecommendationRepository,
    ): BlockcheckRecommendationRepository
}

@Module
@InstallIn(ViewModelComponent::class)
object BlockcheckStrategyReloaderModule {
    @Provides
    fun provideBlockcheckStrategyReloader(): BlockcheckStrategyReloader = NativeBlockcheckStrategyReloader()
}
