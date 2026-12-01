package com.poyka.ripdpi.diagnostics.finalization

import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.proto.AppSettings

internal interface ScanTargetOutcomeRecorder {
    fun record(
        fingerprint: String,
        report: ScanReport,
        settings: AppSettings,
    )
}
