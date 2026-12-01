package com.poyka.ripdpi.activities

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.network.isMeasuredOn
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageSummary
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeDetectionVerdict
import com.poyka.ripdpi.diagnostics.model.home.HomeDnsResolverClass
import com.poyka.ripdpi.diagnostics.model.home.HomeNetworkCharacterSummary
import com.poyka.ripdpi.diagnostics.model.home.HomeStrategyEffectivenessEntry
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.check.ownedstack.ownedStackBrowserLaunchUrl
import com.poyka.ripdpi.ui.screens.diagnostics.state.DiagnosticsRemediationLadderUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.buildHomeRemediationLadder
import com.poyka.ripdpi.ui.screens.diagnostics.state.summary
import com.poyka.ripdpi.ui.screens.diagnostics.state.toTransportRemediationEvidence
import com.poyka.ripdpi.ui.screens.status.AnalysisProgressUiState
import com.poyka.ripdpi.ui.screens.status.AnalysisStageStatus
import com.poyka.ripdpi.ui.screens.status.AnalysisStageUiState
import com.poyka.ripdpi.ui.screens.status.StatusActionableSummaryPresentation
import com.poyka.ripdpi.ui.screens.status.StatusAnalysisLabeledRow
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsActionUiState
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsAnalysisSheetUiState
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsAuditSource
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsLatestAuditUiState
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsRunUiStatus
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsStageUiState
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsUiState
import com.poyka.ripdpi.ui.screens.status.StatusDiagnosticsVerificationSheetUiState
import com.poyka.ripdpi.ui.screens.status.homeAppliedSetting
import com.poyka.ripdpi.ui.screens.status.homeConfidence
import com.poyka.ripdpi.ui.screens.status.homeConfidenceLevel
import com.poyka.ripdpi.ui.screens.status.homeDescription
import com.poyka.ripdpi.ui.screens.status.homeGeneratedText
import com.poyka.ripdpi.ui.screens.status.homeHeadline
import com.poyka.ripdpi.ui.screens.status.homeLocalNetworkNotice
import com.poyka.ripdpi.ui.screens.status.homeNetworkNote
import com.poyka.ripdpi.ui.screens.status.homeNote
import com.poyka.ripdpi.ui.screens.status.homeOperator
import com.poyka.ripdpi.ui.screens.status.homeProgressText
import com.poyka.ripdpi.ui.screens.status.homeRecommendationText
import com.poyka.ripdpi.ui.screens.status.homeStageLabel
import com.poyka.ripdpi.ui.screens.status.homeStageSummary
import com.poyka.ripdpi.ui.screens.status.homeSummary
import com.poyka.ripdpi.ui.screens.status.homeUiModel
import com.poyka.ripdpi.ui.screens.status.toStatusConnectivityComparison
import kotlinx.collections.immutable.toImmutableList

internal fun buildHomeDiagnosticsUiState(
    settings: AppSettings,
    appStatus: AppStatus,
    connectionState: ConnectionState,
    runtime: HomeDiagnosticsRuntimeState,
    stringResolver: StringResolver,
): StatusDiagnosticsUiState {
    val availability = resolveHomeDiagnosticsAvailability(settings, appStatus, connectionState, runtime, stringResolver)
    return StatusDiagnosticsUiState(
        pcapRecordingRequested = runtime.pcapRecordingRequested,
        pcapToggleVisible = settings.pcapCaptureEnabled,
        analysisAction =
            StatusDiagnosticsActionUiState(
                label = stringResolver.getString(R.string.status_diagnostics_run_analysis),
                supportingText = availability.analysisSupportingText,
                stageAnnouncement = availability.analysisStageAnnouncement,
                enabled = availability.analysisEnabled,
                busy = availability.analysisBusy,
            ),
        quickScanBusy = availability.analysisBusy && runtime.quickScanActive,
        verifiedVpnAction =
            StatusDiagnosticsActionUiState(
                label = stringResolver.getString(R.string.status_diagnostics_start_verified_vpn),
                supportingText = availability.verificationSupportingText,
                enabled = availability.verificationEnabled,
                busy = availability.verificationBusy,
            ),
        latestAudit = availability.latestAudit,
        remediationLadder = availability.remediationLadder,
        analysisProgress = buildAnalysisProgress(runtime, availability.analysisBusy),
        analysisRunStatus = runtime.analysisRunUiStatus(),
        analysisSheet =
            runtime.latestCompositeOutcome
                ?.takeIf { runtime.analysisSheetVisible }
                ?.toAnalysisSheetUiState(runtime, availability.remediationLadder, stringResolver),
        verificationSheet =
            runtime.verificationSheet?.let { outcome ->
                StatusDiagnosticsVerificationSheetUiState(
                    sessionId = outcome.sessionId,
                    success = outcome.success,
                    headline = outcome.headline,
                    summary = outcome.summary,
                    detail = outcome.detail,
                )
            },
    )
}

