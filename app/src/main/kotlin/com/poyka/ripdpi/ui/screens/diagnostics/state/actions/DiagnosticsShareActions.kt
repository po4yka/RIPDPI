package com.poyka.ripdpi.ui.screens.diagnostics.state.actions

import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveReason
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest
import com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportPreparation
import com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportPurpose
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEffect

internal class DiagnosticsShareActions(
    private val mutations: DiagnosticsMutationRunner,
) {
    fun shareSummary(sessionId: String? = null) = request(sessionId, DiagnosticsExportPurpose.ShareSummary)

    fun shareArchive(sessionId: String? = null) = request(sessionId, DiagnosticsExportPurpose.ShareArchive)

    fun saveArchive(sessionId: String? = null) = request(sessionId, DiagnosticsExportPurpose.SaveArchive)

    private fun request(
        sessionId: String?,
        purpose: DiagnosticsExportPurpose,
    ) {
        mutations.launch {
            val targetId = sessionId ?: currentUiState().share.targetSessionId
            emit(
                DiagnosticsEffect.PrepareExportRequested(
                    DiagnosticsExportPreparation.Archive(
                        request =
                            DiagnosticsArchiveRequest(
                                requestedSessionId = targetId,
                                reason =
                                    if (purpose == DiagnosticsExportPurpose.SaveArchive) {
                                        DiagnosticsArchiveReason.SAVE_ARCHIVE
                                    } else {
                                        DiagnosticsArchiveReason.SHARE_ARCHIVE
                                    },
                                requestedAt = mutations.clock.wallMillis(),
                            ),
                        purpose = purpose,
                    ),
                ),
            )
        }
    }
}
