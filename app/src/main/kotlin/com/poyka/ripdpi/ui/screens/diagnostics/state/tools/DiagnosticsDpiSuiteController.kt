package com.poyka.ripdpi.ui.screens.diagnostics.state.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.diagnostics.dpi.DpiAssetLoader
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsAvailabilitySurvey
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityChecker
import com.poyka.ripdpi.diagnostics.dpi.ech.EchTlsHandshake
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityScanner
import com.poyka.ripdpi.diagnostics.dpi.reach.TlsKeylogRunFinalizer
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiProbeKind
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteConfig
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteEvent
import com.poyka.ripdpi.diagnostics.dpi.suite.DpiSuiteTargets
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16FatHeaderProbe
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.label
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteProbeRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.toDpiSuiteProbeRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.initialDiagnosticsDpiSuiteUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.withFailure
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsFiles
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val DpiSuiteMinConcurrency = 1
private const val DpiSuiteMaxConcurrency = 250

internal class DiagnosticsDpiSuiteController(
    private val scope: CoroutineScope,
    private val appSettingsRepository: AppSettingsRepository,
    dnsIntegrityChecker: DnsIntegrityChecker,
    dnsAvailabilitySurvey: DnsAvailabilitySurvey,
    domainReachabilityScanner: DomainReachabilityScanner,
    tcp16FatHeaderProbe: Tcp16FatHeaderProbe,
    assetLoader: DpiAssetLoader,
    diagnosticsFiles: DiagnosticsFiles,
    tlsKeylogRunFinalizer: TlsKeylogRunFinalizer,
    echTlsHandshake: EchTlsHandshake,
    private val stringResolver: StringResolver,
) {
    private val _tool = MutableStateFlow(initialDiagnosticsDpiSuiteUiModel(stringResolver))
    val tool: StateFlow<DiagnosticsDpiSuiteToolUiModel> = _tool.asStateFlow()

    private var suiteJob: Job? = null
    private val runnerFactory =
        DiagnosticsDpiSuiteRunnerFactory(
            dnsIntegrityChecker,
            dnsAvailabilitySurvey,
            domainReachabilityScanner,
            tcp16FatHeaderProbe,
            assetLoader,
            echTlsHandshake,
        )
    private val tlsRunFinalizer = DiagnosticsDpiSuiteTlsRunFinalizer(diagnosticsFiles, tlsKeylogRunFinalizer)

    init {
        scope.launch {
            appSettingsRepository.settings.collect { settings ->
                _tool.value =
                    _tool.value.copy(
                        concurrency =
                            settings.dpiSuiteConcurrency.coerceIn(
                                DpiSuiteMinConcurrency,
                                DpiSuiteMaxConcurrency,
                            ),
                    )
            }
        }
    }

    fun setProbeEnabled(
        kind: DpiProbeKind,
        enabled: Boolean,
    ) {
        if (_tool.value.state == DiagnosticsDpiSuiteState.Running) {
            return
        }
        val selected =
            if (enabled) {
                _tool.value.selectedKinds + kind
            } else {
                _tool.value.selectedKinds - kind
            }
        _tool.value = _tool.value.copy(selectedKinds = selected.toPersistentSet())
    }

    fun setCustomDomains(value: String) {
        if (_tool.value.state != DiagnosticsDpiSuiteState.Running) {
            _tool.value = _tool.value.copy(customDomainsInput = value)
        }
    }

    fun adjustConcurrency(delta: Int) {
        val next = (_tool.value.concurrency + delta).coerceIn(DpiSuiteMinConcurrency, DpiSuiteMaxConcurrency)
        scope.launch {
            appSettingsRepository.update {
                dpiSuiteConcurrency = next
            }
        }
        _tool.value = _tool.value.copy(concurrency = next)
    }

    fun run() {
        val current = _tool.value
        if (current.state == DiagnosticsDpiSuiteState.Running || current.selectedKinds.isEmpty()) {
            return
        }
        val customTargets = parseCustomTargets(current.customDomainsInput)
        if (customTargets != null && !customTargets.hasTargetsFor(current.selectedKinds)) {
            // An explicit custom run with no valid host must not silently probe the bundled list.
            _tool.value =
                current.copy(errorMessage = stringResolver.getString(R.string.diagnostics_dpi_suite_no_valid_targets))
            return
        }
        suiteJob?.cancel()
        _tool.value =
            current.copy(
                state = DiagnosticsDpiSuiteState.Running,
                summary =
                    stringResolver.getString(
                        R.string.diagnostics_dpi_suite_running_format,
                        current.selectedKinds.size,
                    ),
                aggregateVerdict = null,
                metrics = emptyList<DiagnosticsMetricUiModel>().toPersistentList(),
                rows = emptyList<DiagnosticsDpiSuiteProbeRowUiModel>().toPersistentList(),
                errorMessage = null,
            )
        suiteJob =
            scope.launch {
                val rows = mutableListOf<DiagnosticsDpiSuiteProbeRowUiModel>()
                runCatching {
                    val settings = appSettingsRepository.snapshot()
                    val config =
                        DpiSuiteConfig(
                            selection = current.selectedKinds.toSet(),
                            customTargets = customTargets,
                            concurrency = current.concurrency,
                            randomHostname = settings.detectionDiagnosticRandomHostnamesEnabled,
                        )
                    try {
                        runnerFactory.build().run(config).collect { event ->
                            handleEvent(event, rows)
                        }
                    } finally {
                        tlsRunFinalizer.finish(settings)
                    }
                }.onFailure { error ->
                    _tool.value = _tool.value.withFailure(error, stringResolver)
                }
            }
    }

    fun cancel() {
        suiteJob?.cancel()
    }

    private fun handleEvent(
        event: DpiSuiteEvent,
        rows: MutableList<DiagnosticsDpiSuiteProbeRowUiModel>,
    ) {
        when (event) {
            is DpiSuiteEvent.ProbeStarted -> {
                rows.upsert(event.kind.startedRow(stringResolver))
                _tool.value = _tool.value.copy(rows = rows.toPersistentList())
            }

            is DpiSuiteEvent.ProbeProgress -> {
                rows.upsert(event.progressRow(stringResolver))
                _tool.value = _tool.value.copy(rows = rows.toPersistentList())
            }

            is DpiSuiteEvent.ProbeCompleted -> {
                rows.upsert(event.result.toDpiSuiteProbeRowUiModel(stringResolver))
                _tool.value = _tool.value.copy(rows = rows.toPersistentList())
            }

            is DpiSuiteEvent.SuiteCompleted -> {
                val verdict =
                    event.aggregate.verdict.label(stringResolver)
                val probeCount =
                    event.aggregate.results.size
                        .toString()
                _tool.value =
                    _tool.value.copy(
                        state = DiagnosticsDpiSuiteState.Complete,
                        summary = event.aggregate.verdict.summary(stringResolver),
                        aggregateVerdict = event.aggregate.verdict,
                        metrics =
                            listOf(
                                DiagnosticsMetricUiModel(
                                    stringResolver.getString(R.string.diagnostics_cidr_whitelist_metric_verdict),
                                    verdict,
                                ),
                                DiagnosticsMetricUiModel(
                                    stringResolver.getString(R.string.diagnostics_metric_probes),
                                    probeCount,
                                ),
                            ).toPersistentList(),
                        rows = rows.toPersistentList(),
                    )
            }
        }
    }
}

internal fun DpiSuiteTargets.hasTargetsFor(selection: Set<DpiProbeKind>): Boolean {
    val dependent = selection - DpiProbeKind.DNS_AVAILABILITY - DpiProbeKind.TELEGRAM
    return dependent.isEmpty() ||
        (DpiProbeKind.QUIC_H3 in dependent && quic.isNotEmpty()) ||
        (dependent.any { it != DpiProbeKind.QUIC_H3 } && domains.isNotEmpty())
}
