package com.poyka.ripdpi.diagnostics.export.runtime

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.profile.xray.XrayProviderProbeReport
import com.poyka.ripdpi.data.profile.xray.XrayProviderTelemetrySummaries

internal fun ServiceStateStore.currentXrayExportContext(): String? =
    telemetry.value.xrayProviderSnapshot?.let { snapshot ->
        "Current provider at export time (not historical scan evidence):\n" +
            XrayProviderTelemetrySummaries.export(XrayProviderProbeReport(snapshot))
    }
