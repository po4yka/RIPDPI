@file:Suppress("TooManyFunctions")

package com.poyka.ripdpi.ui.feature.diagnostics

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsRememberedPolicy
import com.poyka.ripdpi.diagnostics.domain.resolveLegalSafetyPolicy
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.StrategyProbeProgressLane
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchTrigger
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanTriggerType
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachVerificationState
import com.poyka.ripdpi.diagnostics.strategy.CurrentStrategyCandidateVerdict
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.connection.localizedBundledName
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.diagnostics.home.homeProgressText
import com.poyka.ripdpi.ui.feature.diagnostics.model.CompletedProbeUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsAutomaticProbeCalloutUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsExecutionPolicyUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProgressUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRememberedNetworkUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeLiveProgressUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeProgressLaneUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.model.DnsBaselineStatus
import com.poyka.ripdpi.ui.feature.diagnostics.model.DpiFailureClass
import com.poyka.ripdpi.ui.feature.diagnostics.model.PhaseState
import com.poyka.ripdpi.ui.feature.diagnostics.model.PhaseStepUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.ScanNetworkContextUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.StrategyCandidateTimelineEntryUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.toTransferUiModel
import kotlinx.collections.immutable.toImmutableList
import java.util.Locale
import com.poyka.ripdpi.data.network.displayLabel as displayNetworkLabel
import com.poyka.ripdpi.diagnostics.model.strategy.displayLabel as displayStrategyLabel

private const val FingerprintHashShortLength = 12
private const val FingerprintHashPrefixLength = 6
private const val FingerprintHashSuffixLength = 4
private const val SuccessRateHighThreshold = 0.75f

internal fun DiagnosticsUiFactorySupport.toProfileOptionUiModel(
    profile: DiagnosticProfile,
): DiagnosticsProfileOptionUiModel {
    val request = profile.request
    val policyDecision = request?.resolveLegalSafetyPolicy()
    return DiagnosticsProfileOptionUiModel(
        id = profile.id,
        name = profile.localizedBundledName(context),
        source = profile.source,
        kind = request?.kind ?: ScanKind.CONNECTIVITY,
        strategyProbeSuiteId = request?.strategyProbeSuiteId,
        family = request?.family ?: com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily.GENERAL,
        regionTag = request?.regionTag,
        executionPolicy =
            DiagnosticsExecutionPolicyUiModel(
                manualOnly = request?.executionPolicy?.manualOnly == true,
                allowBackground = request?.executionPolicy?.allowBackground == true,
                requiresRawPath = request?.executionPolicy?.requiresRawPath == true,
                probePersistencePolicy =
                    request?.executionPolicy?.probePersistencePolicy
                        ?: com.poyka.ripdpi.diagnostics.model.ProbePersistencePolicy.MANUAL_ONLY,
            ),
        manualOnly = request?.executionPolicy?.manualOnly == true,
        packRefs = request?.packRefs.orEmpty().toImmutableList(),
        policyAccess =
            policyDecision?.access ?: com.poyka.ripdpi.diagnostics.domain.DiagnosticsJurisdictionProfileAccess.ALLOWED,
        requiresExplicitConsent = policyDecision?.requiresExplicitConsent == true,
    )
}

internal fun DiagnosticsUiFactorySupport.toSessionRowUiModel(
    session: com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession,
): DiagnosticsSessionRowUiModel {
    val base = core.toSessionRowUiModel(session)
    val summary = core.displaySessionSummary(context, session)
    return base.copy(
        title = summary,
        summary = summary,
    )
}

internal fun DiagnosticsUiFactorySupport.toProbeResultUiModel(
    index: Int,
    pathMode: com.poyka.ripdpi.diagnostics.model.ScanPathMode,
    result: com.poyka.ripdpi.diagnostics.model.ProbeResult,
    reportResults: List<com.poyka.ripdpi.diagnostics.model.ProbeResult> = emptyList(),
    networkScopeUnverified: Boolean = false,
): DiagnosticsProbeResultUiModel =
    core.toProbeResultUiModel(index, pathMode, result, reportResults, networkScopeUnverified)