private fun HomeDiagnosticsRuntimeState.analysisRunUiStatus(): StatusDiagnosticsRunUiStatus =
    when {
        analysisStartFailed -> {
            StatusDiagnosticsRunUiStatus.FAILED
        }

        analysisStarting -> {
            StatusDiagnosticsRunUiStatus.STARTING
        }

        activeRunProgress?.status == DiagnosticsHomeCompositeRunStatus.RUNNING -> {
            StatusDiagnosticsRunUiStatus.RUNNING
        }

        activeRunProgress?.status == DiagnosticsHomeCompositeRunStatus.COMPLETED -> {
            StatusDiagnosticsRunUiStatus.COMPLETED
        }

        activeRunProgress?.status == DiagnosticsHomeCompositeRunStatus.CANCELLED -> {
            StatusDiagnosticsRunUiStatus.CANCELLED
        }

        activeRunProgress?.status == DiagnosticsHomeCompositeRunStatus.FAILED -> {
            StatusDiagnosticsRunUiStatus.FAILED
        }

        analysisStartCancelled -> {
            StatusDiagnosticsRunUiStatus.CANCELLED
        }

        else -> {
            StatusDiagnosticsRunUiStatus.IDLE
        }
    }

private data class HomeDiagnosticsAvailability(
    val fingerprintMismatch: Boolean,
    val analysisBusy: Boolean,
    val verificationBusy: Boolean,
    val analysisEnabled: Boolean,
    val analysisSupportingText: String,
    val analysisStageAnnouncement: String,
    val verificationEnabled: Boolean,
    val verificationSupportingText: String,
    val latestAudit: StatusDiagnosticsLatestAuditUiState?,
    val remediationLadder: DiagnosticsRemediationLadderUiModel?,
)

private fun resolveHomeDiagnosticsAvailability(
    settings: AppSettings,
    appStatus: AppStatus,
    connectionState: ConnectionState,
    runtime: HomeDiagnosticsRuntimeState,
    stringResolver: StringResolver,
): HomeDiagnosticsAvailability {
    val fingerprintMismatch = runtime.hasCompositeFingerprintMismatch()
    val analysisBusy =
        runtime.analysisStarting || runtime.activeRunId != null ||
            runtime.activeRunProgress?.status == DiagnosticsHomeCompositeRunStatus.RUNNING
    val verificationBusy = runtime.waitingForVerifiedVpnStart || runtime.activeVerificationSessionId != null
    val latestAudit =
        runtime.latestCompositeOutcome?.toLatestAuditUiState(runtime.currentFingerprintHash, stringResolver)
            ?: runtime.latestManualDiagnosticSession?.toLatestManualScanUiState()
    val busy = analysisBusy || verificationBusy || runtime.externalScanActive
    return HomeDiagnosticsAvailability(
        fingerprintMismatch = fingerprintMismatch,
        analysisBusy = analysisBusy,
        verificationBusy = verificationBusy,
        analysisEnabled = !busy && !settings.enableCmdSettings,
        analysisSupportingText =
            resolveAnalysisSupportingText(
                settings,
                runtime,
                analysisBusy,
                verificationBusy,
                stringResolver,
            ),
        analysisStageAnnouncement =
            if (analysisBusy) runtime.analysisStageAnnouncement(stringResolver) else "",
        verificationEnabled =
            !busy && appStatus == AppStatus.Halted && connectionState != ConnectionState.Connecting &&
                connectionState != ConnectionState.Connected &&
                runtime.latestCompositeOutcome?.actionable == true && !fingerprintMismatch &&
                runtime.latestCompositeOutcome.fingerprintHash != null && runtime.currentFingerprintHash != null,
        verificationSupportingText =
            resolveVerificationSupportingText(
                appStatus,
                connectionState,
                runtime,
                analysisBusy,
                verificationBusy,
                fingerprintMismatch,
                stringResolver,
            ),
        latestAudit = latestAudit,
        remediationLadder =
            if (busy) {
                null
            } else {
                stringResolver.buildHomeRemediationLadder(
                    settings.enableCmdSettings,
                    fingerprintMismatch,
                    latestAudit,
                )
            },
    )
}

