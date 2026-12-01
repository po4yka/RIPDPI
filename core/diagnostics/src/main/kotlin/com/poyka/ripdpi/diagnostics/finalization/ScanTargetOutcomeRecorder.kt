package com.poyka.ripdpi.diagnostics.finalization

import com.poyka.ripdpi.diagnostics.ScanReport
import com.poyka.ripdpi.proto.AppSettings

interface ScanTargetOutcomeRecorder {
    fun record(
        fingerprint: String,
        report: ScanReport,
        settings: AppSettings,
    )
}
