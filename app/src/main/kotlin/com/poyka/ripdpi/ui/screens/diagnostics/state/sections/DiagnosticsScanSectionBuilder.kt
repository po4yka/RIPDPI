package com.poyka.ripdpi.ui.screens.diagnostics.state.sections

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.evidence.transfer.EchTransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.Http3TransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedTransferComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadProfileId
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileProjection
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixProfileId
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonProfileId
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.home.buildScanRemediationLadder
import com.poyka.ripdpi.ui.feature.diagnostics.label
import com.poyka.ripdpi.ui.feature.diagnostics.model.CompletedProbeUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProgressUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsResolverRecommendationUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsScanUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeReportUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DnsBaselineStatus
import com.poyka.ripdpi.ui.feature.diagnostics.model.DpiFailureClass
import com.poyka.ripdpi.ui.feature.diagnostics.model.HiddenProbeConflictDialogState
import com.poyka.ripdpi.ui.feature.diagnostics.model.QueuedManualScanRequest
import com.poyka.ripdpi.ui.feature.diagnostics.model.ScanNetworkContextUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.SelectiveMatrixTargetUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.SensitiveProfileConsentDialogState
import com.poyka.ripdpi.ui.feature.diagnostics.model.StrategyCandidateTimelineEntryUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.isFullAudit
import com.poyka.ripdpi.ui.feature.diagnostics.model.isRawPathOnly
import com.poyka.ripdpi.ui.feature.diagnostics.model.isStrategyProbe
import com.poyka.ripdpi.ui.feature.diagnostics.model.verifiedMatrixTimestamp
import com.poyka.ripdpi.ui.feature.diagnostics.parsePathMode
import com.poyka.ripdpi.ui.feature.diagnostics.toProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toProgressUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.toSessionRowUiModel
import com.poyka.ripdpi.ui.feature.onboarding.isBusy
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.SelectiveMatrixProfileId
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.parseSelectiveMatrixHosts
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.toDiagnosisUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.strategy.toScopeLabel
import kotlinx.collections.immutable.toImmutableList
import com.poyka.ripdpi.core.service.R as ServiceR

internal data class BuildScanUiModelParams(
    val selectiveMatrixHostsInput: String = "",
    val tlsHopComparisonInput: TlsHopComparisonConfig = TlsHopComparisonConfig(),
    val quicVersionMatrixInput: QuicVersionMatrixConfig = QuicVersionMatrixConfig(),
    val verifiedDownloadInput: VerifiedDownloadInput = VerifiedDownloadInput(),
    val verifiedUploadInput: VerifiedUploadInput = VerifiedUploadInput(),
    val transferComparisonInput: VerifiedTransferComparisonInput = VerifiedTransferComparisonInput(),
    val volumeComparisonInput: TransferVolumeComparisonInput = TransferVolumeComparisonInput(),
    val profiles: List<DiagnosticProfile>,
    val omittedProfileCount: Int = 0,
    val activeProfile: DiagnosticProfile?,
    val activeProfileRequest: DiagnosticsProfileProjection?,
    val latestProfileSession: DiagnosticScanSession?,
    val runningSession: DiagnosticScanSession? = null,
    val activeScanPathMode: ScanPathMode?,
    val latestReportResults: List<DiagnosticsProbeResultUiModel>,
    val latestResolverRecommendation: DiagnosticsResolverRecommendationUiModel?,
    val latestStrategyProbeReport: DiagnosticsStrategyProbeReportUiModel?,
    val progress: ScanProgress?,
    val rawArgsEnabled: Boolean,
    val serviceStatus: AppStatus,
    val serviceMode: Mode = Mode.VPN,
    val autoResumeAfterRawScan: Boolean = false,
    val scanStartedAt: Long?,
    val completedProbes: List<CompletedProbeUiModel> = emptyList(),
    val candidateTimeline: List<StrategyCandidateTimelineEntryUiModel> = emptyList(),
    val dnsBaselineStatus: DnsBaselineStatus? = null,
    val dpiFailureClass: DpiFailureClass? = null,
    val networkContext: ScanNetworkContextUiModel? = null,
    val vpnPermissionDisabled: Boolean = false,
    val hiddenProbeConflictDialog: HiddenProbeConflictDialogState? = null,
    val sensitiveProfileConsentDialog: SensitiveProfileConsentDialogState? = null,
    val queuedManualScanRequest: QueuedManualScanRequest? = null,
)