private fun HomeDiagnosticsRuntimeState.hasCompositeFingerprintMismatch(): Boolean =
    latestCompositeOutcome?.fingerprintHash != null && currentFingerprintHash != null &&
        latestCompositeOutcome.fingerprintHash != currentFingerprintHash

private fun resolveAnalysisSupportingText(
    settings: AppSettings,
    runtime: HomeDiagnosticsRuntimeState,
    analysisBusy: Boolean,
    verificationBusy: Boolean,
    stringResolver: StringResolver,
): String =
    when {
        analysisBusy -> {
            runtime.analysisProgressLabel(stringResolver)
        }

        verificationBusy -> {
            stringResolver.getString(R.string.status_diagnostics_busy_verifying)
        }

        runtime.externalScanActive -> {
            runtime.externalScanMessage
                ?: stringResolver.getString(R.string.status_diagnostics_busy_other_scan)
        }

        settings.enableCmdSettings -> {
            stringResolver.getString(R.string.status_diagnostics_command_line_blocked)
        }

        else -> {
            stringResolver.getString(R.string.status_diagnostics_analysis_body)
        }
    }

internal fun StringResolver.homeAnalysisRunningLabel(quickScan: Boolean): String =
    getString(
        if (quickScan) {
            R.string.diagnostics_simple_funnel_verdict_running
        } else {
            R.string.status_diagnostics_analysis_running
        },
    )

private fun HomeDiagnosticsRuntimeState.analysisProgressLabel(stringResolver: StringResolver): String {
    if (analysisStarting) {
        return stringResolver.getString(R.string.status_diagnostics_analysis_starting)
    }
    val progress = activeRunProgress
    val activeStageIndex = progress?.activeStageIndex
    val activeStage = progress?.stages?.getOrNull(activeStageIndex ?: -1)
    val stageLabel = activeStage?.let { stringResolver.homeStageLabel(it.stageKey, it.stageLabel) }
    val stagePrefix =
        activeStageIndex?.let {
            stringResolver.getString(
                R.string.status_diagnostics_stage_counter,
                it + 1,
                progress.stages.size,
            )
        }
    return listOfNotNull(stagePrefix, activeRunStageProgress?.let(stringResolver::homeProgressText) ?: stageLabel)
        .joinToString(" · ")
        .ifBlank { stringResolver.homeAnalysisRunningLabel(quickScanActive) }
}

/**
 * The screen-reader form of [analysisProgressLabel].
 *
 * Deliberately drops `activeRunStageProgress`: that detail ticks continuously, and a
 * polite live region bound to it would talk over itself. The stage name is kept, so a
 * screen-reader user hears what is being tested rather than only a counter.
 */