internal fun DiagnosticsUiFactorySupport.toRememberedNetworkUiModel(
    policy: DiagnosticsRememberedPolicy,
    activeConnectionPolicy: DiagnosticActiveConnectionPolicy?,
): DiagnosticsRememberedNetworkUiModel {
    val summary = policy.summary
    val signature = policy.strategySignature
    val ctx = context
    val isCurrentMatch = activeConnectionPolicy?.matchedPolicy?.id == policy.id
    return DiagnosticsRememberedNetworkUiModel(
        id = policy.id,
        title =
            summary?.displayNetworkLabel()
                ?: ctx.getString(
                    R.string.diagnostics_network_fallback_title,
                    policy.fingerprintHash.take(FingerprintHashShortLength),
                ),
        subtitle =
            listOf(
                policy.mode.uppercase(Locale.US),
                policy.source.displaySourceLabel(ctx),
                if (isCurrentMatch) ctx.getString(R.string.diagnostics_current_match) else null,
            ).filterNotNull().joinToString(" · "),
        status = policy.status.displayStatusLabel(ctx),
        statusTone = policy.status.statusTone(),
        source = policy.source.displaySourceLabel(ctx),
        strategyLabel =
            signature?.displayStrategyLabel()
                ?: ctx.getString(R.string.diagnostics_no_strategy_signature),
        lastValidatedLabel = policy.lastValidatedAt?.let(::formatTimestamp),
        lastAppliedLabel = policy.lastAppliedAt?.let(::formatTimestamp),
        successCount = policy.successCount,
        failureCount = policy.failureCount,
        isCurrentMatch = isCurrentMatch,
    )
}

internal fun DiagnosticsUiFactorySupport.toAutomaticProbeCalloutUiModel(
    session: com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession,
): DiagnosticsAutomaticProbeCalloutUiModel {
    val detail =
        session.launchTrigger
            ?.displaySummaryLabel(context)
            ?.let { summary ->
                context.getString(
                    R.string.diagnostics_overview_automatic_probe_detail_handover_format,
                    formatTimestamp(session.finishedAt ?: session.startedAt),
                    summary,
                )
            }
            ?: context.getString(
                R.string.diagnostics_overview_automatic_probe_detail_format,
                formatTimestamp(session.finishedAt ?: session.startedAt),
            )
    return DiagnosticsAutomaticProbeCalloutUiModel(
        title = context.getString(R.string.diagnostics_overview_automatic_probe_title),
        summary = core.displaySessionSummary(context, session),
        detail = detail,
        actionLabel = context.getString(R.string.diagnostics_open_history_action),
    )
}

internal fun DiagnosticsUiFactorySupport.toEventUiModel(event: DiagnosticEvent): DiagnosticsEventUiModel =
    core.toEventUiModel(event)

private fun String.toPhaseLabel(ctx: StringResolver): String =
    when (this) {
        "starting" -> ctx.getString(R.string.diagnostics_phase_starting)
        "environment" -> ctx.getString(R.string.history_detail_section_environment)
        "pmtu" -> ctx.getString(R.string.diagnostics_pmtu_title)
        "tls_hop_comparison" -> ctx.getString(R.string.diagnostics_stages_tls)
        "quic_version_matrix" -> ctx.getString(R.string.diagnostics_quic_version_title)
        "http3" -> ctx.getString(R.string.diagnostics_http3_title)
        "ip_family" -> ctx.getString(R.string.diagnostics_ip_title)
        "dns" -> ctx.getString(R.string.diagnostics_phase_dns)
        "reachability" -> ctx.getString(R.string.diagnostics_phase_reach)
        "quic" -> ctx.getString(R.string.diagnostics_phase_quic)
        "tcp" -> ctx.getString(R.string.diagnostics_phase_tcp)
        "service" -> ctx.getString(R.string.diagnostics_phase_svc)
        "circumvention" -> ctx.getString(R.string.diagnostics_phase_adaptation)
        "telegram" -> ctx.getString(R.string.diagnostics_phase_tg)
        "throughput" -> ctx.getString(R.string.diagnostics_phase_rate)
        else -> replaceFirstChar { it.uppercase() }
    }

private fun PhaseState.tone(): DiagnosticsTone =
    when (this) {
        PhaseState.Completed -> DiagnosticsTone.Positive
        PhaseState.Active -> DiagnosticsTone.Warning
        PhaseState.Pending -> DiagnosticsTone.Neutral
    }

