package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy

internal fun selectActiveConnectionPolicy(
    serviceMode: Mode,
    activePolicies: Map<Mode, DiagnosticActiveConnectionPolicy>,
): DiagnosticActiveConnectionPolicy? =
    activePolicies[serviceMode]
        ?: activePolicies.values.maxByOrNull(DiagnosticActiveConnectionPolicy::appliedAt)