private fun HomeDiagnosticsRuntimeState.analysisStageAnnouncement(stringResolver: StringResolver): String {
    if (analysisStarting) {
        return stringResolver.getString(R.string.status_diagnostics_analysis_starting)
    }
    val progress = activeRunProgress
    val activeStageIndex = progress?.activeStageIndex
    val activeStage = progress?.stages?.getOrNull(activeStageIndex ?: -1)
    val stageLabel =
        if (activeStage?.stageKey == "pmtu") {
            stringResolver.getString(R.string.diagnostics_pmtu_title)
        } else if (activeStage?.stageKey == "http3") {
            stringResolver.getString(R.string.diagnostics_http3_title)
        } else if (activeStage?.stageKey == "ip_family") {
            stringResolver.getString(R.string.diagnostics_ip_title)
        } else {
            activeStage?.stageLabel
        }
    val stagePrefix =
        activeStageIndex?.let {
            stringResolver.getString(
                R.string.status_diagnostics_stage_counter,
                it + 1,
                progress.stages.size,
            )
        }
    return listOfNotNull(stagePrefix, stageLabel)
        .joinToString(" · ")
        .ifBlank { stringResolver.homeAnalysisRunningLabel(quickScanActive) }
}

private fun resolveVerificationSupportingText(
    appStatus: AppStatus,
    connectionState: ConnectionState,
    runtime: HomeDiagnosticsRuntimeState,
    analysisBusy: Boolean,
    verificationBusy: Boolean,
    fingerprintMismatch: Boolean,
    stringResolver: StringResolver,
): String =
    when {
        verificationBusy -> {
            runtime.verificationProgress
                ?: stringResolver.getString(R.string.status_diagnostics_verifying)
        }

        analysisBusy -> {
            stringResolver.getString(R.string.status_diagnostics_finish_analysis_first)
        }

        runtime.externalScanActive -> {
            runtime.externalScanMessage
                ?: stringResolver.getString(R.string.status_diagnostics_busy_other_scan)
        }

        runtime.latestCompositeOutcome == null -> {
            stringResolver.getString(R.string.status_diagnostics_run_analysis_first)
        }

        !runtime.latestCompositeOutcome.actionable -> {
            stringResolver.getString(R.string.status_diagnostics_no_actionable_result)
        }

        fingerprintMismatch || runtime.latestCompositeOutcome.fingerprintHash == null ||
            runtime.currentFingerprintHash == null -> {
            stringResolver.getString(R.string.status_diagnostics_run_again)
        }

        appStatus != AppStatus.Halted || connectionState == ConnectionState.Connected ||
            connectionState == ConnectionState.Connecting -> {
            stringResolver.getString(R.string.status_diagnostics_disconnect_first)
        }

        else -> {
            stringResolver.getString(R.string.status_diagnostics_verified_vpn_body)
        }
    }

private fun buildAnalysisProgress(
    runtime: HomeDiagnosticsRuntimeState,
    analysisBusy: Boolean,
): AnalysisProgressUiState? =
    runtime.activeRunProgress?.takeIf { analysisBusy }?.let { progress ->
        AnalysisProgressUiState(
            stages =
                progress.stages
                    .mapIndexed { index, stage ->
                        val status = stage.status.toAnalysisStageStatus()
                        AnalysisStageUiState(
                            status = status,
                            progress =
                                if (index ==
                                    progress.activeStageIndex
                                ) {
                                    runtime.activeStageStepProgress
                                } else {
                                    status.finishedProgress()
                                },
                        )
                    }.toImmutableList(),
            activeStageIndex = progress.activeStageIndex,
        )
    }

private fun DiagnosticsHomeCompositeStageStatus.toAnalysisStageStatus(): AnalysisStageStatus =
    when (this) {
        DiagnosticsHomeCompositeStageStatus.PENDING -> AnalysisStageStatus.PENDING

        DiagnosticsHomeCompositeStageStatus.RUNNING -> AnalysisStageStatus.RUNNING

        DiagnosticsHomeCompositeStageStatus.COMPLETED,
        DiagnosticsHomeCompositeStageStatus.SKIPPED,
        -> AnalysisStageStatus.COMPLETED

        DiagnosticsHomeCompositeStageStatus.FAILED,
        DiagnosticsHomeCompositeStageStatus.UNAVAILABLE,
        -> AnalysisStageStatus.FAILED
    }

