package com.poyka.ripdpi.ui.screens.diagnostics.state.actions

import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.evidence.transfer.EchTransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.Http3TransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadProfileId
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixProfileId
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonProfileId
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsScanUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.SelectiveMatrixProfileId
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.parseSelectiveMatrixHosts

/** User-entered targets for a manual scan; [overrides] is null for profiles that take no input. */
internal data class ManualScanTargets(
    val overrides: DiagnosticsScanTargetOverrides?,
)

/** Null when the profile needs user input that is missing or invalid. */
internal fun DiagnosticsScanUiModel.manualScanTargets(profileId: String?): ManualScanTargets? =
    when (profileId) {
        SelectiveMatrixProfileId -> {
            parseSelectiveMatrixHosts(selectiveMatrixHostsInput)
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(selectiveMatrixHosts = it)) }
        }

        TlsHopComparisonProfileId -> {
            tlsHopComparisonInput
                .takeIf { it.isValid() }
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(tlsHopComparison = it)) }
        }

        QuicVersionMatrixProfileId -> {
            quicVersionMatrixInput
                .takeIf { it.isValid() }
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(quicVersionMatrix = it)) }
        }

        VerifiedDownloadProfileId -> {
            verifiedDownloadInput
                .takeIf { it.isValid() }
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(verifiedDownload = it)) }
        }

        VerifiedUploadProfileId -> {
            verifiedUploadInput
                .takeIf { it.isValid() }
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(verifiedUpload = it)) }
        }

        EchTransferComparisonProfileId -> {
            transferComparisonInput
                .takeIf { it.isValidForEch() }
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(echComparison = it)) }
        }

        Http3TransferComparisonProfileId -> {
            transferComparisonInput
                .takeIf { it.isValidForHttp3() }
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(http3Comparison = it)) }
        }

        TransferVolumeComparisonProfileId -> {
            volumeComparisonInput
                .takeIf { it.isValid() }
                ?.let { ManualScanTargets(DiagnosticsScanTargetOverrides(volumeComparison = it)) }
        }

        else -> {
            ManualScanTargets(null)
        }
    }
