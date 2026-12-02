package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsRememberedPolicy
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedTransferComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadInput
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.ui.feature.diagnostics.model.ArchiveActionState
import com.poyka.ripdpi.ui.feature.diagnostics.model.CompletedProbeUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachMode
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeCandidateDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DnsBaselineStatus
import com.poyka.ripdpi.ui.feature.diagnostics.model.DpiFailureClass
import com.poyka.ripdpi.ui.feature.diagnostics.model.HiddenProbeConflictDialogState
import com.poyka.ripdpi.ui.feature.diagnostics.model.QueuedManualScanRequest
import com.poyka.ripdpi.ui.feature.diagnostics.model.SensitiveProfileConsentDialogState
import com.poyka.ripdpi.ui.feature.diagnostics.model.StrategyCandidateTimelineEntryUiModel

internal data class DiagnosticsUiStateInput(
    val profiles: List<DiagnosticProfile>,
    val settings: AppSettings,
    val progress: ScanProgress?,
    val sessions: List<DiagnosticScanSession>,
    val approachStats: List<BypassApproachSummary>,
    val snapshots: List<DiagnosticNetworkSnapshot>,
    val contexts: List<DiagnosticContextSnapshot>,
    val currentTelemetry: DiagnosticTelemetrySample?,
    val telemetry: List<DiagnosticTelemetrySample>,
    val nativeEvents: List<DiagnosticEvent>,
    val activeConnectionSession: DiagnosticConnectionSession?,
    val liveSnapshots: List<DiagnosticNetworkSnapshot>,
    val liveContexts: List<DiagnosticContextSnapshot>,
    val liveTelemetry: List<DiagnosticTelemetrySample>,
    val liveNativeEvents: List<DiagnosticEvent>,
    val exports: List<DiagnosticExportRecord>,
    val rememberedPolicies: List<DiagnosticsRememberedPolicy>,
    val activeConnectionPolicy: DiagnosticActiveConnectionPolicy?,
    val serviceStatus: AppStatus,
    val serviceMode: com.poyka.ripdpi.data.status.Mode = com.poyka.ripdpi.data.status.Mode.VPN,
    /** `NetworkFingerprint.scopeKey()` of the current network; null when unknown. */
    val currentNetworkScopeKey: String? = null,
    val selectedSectionRequest: DiagnosticsSection,
    val selectedProfileId: String?,
    val selectiveMatrixHostsInput: String = "",
    val tlsHopComparisonInput: TlsHopComparisonConfig = TlsHopComparisonConfig(),
    val quicVersionMatrixInput: QuicVersionMatrixConfig = QuicVersionMatrixConfig(),
    val verifiedDownloadInput: VerifiedDownloadInput = VerifiedDownloadInput(),
    val verifiedUploadInput: VerifiedUploadInput = VerifiedUploadInput(),
    val transferComparisonInput: VerifiedTransferComparisonInput = VerifiedTransferComparisonInput(),
    val volumeComparisonInput: TransferVolumeComparisonInput = TransferVolumeComparisonInput(),
    val selectedApproachMode: DiagnosticsApproachMode,
    val selectedProbe: DiagnosticsProbeResultUiModel?,
    val selectedEventId: String?,
    val sessionSearch: String,
    val eventSource: String?,
    val eventSeverity: String?,
    val eventSearch: String,
    val eventAutoScroll: Boolean,
    val selectedSessionDetail: DiagnosticsSessionDetailUiModel?,
    val selectedStrategyProbeCandidate: DiagnosticsStrategyProbeCandidateDetailUiModel?,
    val selectedApproachDetail: DiagnosticsApproachDetailUiModel?,
    val sensitiveSessionDetailsVisible: Boolean,
    val archiveActionState: ArchiveActionState,
    val scanStartedAt: Long?,
    val activeScanPathMode: ScanPathMode?,
    val completedProbes: List<CompletedProbeUiModel> = emptyList(),
    val candidateTimeline: List<StrategyCandidateTimelineEntryUiModel> = emptyList(),
    val dnsBaselineStatus: DnsBaselineStatus? = null,
    val dpiFailureClass: DpiFailureClass? = null,
    val hiddenProbeConflictDialog: HiddenProbeConflictDialogState? = null,
    val sensitiveProfileConsentDialog: SensitiveProfileConsentDialogState? = null,
    val queuedManualScanRequest: QueuedManualScanRequest? = null,
)