private fun AnalysisStageStatus.finishedProgress(): Float =
    if (this == AnalysisStageStatus.COMPLETED || this == AnalysisStageStatus.FAILED) 1f else 0f

private fun DiagnosticsHomeCompositeOutcome.toAnalysisSheetUiState(
    runtime: HomeDiagnosticsRuntimeState,
    remediationLadder: DiagnosticsRemediationLadderUiModel?,
    stringResolver: StringResolver,
): StatusDiagnosticsAnalysisSheetUiState =
    StatusDiagnosticsAnalysisSheetUiState(
        runId = runId,
        headline = homeHeadline(stringResolver),
        summary = homeSummary(stringResolver),
        connectivityComparison = connectivityAssessment?.toStatusConnectivityComparison(stringResolver),
        localNetworkNotice =
            networkCharacter
                ?.takeIf { isMeasuredOn(fingerprintHash, runtime.currentFingerprintHash) }
                ?.homeLocalNetworkNotice(stringResolver),
        confidenceSummary = stringResolver.homeConfidence(confidenceSummary),
        confidenceLevel = confidenceSummary.homeConfidenceLevel(),
        coverageSummary = coverageSummary?.let(stringResolver::homeGeneratedText),
        recommendationSummary = recommendationSummary?.let(stringResolver::homeRecommendationText),
        appliedSettings = appliedSettings.map { stringResolver.homeAppliedSetting(it) }.toImmutableList(),
        capabilityEvidence = capabilityEvidence.map { it.homeUiModel(stringResolver) }.toImmutableList(),
        stageSummaries = stageSummaries.map { it.toUiState(stringResolver) }.toImmutableList(),
        completedStageCount = completedStageCount,
        failedStageCount = failedStageCount,
        shareBusy = runtime.shareBusy,
        detectionVerdict = detectionVerdict?.label(stringResolver),
        detectionFindings = detectionFindings.toImmutableList(),
        detectionLocalFindings = detectionLocalFindings.toImmutableList(),
        detectionNetworkFindings = detectionNetworkFindings.toImmutableList(),
        installedVpnDetectorCount = installedVpnDetectorCount,
        installedVpnDetectorTopApps = installedVpnDetectorTopApps.toImmutableList(),
        pcapRecordingRequested = runtime.pcapRecordingRequested,
        remediationLadder = remediationLadder,
        actionableHeadline = StatusActionableSummaryPresentation(this, stringResolver).headline(),
        actionableNextSteps = StatusActionableSummaryPresentation(this, stringResolver).nextSteps().toImmutableList(),
        networkCharacterRows = buildNetworkCharacterRows(networkCharacter, stringResolver).toImmutableList(),
        networkCharacterNotes =
            networkCharacter
                ?.notes
                .orEmpty()
                .map(
                    stringResolver::homeNetworkNote,
                ).toImmutableList(),
        strategyEffectivenessRows = strategyEffectiveness.map { it.toUiState(stringResolver) }.toImmutableList(),
        routingSanitySummary =
            routingSanity?.let {
                stringResolver.getString(
                    R.string.status_diagnostics_routing_sanity_summary,
                    it.confirmedDetectorCount,
                    it.totalConfiguredApps,
                )
            },
        routingSanityFindings =
            routingSanity
                ?.findings
                ?.map {
                    StatusAnalysisLabeledRow(it.packageName, it.homeDescription(stringResolver))
                }.orEmpty()
                .toImmutableList(),
        regressionDeltaSummary =
            regressionDelta?.let {
                stringResolver.getString(
                    R.string.status_diagnostics_regression_summary,
                    it.newlyFailedStageKeys.size,
                    it.newlyRecoveredStageKeys.size,
                    it.unchangedStageCount,
                )
            },
        regressionDeltaFailures = regressionDelta?.newlyFailedStageKeys.orEmpty().toImmutableList(),
        regressionDeltaRecoveries = regressionDelta?.newlyRecoveredStageKeys.orEmpty().toImmutableList(),
        bufferbloatSummary = bufferbloat?.homeSummary(stringResolver),
        dnsCharacterizationSummary = dnsCharacterization?.resolverClass?.label(stringResolver),
        dnsCharacterizationNotes =
            dnsCharacterization
                ?.let { dns ->
                    buildList {
                        addAll(dns.notes.map { dns.homeNote(it, stringResolver) })
                        if (dns.poisonedHosts.isNotEmpty()) {
                            add("Poisoned hosts: ${dns.poisonedHosts.joinToString(", ")}")
                        }
                    }
                }.orEmpty()
                .toImmutableList(),
    )

