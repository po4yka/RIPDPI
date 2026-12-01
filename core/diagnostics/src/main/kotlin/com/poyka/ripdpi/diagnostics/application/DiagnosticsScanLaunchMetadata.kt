package com.poyka.ripdpi.diagnostics.application

import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsScanOrigin
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchTrigger
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanTriggerType

internal fun DiagnosticsScanOrigin.toLaunchOrigin(): DiagnosticsScanLaunchOrigin =
    when (this) {
        DiagnosticsScanOrigin.USER_INITIATED -> DiagnosticsScanLaunchOrigin.USER_INITIATED
        DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND -> DiagnosticsScanLaunchOrigin.AUTOMATIC_BACKGROUND
        DiagnosticsScanOrigin.DNS_CORRECTED_REPROBE -> DiagnosticsScanLaunchOrigin.DNS_CORRECTED_REPROBE
    }

internal fun PolicyHandoverEvent.toLaunchTrigger(): DiagnosticsScanLaunchTrigger =
    DiagnosticsScanLaunchTrigger(
        type = DiagnosticsScanTriggerType.POLICY_HANDOVER,
        classification = classification,
        occurredAt = occurredAt,
        previousFingerprintHash = previousFingerprintHash,
        currentFingerprintHash = currentFingerprintHash,
    )