internal fun DiagnosticsUiFactorySupport.toProgressUiModel(
    progress: ScanProgress,
    scanKind: ScanKind,
    isFullAudit: Boolean,
    scanStartedAt: Long,
    completedProbes: List<CompletedProbeUiModel> = emptyList(),
    candidateTimeline: List<StrategyCandidateTimelineEntryUiModel> = emptyList(),
    dnsBaselineStatus: DnsBaselineStatus? = null,
    dpiFailureClass: DpiFailureClass? = null,
    networkContext: ScanNetworkContextUiModel? = null,
): DiagnosticsProgressUiModel {
    // Clamp the measured counters before the UI draws the progress bar.
    val fraction =
        if (progress.totalSteps <= 0) {
            0f
        } else {
            (progress.completedSteps.toFloat() / progress.totalSteps.toFloat()).coerceIn(0f, 1f)
        }
    // Progress reports the current phase, not the plan or outcomes of earlier phases.
    // A terminal event can mean cancellation or failure, so it does not prove completion.
    val phaseSteps =
        if (progress.isFinished || progress.phase == "finished") {
            emptyList()
        } else {
            listOf(
                PhaseStepUiModel(
                    label = progress.phase.toPhaseLabel(context),
                    state = PhaseState.Active,
                    tone = PhaseState.Active.tone(),
                ),
            )
        }
    val strategyProbeProgress =
        progress.strategyProbeProgress?.let { liveProgress ->
            DiagnosticsStrategyProbeLiveProgressUiModel(
                lane =
                    when (liveProgress.lane) {
                        StrategyProbeProgressLane.TCP -> DiagnosticsStrategyProbeProgressLaneUiModel.TCP
                        StrategyProbeProgressLane.QUIC -> DiagnosticsStrategyProbeProgressLaneUiModel.QUIC
                    },
                candidateIndex = liveProgress.candidateIndex,
                candidateTotal = liveProgress.candidateTotal,
                candidateId = liveProgress.candidateId,
                candidateLabel = liveProgress.candidateLabel,
                succeededTargets = liveProgress.succeededTargets,
                totalTargets = liveProgress.totalTargets,
            )
        }
    return DiagnosticsProgressUiModel(
        phase = progress.phase,
        summary = context.diagnosticsProgressText(progress.message),
        completedSteps = progress.completedSteps,
        totalSteps = progress.totalSteps,
        fraction = fraction,
        scanKind = scanKind,
        isFullAudit = isFullAudit,
        scanStartedAtMs = scanStartedAt,
        phaseSteps = phaseSteps.toImmutableList(),
        currentProbeLabel = strategyProbeProgress?.candidateLabel ?: context.diagnosticsProgressText(progress.message),
        strategyProbeProgress = strategyProbeProgress,
        transferProgress = progress.transferProgress?.toTransferUiModel(),
        dnsBaselineStatus = dnsBaselineStatus,
        dpiFailureClass = dpiFailureClass,
        networkContext = networkContext,
        candidateTimeline = candidateTimeline.toImmutableList(),
        completedProbes = completedProbes.toImmutableList(),
    )
}

internal fun scanCompletedTone(latestSession: DiagnosticsSessionRowUiModel?): DiagnosticsTone =
    latestSession?.tone ?: DiagnosticsTone.Neutral

internal fun String.displayStatusLabel(ctx: StringResolver): String =
    when (lowercase(Locale.US)) {
        "validated" -> ctx.getString(R.string.diagnostics_status_validated)
        "suppressed" -> ctx.getString(R.string.diagnostics_status_suppressed)
        else -> ctx.getString(R.string.diagnostics_status_observed)
    }

internal fun String.statusTone(): DiagnosticsTone =
    when (lowercase(Locale.US)) {
        "validated" -> DiagnosticsTone.Positive
        "suppressed" -> DiagnosticsTone.Warning
        else -> DiagnosticsTone.Info
    }