private fun DiagnosticsHomeCompositeStageSummary.toUiState(stringResolver: StringResolver) =
    StatusDiagnosticsStageUiState(
        label = stringResolver.homeStageLabel(stageKey, stageLabel),
        headline = headline,
        summary = stringResolver.homeStageSummary(stageKey, stageLabel, summary),
        failed = status == DiagnosticsHomeCompositeStageStatus.FAILED,
        skipped =
            status == DiagnosticsHomeCompositeStageStatus.SKIPPED ||
                status == DiagnosticsHomeCompositeStageStatus.UNAVAILABLE,
        recommendationContributor = recommendationContributor,
    )

private fun HomeStrategyEffectivenessEntry.toUiState(stringResolver: StringResolver) =
    StatusAnalysisLabeledRow(
        label = label,
        value =
            stringResolver.getString(
                R.string.status_diagnostics_effectiveness_row_value,
                successCount,
                failureCount,
            ),
    )

private fun DiagnosticsHomeDetectionVerdict.label(stringResolver: StringResolver): String =
    stringResolver.getString(
        when (this) {
            DiagnosticsHomeDetectionVerdict.DETECTED -> R.string.status_diagnostics_detection_detected
            DiagnosticsHomeDetectionVerdict.NEEDS_REVIEW -> R.string.status_diagnostics_detection_needs_review
            DiagnosticsHomeDetectionVerdict.NOT_DETECTED -> R.string.status_diagnostics_detection_not_detected
        },
    )

private fun HomeDnsResolverClass.label(stringResolver: StringResolver): String =
    stringResolver.getString(
        when (this) {
            HomeDnsResolverClass.SYSTEM_RESOLVER_OK -> {
                R.string.status_diagnostics_dns_resolver_ok
            }

            HomeDnsResolverClass.DOH_PREFERRED -> {
                R.string.status_diagnostics_dns_resolver_doh_preferred
            }

            HomeDnsResolverClass.POSSIBLE_TRANSPARENT_PROXY -> {
                R.string.status_diagnostics_dns_resolver_transparent_proxy
            }

            HomeDnsResolverClass.POSSIBLE_POISONING -> {
                R.string.status_diagnostics_dns_resolver_poisoning
            }

            HomeDnsResolverClass.DOH_UNREACHABLE -> {
                R.string.status_diagnostics_dns_resolver_doh_unreachable
            }

            HomeDnsResolverClass.UNKNOWN -> {
                R.string.status_diagnostics_dns_resolver_unknown
            }
        },
    )

