package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.CompletedProbeUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsUiState
import com.poyka.ripdpi.ui.feature.diagnostics.toSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toneForProbeOutcome
import com.poyka.ripdpi.ui.feature.diagnostics.tools.initialDiagnosticsUiState
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsApproachesUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsEventsUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsLiveUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsOverviewUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsScanUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsSessionsUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsShareUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsPerformanceUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsSessionDetailUiMapper
import com.poyka.ripdpi.ui.screens.diagnostics.state.strategy.toApproachDetailUiModel
import javax.inject.Inject

internal class DiagnosticsUiStateFactory
    @Inject
    constructor(
        private val support: DiagnosticsUiFactorySupport,
        private val sessionDetailUiMapper: DiagnosticsSessionDetailUiMapper,
        private val resolver: DiagnosticsUiInputResolver,
        private val overviewFactory: DiagnosticsOverviewUiStateFactory,
        private val scanFactory: DiagnosticsScanUiStateFactory,
        private val liveFactory: DiagnosticsLiveUiStateFactory,
        private val sessionsFactory: DiagnosticsSessionsUiStateFactory,
        private val approachesFactory: DiagnosticsApproachesUiStateFactory,
        private val eventsFactory: DiagnosticsEventsUiStateFactory,
        private val shareFactory: DiagnosticsShareUiStateFactory,
        private val performanceFactory: DiagnosticsPerformanceUiStateFactory,
    ) {
        fun initialUiState(): DiagnosticsUiState = initialDiagnosticsUiState(support.context)

        fun buildUiState(input: DiagnosticsUiStateInput): DiagnosticsUiState {
            val timer = performanceFactory.startTimer()
            val eventModels =
                timer.measureEventMapping {
                    eventsFactory.mapEvents(input.nativeEvents)
                }
            val sessionRows = sessionsFactory.mapRows(input.sessions)
            val resolvedInput =
                timer.measureResolve {
                    resolver.resolve(input, eventModels)
                }
            val eventsState =
                timer.measureEvents {
                    eventsFactory.build(input, eventModels)
                }

            return DiagnosticsUiState(
                selectedSection = resolvedInput.selectedSection,
                uiPersona = input.settings.uiPersona,
                overview =
                    timer.measureOverview {
                        overviewFactory.build(input, resolvedInput, sessionRows)
                    },
                scan =
                    timer.measureScan {
                        scanFactory.build(input, resolvedInput)
                    },
                live =
                    timer.measureLive {
                        liveFactory.build(input)
                    },
                sessions =
                    timer.measureSessions {
                        sessionsFactory.build(input, sessionRows)
                    },
                approaches =
                    timer.measureApproaches {
                        approachesFactory.build(input)
                    },
                events = eventsState.model,
                share =
                    timer.measureShare {
                        shareFactory.build(input, resolvedInput)
                    },
                selectedSessionDetail = resolvedInput.sessionDetailWithVisibility,
                selectedApproachDetail = input.selectedApproachDetail,
                selectedEvent = eventsState.selectedEvent,
                selectedProbe = input.selectedProbe,
                selectedStrategyProbeCandidate = resolvedInput.selectedStrategyProbeCandidate,
                performance = performanceFactory.build(input, timer),
            )
        }

        fun toSessionRow(
            session: com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession,
        ): DiagnosticsSessionRowUiModel = support.toSessionRowUiModel(session)

        fun toSessionDetailUiModel(
            detail: com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail,
            showSensitiveDetails: Boolean,
        ): DiagnosticsSessionDetailUiModel =
            sessionDetailUiMapper.toSessionDetailUiModel(
                detail = detail,
                showSensitiveDetails = showSensitiveDetails,
            )

        fun toApproachDetailUiModel(detail: BypassApproachDetail): DiagnosticsApproachDetailUiModel =
            support.toApproachDetailUiModel(detail)

        fun toCompletedProbeUiModel(
            phase: String,
            target: String,
            outcome: String,
            pathMode: ScanPathMode,
            scanKind: ScanKind,
        ): CompletedProbeUiModel =
            CompletedProbeUiModel(
                target = target,
                outcome = outcome,
                tone =
                    when (scanKind) {
                        ScanKind.STRATEGY_PROBE -> {
                            strategyProgressTone(outcome)
                        }

                        ScanKind.CONNECTIVITY -> {
                            phaseToConnectivityProbeType(phase)
                                ?.let { probeType -> support.core.toneForProbeOutcome(probeType, pathMode, outcome) }
                                ?: DiagnosticsTone.Neutral
                        }
                    },
            )
    }

private fun phaseToConnectivityProbeType(phase: String): String? =
    when (phase) {
        "pmtu" -> {
            "pmtu"
        }

        "tls_hop_comparison" -> {
            "tls_hop_comparison"
        }

        "quic_version_matrix" -> {
            "quic_version_matrix"
        }

        "http3" -> {
            "http3"
        }

        "ip_family" -> {
            "ip_family"
        }

        "environment" -> {
            "network_environment"
        }

        "dns" -> {
            "dns_integrity"
        }

        "reachability" -> {
            "domain_reachability"
        }

        "quic" -> {
            "quic_reachability"
        }

        "tcp" -> {
            "tcp_fat_header"
        }

        "service" -> {
            "service_reachability"
        }

        "circumvention" -> {
            "circumvention_reachability"
        }

        "telegram" -> {
            "telegram_availability"
        }

        "throughput" -> {
            "throughput_window"
        }

        else -> {
            null
        }
    }

private fun strategyProgressTone(outcome: String): DiagnosticsTone =
    when {
        outcome.equals("success", ignoreCase = true) -> {
            DiagnosticsTone.Positive
        }

        outcome.equals("partial", ignoreCase = true) -> {
            DiagnosticsTone.Warning
        }

        outcome.equals("skipped", ignoreCase = true) ||
            outcome.equals("not_applicable", ignoreCase = true) -> {
            DiagnosticsTone.Neutral
        }

        else -> {
            DiagnosticsTone.Negative
        }
    }