internal fun RememberedNetworkPolicySource.displaySourceLabel(ctx: StringResolver): String =
    when (this) {
        RememberedNetworkPolicySource.MANUAL_SESSION -> {
            ctx.getString(R.string.diagnostics_source_manual_session)
        }

        RememberedNetworkPolicySource.AUTOMATIC_PROBING_BACKGROUND -> {
            ctx.getString(R.string.diagnostics_source_automatic_probing_background)
        }

        RememberedNetworkPolicySource.AUTOMATIC_PROBING_MANUAL -> {
            ctx.getString(R.string.diagnostics_source_automatic_probing_manual)
        }

        RememberedNetworkPolicySource.AUTOMATIC_AUDIT_MANUAL -> {
            ctx.getString(R.string.diagnostics_source_automatic_audit_manual)
        }

        RememberedNetworkPolicySource.STRATEGY_PROBE_MANUAL -> {
            ctx.getString(R.string.diagnostics_source_strategy_probe_manual)
        }

        RememberedNetworkPolicySource.UNKNOWN -> {
            ctx.getString(R.string.diagnostics_source_unknown)
        }
    }

internal fun DiagnosticsScanLaunchOrigin.displayLabel(ctx: StringResolver): String =
    when (this) {
        DiagnosticsScanLaunchOrigin.USER_INITIATED -> {
            ctx.getString(R.string.diagnostics_scan_launch_user_initiated)
        }

        DiagnosticsScanLaunchOrigin.AUTOMATIC_BACKGROUND -> {
            ctx.getString(R.string.diagnostics_scan_launch_automatic_background)
        }

        DiagnosticsScanLaunchOrigin.DNS_CORRECTED_REPROBE -> {
            ctx.getString(R.string.diagnostics_scan_launch_dns_corrected_reprobe)
        }

        DiagnosticsScanLaunchOrigin.HOME_DETECTION_LOCAL -> {
            ctx.getString(R.string.diagnostics_scan_launch_unknown)
        }

        DiagnosticsScanLaunchOrigin.UNKNOWN -> {
            ctx.getString(R.string.diagnostics_scan_launch_unknown)
        }
    }

internal fun DiagnosticsScanTriggerType.displayLabel(ctx: StringResolver): String =
    when (this) {
        DiagnosticsScanTriggerType.POLICY_HANDOVER -> ctx.getString(R.string.diagnostics_scan_trigger_policy_handover)
        DiagnosticsScanTriggerType.UNKNOWN -> ctx.getString(R.string.diagnostics_scan_trigger_unknown)
    }

internal fun DiagnosticsScanLaunchTrigger.displaySummaryLabel(ctx: StringResolver): String? {
    val classificationLabel = classification?.displayTriggerClassification(ctx)
    return when (type) {
        DiagnosticsScanTriggerType.POLICY_HANDOVER -> {
            classificationLabel?.let {
                ctx.getString(R.string.diagnostics_scan_trigger_handover_summary_format, it)
            } ?: ctx.getString(R.string.diagnostics_scan_trigger_policy_handover)
        }

        DiagnosticsScanTriggerType.UNKNOWN -> {
            classificationLabel ?: ctx.getString(R.string.diagnostics_scan_trigger_unknown)
        }
    }
}

internal fun String.displayTriggerClassification(ctx: StringResolver): String =
    when (this) {
        "transport_switch" -> ctx.getString(R.string.diagnostics_handover_transport_switch)
        "link_refresh" -> ctx.getString(R.string.diagnostics_handover_link_refresh)
        "strategy_failure" -> ctx.getString(R.string.diagnostics_handover_strategy_failure)
        else -> this
    }

private fun StringResolver.diagnosticsProgressText(raw: String): String =
    if (raw == "Collected network environment") {
        getString(R.string.diagnostics_progress_environment_collected)
    } else {
        homeProgressText(raw)
    }

internal fun String?.shortFingerprintHash(): String? {
    val value = this?.trim().orEmpty()
    if (value.isBlank()) {
        return null
    }
    return when {
        value.length <= FingerprintHashShortLength -> value
        else -> "${value.take(FingerprintHashPrefixLength)}...${value.takeLast(FingerprintHashSuffixLength)}"
    }
}