private fun DiagnosticsHomeCompositeOutcome.toLatestAuditUiState(
    currentFingerprintHash: String?,
    stringResolver: StringResolver,
): StatusDiagnosticsLatestAuditUiState {
    val networkMatches = fingerprintHash?.let { measured -> currentFingerprintHash?.let { it == measured } }
    val fingerprintMismatch = networkMatches == false
    return StatusDiagnosticsLatestAuditUiState(
        evidenceId = runId,
        confidenceSummary = stringResolver.homeConfidence(confidenceSummary),
        confidenceLevel = confidenceSummary.homeConfidenceLevel(),
        coverageSummary = coverageSummary?.let(stringResolver::homeGeneratedText),
        networkMatches = networkMatches,
        headline = homeHeadline(stringResolver),
        summary = homeSummary(stringResolver),
        recommendationSummary = recommendationSummary?.let(stringResolver::homeRecommendationText),
        ownedStackLaunchUrl = ownedStackBrowserLaunchUrl(directModeVerdict?.authority),
        completedStageCount = completedStageCount,
        failedStageCount = failedStageCount,
        totalStageCount = stageSummaries.size,
        stale = fingerprintMismatch,
        actionable = actionable && !fingerprintMismatch,
        directModeResult = directModeVerdict?.result,
        directModeReasonCode = directModeVerdict?.reasonCode,
        directTransportClass = directModeVerdict?.transportClass,
        transportRemediationEvidence = capabilityEvidence.toTransportRemediationEvidence(),
        comparisonSummary =
            regressionDelta?.takeUnless { fingerprintMismatch }?.let {
                stringResolver.getString(
                    R.string.status_diagnostics_regression_summary,
                    it.newlyFailedStageKeys.size,
                    it.newlyRecoveredStageKeys.size,
                    it.unchangedStageCount,
                )
            },
    )
}

private fun DiagnosticScanSession.toLatestManualScanUiState() =
    StatusDiagnosticsLatestAuditUiState(
        source = StatusDiagnosticsAuditSource.Manual,
        evidenceId = id,
        headline = summary.ifBlank { profileId },
        summary =
            listOf(profileId, pathMode)
                .filter { it.isNotBlank() }
                .joinToString(" · "),
        actionable = false,
    )

private fun buildNetworkCharacterRows(
    summary: HomeNetworkCharacterSummary?,
    stringResolver: StringResolver,
): List<StatusAnalysisLabeledRow> {
    summary ?: return emptyList()
    val rows = mutableListOf<StatusAnalysisLabeledRow>()
    summary.transport?.takeIf { it.isNotBlank() }?.let {
        rows += StatusAnalysisLabeledRow(stringResolver.getString(R.string.status_diagnostics_network_transport), it)
    }
    summary.homeOperator(stringResolver)?.takeIf { it.isNotBlank() }?.let {
        rows += StatusAnalysisLabeledRow(stringResolver.getString(R.string.status_diagnostics_network_operator), it)
    }
    summary.asn?.takeIf { it.isNotBlank() }?.let {
        rows += StatusAnalysisLabeledRow(stringResolver.getString(R.string.status_diagnostics_network_asn), it)
    }
    summary.publicIp?.takeIf { it.isNotBlank() }?.let {
        rows += StatusAnalysisLabeledRow(stringResolver.getString(R.string.status_diagnostics_network_public_ip), it)
    }
    summary.captivePortalDetected?.let {
        rows +=
            StatusAnalysisLabeledRow(
                stringResolver.getString(R.string.status_diagnostics_network_captive_portal),
                stringResolver.getString(
                    if (it) R.string.status_diagnostics_network_yes else R.string.status_diagnostics_network_no,
                ),
            )
    }
    summary.ipv6Reachable?.let {
        rows +=
            StatusAnalysisLabeledRow(
                stringResolver.getString(R.string.status_diagnostics_network_ipv6),
                stringResolver.getString(
                    if (it) {
                        R.string.status_diagnostics_network_reachable
                    } else {
                        R.string.status_diagnostics_network_unreachable
                    },
                ),
            )
    }
    summary.mtu?.let {
        rows += StatusAnalysisLabeledRow(stringResolver.getString(R.string.status_diagnostics_network_mtu), "$it")
    }
    summary.transparentProxyDetected?.let {
        rows +=
            StatusAnalysisLabeledRow(
                stringResolver.getString(R.string.status_diagnostics_network_transparent_proxy),
                if (it) "detected" else "none",
            )
    }
    return rows
}
