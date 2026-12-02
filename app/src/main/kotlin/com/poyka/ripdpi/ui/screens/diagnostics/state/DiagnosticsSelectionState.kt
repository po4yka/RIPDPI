package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedTransferComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadInput
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail

internal data class SelectionState(
    val selectedSectionRequest: DiagnosticsSection = DiagnosticsSection.Dashboard,
    val selectedProfileId: String? = null,
    val selectiveMatrixHostsInput: String = "",
    val tlsHopComparisonInput: TlsHopComparisonConfig = TlsHopComparisonConfig(),
    val quicVersionMatrixInput: QuicVersionMatrixConfig = QuicVersionMatrixConfig(),
    val verifiedDownloadInput: VerifiedDownloadInput = VerifiedDownloadInput(),
    val verifiedUploadInput: VerifiedUploadInput = VerifiedUploadInput(),
    val transferComparisonInput: VerifiedTransferComparisonInput = VerifiedTransferComparisonInput(),
    val volumeComparisonInput: TransferVolumeComparisonInput = TransferVolumeComparisonInput(),
    val selectedApproachMode: DiagnosticsApproachMode = DiagnosticsApproachMode.Profiles,
    val selectedApproachDetail: BypassApproachDetail? = null,
    val selectedProbe: DiagnosticsProbeResultUiModel? = null,
    val selectedEventId: String? = null,
    val selectedStrategyProbeCandidate: DiagnosticsStrategyProbeCandidateDetailUiModel? = null,
)

internal data class FilterState(
    val sessionSearch: String = "",
    val eventSourceFilter: String? = null,
    val eventSeverityFilter: String? = null,
    val eventSearch: String = "",
    val eventAutoScroll: Boolean = true,
)

internal data class SessionDetailState(
    val selectedSessionDetail: DiagnosticSessionDetail? = null,
    val sensitiveSessionDetailsVisible: Boolean = false,
)