internal fun BypassApproachSummary.toDiagnosticsTone(): DiagnosticsTone =
    currentStrategyAssessment.let { assessment ->
        when {
            assessment?.candidateVerdict == CurrentStrategyCandidateVerdict.WORKING_ON_TESTED_CANDIDATE_PATH -> {
                DiagnosticsTone.Info
            }

            assessment?.candidateVerdict ==
                CurrentStrategyCandidateVerdict.INEFFECTIVE_ON_TESTED_CANDIDATE_PATH -> {
                DiagnosticsTone.Warning
            }

            assessment != null -> {
                DiagnosticsTone.Neutral
            }

            verificationState == BypassApproachVerificationState.NOT_EVALUATED ||
                verificationState == BypassApproachVerificationState.INCOMPLETE_EVIDENCE -> {
                DiagnosticsTone.Neutral
            }

            verificationState == BypassApproachVerificationState.CONFIRMED_WORKING &&
                recentRuntimeHealth.totalErrors == 0L && recentRuntimeHealth.restartCount == 0 -> {
                DiagnosticsTone.Positive
            }

            verificationState == BypassApproachVerificationState.EVALUATED_PARTIAL_SUCCESS ||
                verificationState == BypassApproachVerificationState.CONFIRMED_WORKING -> {
                DiagnosticsTone.Warning
            }

            else -> {
                DiagnosticsTone.Negative
            }
        }
    }

/**
 * Tone for the SUCCESS metric badge specifically.
 *
 * Unlike [toDiagnosticsTone] (used for the overall row), this leaves only a
 * genuinely not-evaluated approach neutral. A completed evaluation with no
 * successful reports is negative evidence.
 */
internal fun BypassApproachSummary.successMetricTone(): DiagnosticsTone {
    currentStrategyAssessment?.let { assessment ->
        return when (assessment.candidateVerdict) {
            CurrentStrategyCandidateVerdict.WORKING_ON_TESTED_CANDIDATE_PATH -> {
                DiagnosticsTone.Info
            }

            CurrentStrategyCandidateVerdict.INEFFECTIVE_ON_TESTED_CANDIDATE_PATH -> {
                DiagnosticsTone.Warning
            }

            CurrentStrategyCandidateVerdict.INCOMPLETE,
            CurrentStrategyCandidateVerdict.UNVERIFIED_EXECUTION,
            -> {
                DiagnosticsTone.Neutral
            }
        }
    }
    val rate = validatedSuccessRate
    return if (
        verificationState == BypassApproachVerificationState.NOT_EVALUATED ||
        verificationState == BypassApproachVerificationState.INCOMPLETE_EVIDENCE
    ) {
        DiagnosticsTone.Neutral
    } else {
        when {
            rate == null -> DiagnosticsTone.Negative
            rate >= SuccessRateHighThreshold -> DiagnosticsTone.Positive
            rate > 0f -> DiagnosticsTone.Warning
            else -> DiagnosticsTone.Negative
        }
    }
}

internal fun DiagnosticsUiFactorySupport.parsePathMode(value: String) = core.parsePathMode(value)

internal fun DiagnosticsUiFactorySupport.formatTimestamp(timestamp: Long): String = core.formatTimestamp(timestamp)

internal fun DiagnosticsUiFactorySupport.formatBytes(bytes: Long): String = core.formatBytes(bytes)

internal fun DiagnosticsUiFactorySupport.formatBps(bps: Long): String = core.formatBps(bps)

internal fun DiagnosticsUiFactorySupport.formatDurationMs(durationMs: Long): String = core.formatDurationMs(durationMs)

internal fun DiagnosticsUiFactorySupport.redactValue(value: String?): String = core.redactValue(value)

internal fun DiagnosticsUiFactorySupport.redactCollection(values: List<String>): String = core.redactCollection(values)

internal fun DiagnosticsSessionRowUiModel.matchesQuery(query: String): Boolean {
    if (query.isBlank()) {
        return true
    }
    val normalized = query.lowercase(Locale.US)
    return listOfNotNull(title, subtitle, summary, pathMode, serviceMode, status, triggerClassification).any {
        it.lowercase(Locale.US).contains(normalized)
    }
}

internal fun DiagnosticsEventUiModel.matchesQuery(query: String): Boolean {
    if (query.isBlank()) {
        return true
    }
    val normalized = query.lowercase(Locale.US)
    return listOf(source, severity, message).any { it.lowercase(Locale.US).contains(normalized) }
}
