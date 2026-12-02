package com.poyka.ripdpi.ui.feature.connection.config

import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.status.AppStatus

internal fun relayPresetEvidenceReason(serviceTelemetry: ServiceTelemetrySnapshot): String? =
    when {
        serviceTelemetry.status != AppStatus.Running -> {
            null
        }

        serviceTelemetry.hasWhitelistPressureEvidence() -> {
            "Recent runtime diagnostics show whitelist-style routing pressure on this cellular network. " +
                "Use the Russian mobile relay preset to keep domestic traffic direct while shifting " +
                "foreign relay paths."
        }

        serviceTelemetry.hasRelayOrWarpDegradation() -> {
            "Recent relay or WARP control-plane telemetry is degraded on this cellular network. " +
                "Use the Russian mobile relay preset before foreign relay reachability collapses."
        }

        else -> {
            null
        }
    }