/** False while a profile that takes user-entered targets has missing or invalid input. */
private fun BuildScanUiModelParams.manualInputValid(
    profileId: String?,
    matrixInputValid: Boolean,
): Boolean =
    when (profileId) {
        SelectiveMatrixProfileId -> matrixInputValid
        TlsHopComparisonProfileId -> tlsHopComparisonInput.isValid()
        QuicVersionMatrixProfileId -> quicVersionMatrixInput.isValid()
        VerifiedDownloadProfileId -> verifiedDownloadInput.isValid()
        VerifiedUploadProfileId -> verifiedUploadInput.isValid()
        EchTransferComparisonProfileId -> transferComparisonInput.isValidForEch()
        Http3TransferComparisonProfileId -> transferComparisonInput.isValidForHttp3()
        TransferVolumeComparisonProfileId -> volumeComparisonInput.isValid()
        else -> true
    }

internal fun DiagnosticsUiFactorySupport.buildScanUiModel(params: BuildScanUiModelParams): DiagnosticsScanUiModel {
    val selectedProfile = params.activeProfile?.let(::toProfileOptionUiModel)
    val strategyProbeSelected = selectedProfile?.isStrategyProbe == true
    val serviceRunning = params.serviceStatus == AppStatus.Running
    val matrixInputValid = parseSelectiveMatrixHosts(params.selectiveMatrixHostsInput) != null
    val inputAllowed = params.manualInputValid(selectedProfile?.id, matrixInputValid)
    val runRawEnabled = params.progress == null && !(strategyProbeSelected && params.rawArgsEnabled) && inputAllowed
    val rawPathOnly = selectedProfile?.isRawPathOnly == true
    val runInPathEnabled = params.progress == null && !rawPathOnly && serviceRunning && inputAllowed
    val workflowRestriction = buildWorkflowRestriction(params, selectedProfile, strategyProbeSelected)
    val workflowLabel = buildWorkflowLabel(selectedProfile)
    val runRawHint = buildRawScanHint(strategyProbeSelected, workflowLabel, params.autoResumeAfterRawScan)
    val runInPathHint = buildInPathHint(params, strategyProbeSelected, rawPathOnly, workflowLabel)
    val remediationLadder =
        buildScanRemediationLadder(
            selectedProfile = selectedProfile,
            workflowRestriction = workflowRestriction,
            resolverRecommendation = params.latestResolverRecommendation,
            strategyProbeReport = params.latestStrategyProbeReport,
            latestSession = params.latestProfileSession?.let(::toSessionRowUiModel),
        )
    val activeProgress = buildActiveScanProgress(params, selectedProfile)
    val latestReport = params.latestProfileSession?.report

    return DiagnosticsScanUiModel(
        selectiveMatrixHostsInput = params.selectiveMatrixHostsInput,
        selectiveMatrixInputValid = matrixInputValid,
        tlsHopComparisonInput = params.tlsHopComparisonInput,
        quicVersionMatrixInput = params.quicVersionMatrixInput,
        verifiedDownloadInput = params.verifiedDownloadInput,
        verifiedUploadInput = params.verifiedUploadInput,
        transferComparisonInput = params.transferComparisonInput,
        volumeComparisonInput = params.volumeComparisonInput,
        selectiveMatrixTargets = params.activeProfileRequest.matrixTargetRows(),
        profiles = params.profiles.map(::toProfileOptionUiModel).toImmutableList(),
        selectedProfileId = params.activeProfile?.id,
        selectedProfile = selectedProfile,
        activePathMode = displayedPathMode(params),
        activeProgress = activeProgress,
        latestSession = params.latestProfileSession?.let(::toSessionRowUiModel),
        diagnoses =
            latestReport
                ?.diagnoses
                .orEmpty()
                .map(::toDiagnosisUiModel)
                .toImmutableList(),
        latestResults = params.latestReportResults.toImmutableList(),
        selectedProfileScopeLabel = toScopeLabel(params.activeProfileRequest, params.rawArgsEnabled),
        runRawEnabled = runRawEnabled,
        runInPathEnabled = runInPathEnabled,
        runRawHint = runRawHint,
        runInPathHint = runInPathHint,
        policyNoticeMessage =
            if (params.omittedProfileCount > 0) {
                context.getString(R.string.diagnostics_scan_policy_notice)
            } else {
                null
            },
        workflowRestriction = workflowRestriction,
        remediationLadder = remediationLadder,
        workflowPresentation =
            selectedProfile?.let { profile ->
                buildWorkflowPresentation(
                    profile = profile,
                    scanIsBusy = params.progress != null,
                    runRawEnabled = runRawEnabled,
                    strategyProbeSelected = strategyProbeSelected,
                    strategyProbeReport = params.latestStrategyProbeReport,
                    workflowRestriction = workflowRestriction,
                )
            },
        resolverRecommendation = params.latestResolverRecommendation,
        strategyProbeReport = params.latestStrategyProbeReport,
        hiddenProbeConflictDialog = params.hiddenProbeConflictDialog,
        sensitiveProfileConsentDialog = params.sensitiveProfileConsentDialog,
        queuedManualScanRequest = params.queuedManualScanRequest,
        isBusy = params.progress != null,
    )
}

