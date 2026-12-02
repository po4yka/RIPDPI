package com.poyka.ripdpi.ui.screens.diagnostics.state.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.diagnostics.dpi.DpiAssetLoader
import com.poyka.ripdpi.diagnostics.dpi.reach.MeekReachabilityProbe
import com.poyka.ripdpi.diagnostics.dpi.reach.Obfs4ReachabilityProbe
import com.poyka.ripdpi.diagnostics.dpi.reach.PluggableTransportReachabilityProbe
import com.poyka.ripdpi.diagnostics.dpi.reach.PluggableTransportResult
import com.poyka.ripdpi.diagnostics.dpi.reach.loadMeekFrontUrls
import com.poyka.ripdpi.diagnostics.dpi.reach.loadObfs4BridgeEndpoints
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.userMessage
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsPluggableTransportState
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsPluggableTransportToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.toUiModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DiagnosticsPluggableTransportController(
    private val scope: CoroutineScope,
    private val appSettingsRepository: AppSettingsRepository,
    assetLoader: DpiAssetLoader,
    private val stringResolver: StringResolver,
    private val runProbe: suspend () -> PluggableTransportResult = { loadPluggableTransportProbe(assetLoader).run() },
) {
    private val _tool =
        MutableStateFlow(
            DiagnosticsPluggableTransportToolUiModel(
                summary = stringResolver.getString(R.string.diagnostics_pt_idle),
                summaryResId = R.string.diagnostics_pt_idle,
            ),
        )
    val tool: StateFlow<DiagnosticsPluggableTransportToolUiModel> = _tool.asStateFlow()
    private var probeJob: Job? = null

    init {
        scope.launch {
            appSettingsRepository.settings.collect { settings ->
                // Privacy mode switched on mid-probe stops the probe, so its result cannot clear the flag.
                if (settings.detectionCheckPrivacyModeEnabled) probeJob?.cancel()
                val current = _tool.value
                _tool.value =
                    current.copy(
                        privacyModeEnabled = settings.detectionCheckPrivacyModeEnabled,
                        state =
                            when {
                                settings.detectionCheckPrivacyModeEnabled -> {
                                    DiagnosticsPluggableTransportState.Disabled
                                }

                                current.state == DiagnosticsPluggableTransportState.Disabled -> {
                                    DiagnosticsPluggableTransportState.Idle
                                }

                                else -> {
                                    current.state
                                }
                            },
                        summary =
                            if (settings.detectionCheckPrivacyModeEnabled) {
                                stringResolver.getString(R.string.diagnostics_pt_privacy_disabled)
                            } else if (current.state == DiagnosticsPluggableTransportState.Disabled) {
                                stringResolver.getString(R.string.diagnostics_pt_idle)
                            } else {
                                current.summary
                            },
                        summaryResId =
                            when {
                                settings.detectionCheckPrivacyModeEnabled -> {
                                    R.string.diagnostics_pt_privacy_disabled
                                }

                                current.state == DiagnosticsPluggableTransportState.Disabled -> {
                                    R.string.diagnostics_pt_idle
                                }

                                else -> {
                                    current.summaryResId
                                }
                            },
                    )
                if (settings.detectionCheckPrivacyModeEnabled) probeJob?.join()
            }
        }
    }

    fun run() {
        val current = _tool.value
        if (current.state == DiagnosticsPluggableTransportState.Running || probeJob?.isCompleted == false) {
            return
        }
        if (current.privacyModeEnabled) {
            _tool.value =
                current.copy(
                    state = DiagnosticsPluggableTransportState.Disabled,
                    summary = stringResolver.getString(R.string.diagnostics_pt_privacy_disabled),
                    summaryResId = R.string.diagnostics_pt_privacy_disabled,
                    errorMessage = null,
                )
            return
        }
        _tool.value =
            DiagnosticsPluggableTransportToolUiModel(
                state = DiagnosticsPluggableTransportState.Running,
                summary = stringResolver.getString(R.string.diagnostics_pt_running),
                summaryResId = R.string.diagnostics_pt_running,
                privacyModeEnabled = false,
            )
        probeJob =
            scope.launch {
                if (appSettingsRepository.snapshot().detectionCheckPrivacyModeEnabled) {
                    _tool.value =
                        _tool.value.copy(
                            state = DiagnosticsPluggableTransportState.Disabled,
                            summary = stringResolver.getString(R.string.diagnostics_pt_privacy_disabled),
                            summaryResId = R.string.diagnostics_pt_privacy_disabled,
                            privacyModeEnabled = true,
                        )
                    return@launch
                }
                runProbeAndPublish()
            }
    }

    private suspend fun runProbeAndPublish() {
        val outcome = runCatching { runProbe() }
        // A probe that returns without suspending after privacy mode cancelled it must not publish.
        currentCoroutineContext().ensureActive()
        outcome
            .onSuccess { result ->
                _tool.value = result.toUiModel(privacyModeEnabled = false, stringResolver = stringResolver)
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _tool.value =
                    DiagnosticsPluggableTransportToolUiModel(
                        state = DiagnosticsPluggableTransportState.Failed,
                        summary = stringResolver.getString(R.string.diagnostics_pt_failed),
                        summaryResId = R.string.diagnostics_pt_failed,
                        errorMessage = stringResolver.userMessage(error),
                    )
            }
    }
}

private suspend fun loadPluggableTransportProbe(assetLoader: DpiAssetLoader): PluggableTransportReachabilityProbe =
    withContext(Dispatchers.IO) {
        PluggableTransportReachabilityProbe(
            obfs4Probe = Obfs4ReachabilityProbe(bridges = assetLoader.loadObfs4BridgeEndpoints()),
            meekProbe = MeekReachabilityProbe(fronts = assetLoader.loadMeekFrontUrls()),
        )
    }
