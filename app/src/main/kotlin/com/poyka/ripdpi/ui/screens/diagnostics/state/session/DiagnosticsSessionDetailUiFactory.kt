package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsCapabilityEvidence
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.completionKindLabel
import com.poyka.ripdpi.ui.feature.diagnostics.displayLabel
import com.poyka.ripdpi.ui.feature.diagnostics.displayTriggerClassification
import com.poyka.ripdpi.ui.feature.diagnostics.formatTimestamp
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCapabilityEvidenceUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsFieldUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeGroupUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.parsePathMode
import com.poyka.ripdpi.ui.feature.diagnostics.pathModeDescription
import com.poyka.ripdpi.ui.feature.diagnostics.shortFingerprintHash
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.terminationReasonLabel
import com.poyka.ripdpi.ui.feature.diagnostics.toEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.tools.displayLabel
import com.poyka.ripdpi.ui.screens.diagnostics.state.context.toContextUiGroups
import com.poyka.ripdpi.ui.screens.diagnostics.state.context.toNetworkSnapshotUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.strategy.toStrategyProbeReportUiModel
import kotlinx.collections.immutable.toImmutableList
import javax.inject.Inject

internal interface DiagnosticsSessionDetailUiMapper {
    @Suppress("LongMethod")
    fun toSessionDetailUiModel(
        detail: DiagnosticSessionDetail,
        showSensitiveDetails: Boolean,
    ): DiagnosticsSessionDetailUiModel
}