private fun DiagnosticsUiFactorySupport.displayedPathMode(params: BuildScanUiModelParams): ScanPathMode =
    params.runningSession?.pathMode?.let(::parsePathMode)
        ?: params.activeScanPathMode
        ?: params.latestProfileSession?.pathMode?.let(::parsePathMode)
        ?: ScanPathMode.RAW_PATH

private fun DiagnosticsUiFactorySupport.buildRawScanHint(
    strategyProbeSelected: Boolean,
    workflowLabel: String,
    autoResumeAfterRawScan: Boolean,
): String =
    listOfNotNull(
        context.getString(R.string.diagnostics_scope_direct_description),
        if (strategyProbeSelected) {
            context.getString(R.string.diagnostics_scan_raw_path_format, workflowLabel)
        } else {
            null
        },
        context.getString(
            if (autoResumeAfterRawScan) {
                R.string.diagnostics_scope_resume_enabled
            } else {
                R.string.diagnostics_scope_resume_disabled
            },
        ),
    ).joinToString(" ")

private fun DiagnosticsUiFactorySupport.buildActiveScanProgress(
    params: BuildScanUiModelParams,
    selectedProfile: DiagnosticsProfileOptionUiModel?,
): DiagnosticsProgressUiModel? =
    params.progress?.let { progress ->
        toProgressUiModel(
            progress = progress,
            scanKind = selectedProfile?.kind ?: ScanKind.CONNECTIVITY,
            isFullAudit = selectedProfile?.isFullAudit == true,
            scanStartedAt = params.runningSession?.startedAt ?: params.scanStartedAt ?: 0L,
            completedProbes = params.completedProbes,
            candidateTimeline = params.candidateTimeline,
            dnsBaselineStatus = params.dnsBaselineStatus,
            dpiFailureClass = params.dpiFailureClass,
            networkContext = params.networkContext,
        )
    }

private fun DiagnosticsProfileProjection?.matrixTargetRows() =
    this
        ?.selectiveMatrix
        ?.targets
        .orEmpty()
        .map { target ->
            SelectiveMatrixTargetUiModel(
                label = target.label,
                url = target.url,
                cohort = target.cohort,
                infrastructure = target.infrastructureGroup,
                source = target.sourceUrl,
                sourceDate = target.sourceDate,
                verifiedAt = target.lastVerifiedAt.verifiedMatrixTimestamp(),
            )
        }.toImmutableList()

private fun DiagnosticsUiFactorySupport.buildInPathHint(
    params: BuildScanUiModelParams,
    strategyProbeSelected: Boolean,
    rawPathOnly: Boolean,
    workflowLabel: String,
): String? =
    when {
        strategyProbeSelected -> context.getString(R.string.diagnostics_scan_raw_only_format, workflowLabel)
        rawPathOnly -> null
        params.serviceStatus == AppStatus.Blocked -> context.getString(ServiceR.string.vpn_traffic_blocked)
        params.serviceStatus == AppStatus.Reconnecting -> context.getString(R.string.diagnostics_scope_reconnecting)
        params.serviceStatus != AppStatus.Running -> context.getString(R.string.diagnostics_scan_in_path_service_halted)
        params.serviceMode == Mode.VPN -> context.getString(R.string.diagnostics_scope_active_vpn_description)
        else -> context.getString(R.string.diagnostics_scope_active_proxy_description)
    }
