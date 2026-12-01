package com.poyka.ripdpi.diagnostics.queries

import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsCapabilityEvidence

data class DiagnosticSessionDetail(
    val session: DiagnosticScanSession,
    val results: List<ProbeResult>,
    val snapshots: List<DiagnosticNetworkSnapshot>,
    val events: List<DiagnosticEvent>,
    val context: DiagnosticContextSnapshot?,
    val capabilityEvidence: List<DiagnosticsCapabilityEvidence> = emptyList(),
)