internal class DiagnosticsSessionDetailUiFactory
    @Inject
    constructor(
        private val support: DiagnosticsUiFactorySupport,
    ) : DiagnosticsSessionDetailUiMapper {
        @Suppress("LongMethod")
        override fun toSessionDetailUiModel(
            detail: DiagnosticSessionDetail,
            showSensitiveDetails: Boolean,
        ): DiagnosticsSessionDetailUiModel {
            val report = detail.session.report
            val finalizedResults = finalizedMatrixResults(detail.results, report)
            val probeGroups =
                finalizedResults
                    .mapIndexed { index, result ->
                        support.toProbeResultUiModel(
                            index = index,
                            pathMode = support.parsePathMode(detail.session.pathMode),
                            result = result,
                            reportResults = finalizedResults,
                            networkScopeUnverified =
                                report?.diagnoses?.any { it.code == "network_scope_unverified" } == true,
                        )
                    }.groupBy { it.probeType }
                    .map { (title, items) ->
                        DiagnosticsProbeGroupUiModel(
                            title =
                                if (title == "pmtu") {
                                    support.context.getString(R.string.diagnostics_pmtu_title)
                                } else if (items.any { it.tlsMatrix != null }) {
                                    support.context.getString(R.string.diagnostics_tls_matrix_title)
                                } else if (title == "tls_hop_comparison") {
                                    support.context.getString(R.string.diagnostics_tls_hop_title)
                                } else if (title == "http3") {
                                    support.context.getString(R.string.diagnostics_http3_title)
                                } else if (title ==
                                    "ip_family"
                                ) {
                                    support.context.getString(R.string.diagnostics_ip_title)
                                } else {
                                    title
                                },
                            items = items.toImmutableList(),
                        )
                    }
            val diagnoses = report?.diagnoses?.map(support::toDiagnosisUiModel).orEmpty()
            val reportMetadata =
                buildList {
                    add(
                        DiagnosticsFieldUiModel(
                            support.context.getString(R.string.diagnostics_scope_title),
                            support.core.pathModeDescription(detail.session.pathMode),
                        ),
                    )
                    addMeasurements(detail, finalizedResults, showSensitiveDetails)
                    report?.let {
                        add(
                            DiagnosticsFieldUiModel(
                                support.context.getString(R.string.diagnostics_scan_metadata_completion),
                                support.core.completionKindLabel(it.completionKind),
                            ),
                        )
                        it.terminationReason?.let { reason ->
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_scan_metadata_termination_reason),
                                    support.core.terminationReasonLabel(reason),
                                ),
                            )
                        }
                    }
                    if (detail.session.launchOrigin !=
                        com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin.UNKNOWN
                    ) {
                        add(
                            DiagnosticsFieldUiModel(
                                support
                                    .context
                                    .getString(R.string.diagnostics_scan_metadata_launch_source),
                                detail.session.launchOrigin.displayLabel(support.context),
                            ),
                        )
                    }
                    detail.session.launchTrigger?.let { trigger ->
                        add(
                            DiagnosticsFieldUiModel(
                                support.context.getString(R.string.diagnostics_scan_metadata_trigger),
                                trigger.type.displayLabel(support.context),
                            ),
                        )
                        trigger.classification?.let { classification ->
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_scan_metadata_handover_class),
                                    classification.displayTriggerClassification(support.context),
                                ),
                            )
                        }
                        trigger.occurredAt?.let { occurredAt ->
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_scan_metadata_triggered_at),
                                    support.formatTimestamp(occurredAt),
                                ),
                            )
                        }
                        trigger.previousFingerprintHash.shortFingerprintHash()?.let { fingerprint ->
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_scan_metadata_previous_fingerprint),
                                    fingerprint,
                                ),
                            )
                        }
                        trigger.currentFingerprintHash.shortFingerprintHash()?.let { fingerprint ->
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_scan_metadata_current_fingerprint),
                                    fingerprint,
                                ),
                            )
                        }
                    }
                    report?.classifierVersion?.let {
                        add(
                            DiagnosticsFieldUiModel(
                                support.context.getString(R.string.diagnostics_field_classifier),
                                it,
                            ),
                        )
                    }
                    report
                        ?.packVersions
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { versions ->
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_field_packs),
                                    versions.entries.joinToString(" · ") { (packId, version) -> "$packId@$version" },
                                ),
                            )
                        }
                }
            return DiagnosticsSessionDetailUiModel(
                session = support.toSessionRowUiModel(detail.session),
                diagnoses = diagnoses.toImmutableList(),
                reportMetadata = reportMetadata.toImmutableList(),
                capabilityEvidence =
                    detail.capabilityEvidence
                        .map { evidence ->
                            evidence.toUiModel()
                        }.toImmutableList(),
                probeGroups = probeGroups.toImmutableList(),
                snapshots =
                    detail.snapshots
                        .mapNotNull { snapshot ->
                            support.toNetworkSnapshotUiModel(
                                snapshot,
                                showSensitiveDetails,
                            )
                        }.toImmutableList(),
                events = detail.events.map(support::toEventUiModel).toImmutableList(),
                contextGroups =
                    detail.context
                        ?.context
                        ?.let { context -> support.toContextUiGroups(context, showSensitiveDetails) }
                        .orEmpty()
                        .toImmutableList(),
                strategyProbeReport =
                    report?.strategyProbeReport?.let { strategyReport ->
                        support.toStrategyProbeReportUiModel(
                            report = strategyReport,
                            reportResults = report.results,
                            serviceMode = detail.session.serviceMode,
                        )
                    },
                hasSensitiveDetails = true,
                sensitiveDetailsVisible = showSensitiveDetails,
            )
        }

        private fun MutableList<DiagnosticsFieldUiModel>.addMeasurements(
            detail: DiagnosticSessionDetail,
            finalizedResults: List<ProbeResult>,
            showSensitiveDetails: Boolean,
        ) {
            add(
                DiagnosticsFieldUiModel(
                    support.context.getString(R.string.diagnostics_measurement_quality),
                    support.context.getString(detail.measurementQuality()),
                ),
            )
            detail.checkScore()?.let { score ->
                add(
                    DiagnosticsFieldUiModel(
                        support.context.getString(R.string.diagnostics_checks_passed),
                        score,
                    ),
                )
            }
            finalizedResults.groupBy { it.probeType to it.target }.forEach { (key, attempts) ->
                attempts.latencyDistribution(support.context)?.let { distribution ->
                    val label = if (showSensitiveDetails) "${key.first} · ${key.second}" else key.first
                    add(DiagnosticsFieldUiModel(label, distribution))
                }
            }
        }

        private fun DiagnosticsCapabilityEvidence.toUiModel(): DiagnosticsCapabilityEvidenceUiModel =
            DiagnosticsCapabilityEvidenceUiModel(
                authority = authority,
                summary = summary,
                fields =
                    buildList {
                        addAll(details.map { DiagnosticsFieldUiModel(it.label, it.value) })
                        if (source.isNotBlank()) {
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_field_source),
                                    source,
                                ),
                            )
                        }
                        if (updatedAt > 0L) {
                            add(
                                DiagnosticsFieldUiModel(
                                    support.context.getString(R.string.diagnostics_field_recorded),
                                    support.formatTimestamp(updatedAt),
                                ),
                            )
                        }
                    }.toImmutableList(),
            )
    }
