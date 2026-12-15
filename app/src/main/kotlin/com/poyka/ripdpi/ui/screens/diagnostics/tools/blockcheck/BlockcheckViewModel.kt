package com.poyka.ripdpi.ui.screens.diagnostics.tools.blockcheck

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.R
import com.poyka.ripdpi.core.detection.verdict.BlockLayerDiagnosis
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityScanner
import com.poyka.ripdpi.diagnostics.strategy.RankedStrategyProbeResult
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeCandidate
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeFailureKind
import com.poyka.ripdpi.diagnostics.strategy.StrategyProbeResult
import com.poyka.ripdpi.platform.userMessageRes
import com.poyka.ripdpi.service.session.config.NativeStrategyConfigRuntime
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ViewModelComponent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.min

private val DefaultBlockcheckDomains =
    persistentListOf(
        "www.youtube.com",
        "www.facebook.com",
        "t.me",
        "twitter.com",
        "www.instagram.com",
    )

enum class BlockcheckRunState {
    Idle,
    Running,
    Complete,
    Error,
}

data class BlockcheckSiteDiagnosis(
    val domain: String,
    val diagnosis: BlockLayerDiagnosis,
    val probeVerdict: String? = null,
)

data class BlockcheckUiState(
    val runState: BlockcheckRunState = BlockcheckRunState.Idle,
    val domains: ImmutableList<String> = DefaultBlockcheckDomains,
    val domainsText: String = domains.joinToString("\n"),
    val results: ImmutableList<StrategyProbeResult> = persistentListOf(),
    val rankedStrategies: ImmutableList<RankedStrategyProbeResult> = persistentListOf(),
    val diagnoses: ImmutableList<BlockcheckSiteDiagnosis> = persistentListOf(),
    val recommendedStrategyId: String? = null,
    val recommendedStrategyLabel: String? = null,
    val totalExpectedResults: Int = 0,
    val cancelled: Boolean = false,
    val applying: Boolean = false,
    val canUndo: Boolean = false,
    val verified: Boolean? = null,
    val noStrategiesRegistered: Boolean = false,
    val message: String? = null,
    @StringRes val messageRes: Int? = null,
) {
    val isRunning: Boolean = runState == BlockcheckRunState.Running
    val dnsTamperDetected: Boolean =
        results.any {
            it.dnsTampered ||
                it.failureKind == StrategyProbeFailureKind.DnsTampered
        }
    val applicableStrategies: ImmutableList<RankedStrategyProbeResult>
        get() =
            if (runState == BlockcheckRunState.Complete && !cancelled && !applying) {
                targetCoverage().confirmed.toImmutableList()
            } else {
                persistentListOf()
            }
    val bestStrategy: RankedStrategyProbeResult? get() = applicableStrategies.firstOrNull()
    val primaryDiagnosis: BlockcheckSiteDiagnosis? = diagnoses.firstOrNull()
    val progress: Float =
        if (totalExpectedResults <= 0) {
            0f
        } else {
            (results.size.toFloat() / totalExpectedResults.toFloat()).coerceIn(0f, 1f)
        }
}

@HiltViewModel
class BlockcheckViewModel
    @Inject
    constructor(
        private val orchestrator: BlockcheckProbeOrchestrator,
        private val recheck: BlockcheckRecheck,
        private val recommendationRepository: BlockcheckRecommendationRepository,
    ) : ViewModel() {
        private val mutableUiState = MutableStateFlow(BlockcheckUiState())
        val uiState: StateFlow<BlockcheckUiState> = mutableUiState.asStateFlow()

        private var measuredNetwork: String? = null
        private var probeJob: Job? = null
        private var lastCandidates: List<StrategyProbeCandidate> = emptyList()

        fun updateDomainsText(value: String) {
            mutableUiState.update { it.copy(domainsText = value) }
        }

        fun startProbe() {
            if (uiState.value.applying) return
            val input = uiState.value.domainsText
            val domains =
                input
                    .lines()
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .distinct()
                    .ifEmpty { DefaultBlockcheckDomains }
                    .toImmutableList()
            probeJob?.cancel()
            mutableUiState.value =
                BlockcheckUiState(runState = BlockcheckRunState.Running, domains = domains, domainsText = input)
            probeJob =
                viewModelScope.launch {
                    val candidateResult =
                        runCatching {
                            measuredNetwork = recheck.network()
                            orchestrator.listCandidates()
                        }
                    candidateResult
                        .onFailure { error ->
                            if (error is CancellationException) throw error
                            mutableUiState.update {
                                it.copy(
                                    runState = BlockcheckRunState.Error,
                                    message = null,
                                    messageRes = error.loggedUserMessageRes(),
                                )
                            }
                        }.onSuccess { candidates ->
                            lastCandidates = candidates
                            if (candidates.isEmpty()) {
                                mutableUiState.update { state ->
                                    state.copy(
                                        runState = BlockcheckRunState.Complete,
                                        noStrategiesRegistered = true,
                                    )
                                }
                                return@launch
                            }
                            orchestrator
                                .run(domains, candidates)
                                .catch { error ->
                                    if (error is CancellationException) {
                                        throw error
                                    }
                                    mutableUiState.update { state ->
                                        state.copy(
                                            runState = BlockcheckRunState.Error,
                                            message = null,
                                            messageRes = error.loggedUserMessageRes(),
                                        )
                                    }
                                }.collect { snapshot ->
                                    // Keep domains the user edits while the run is in flight.
                                    mutableUiState.update { state -> snapshot.copy(domainsText = state.domainsText) }
                                }
                        }
                }
        }

        fun cancelProbe() {
            probeJob?.cancel()
            mutableUiState.update { state ->
                state.copy(
                    runState = if (state.results.isEmpty()) BlockcheckRunState.Idle else BlockcheckRunState.Complete,
                    cancelled = true,
                    messageRes = R.string.blockcheck_message_probe_cancelled,
                )
            }
        }

        fun applyBestStrategy() {
            val best = uiState.value.bestStrategy ?: return
            applyStrategy(best.strategyId)
        }

        fun applyRecommendedStrategy() {
            val strategyId = uiState.value.recommendedStrategyId ?: return
            applyStrategy(strategyId)
        }

        private fun applyStrategy(strategyId: String) {
            if (uiState.value.applicableStrategies.none { it.strategyId == strategyId }) return
            val domains = uiState.value.domains
            performChange {
                val network = measuredNetwork
                if (network == null || recheck.network() != network) {
                    mutableUiState.update {
                        it.copy(messageRes = R.string.status_diagnostics_network_scope_unavailable_body)
                    }
                    return@performChange
                }
                when (val outcome = recommendationRepository.applyStrategy(strategyId, lastCandidates)) {
                    BlockcheckApplyOutcome.Unregistered -> {
                        mutableUiState.update {
                            it.copy(messageRes = R.string.blockcheck_message_strategy_unregistered)
                        }
                    }

                    BlockcheckApplyOutcome.Applied -> {
                        mutableUiState.update {
                            it
                                .copy(
                                    message = null,
                                    messageRes = R.string.blockcheck_message_strategy_applied,
                                    canUndo = true,
                                    verified = null,
                                )
                        }
                        val verified = recheck.verify(domains, network)
                        mutableUiState.update { it.copy(verified = verified) }
                    }

                    is BlockcheckApplyOutcome.ReloadFailed -> {
                        mutableUiState.update {
                            it.copy(
                                message = outcome.message,
                                messageRes = R.string.diagnostics_ip_failed.takeIf { outcome.message == null },
                                runState = BlockcheckRunState.Error,
                            )
                        }
                    }
                }
            }
        }

        fun undo() {
            if (!uiState.value.canUndo) return
            performChange {
                check(recommendationRepository.undo())
                mutableUiState.update {
                    it.copy(canUndo = false, verified = null, messageRes = R.string.blockcheck_restored)
                }
            }
        }

        private fun performChange(block: suspend () -> Unit) {
            if (uiState.value.applying) return
            mutableUiState.update { it.copy(applying = true) }
            viewModelScope.launch {
                try {
                    runCatching { block() }.onFailure { error ->
                        if (error !is Exception || error is CancellationException) throw error
                        val message = error.loggedUserMessageRes()
                        mutableUiState.update { it.copy(messageRes = message, verified = false) }
                    }
                } finally {
                    mutableUiState.update { it.copy(applying = false) }
                }
            }
        }

        fun exportReport(): String = encodeBlockcheckReport(uiState.value)
    }

interface BlockcheckDiagnosisRunner {
    suspend fun diagnose(domains: List<String>): List<BlockcheckSiteDiagnosis>
}

class DefaultBlockcheckDiagnosisRunner
    @Inject
    constructor(
        private val scanner: DomainReachabilityScanner,
    ) : BlockcheckDiagnosisRunner {
        override suspend fun diagnose(domains: List<String>): List<BlockcheckSiteDiagnosis> =
            scanner
                .withMaxConcurrent(min(domains.size.coerceAtLeast(1), BlockcheckDiagnosisMaxDomains))
                .scan(domains, stubIps = emptySet())
                .mapNotNull(::diagnoseReachability)
    }

@Module
@InstallIn(ViewModelComponent::class)
abstract class BlockcheckDiagnosisModule {
    @Binds
    abstract fun bindBlockcheckDiagnosisRunner(runner: DefaultBlockcheckDiagnosisRunner): BlockcheckDiagnosisRunner
}

interface BlockcheckStrategyReloader {
    fun reloadConfig(): String?
}

class NativeBlockcheckStrategyReloader : BlockcheckStrategyReloader {
    private val runtime = NativeStrategyConfigRuntime()

    override fun reloadConfig(): String? = runtime.reloadConfig()
}

@StringRes
private fun Throwable.loggedUserMessageRes(): Int {
    Logger.w(this, tag = LogTags.UI) { "Blockcheck failed" }
    return userMessageRes()
}
