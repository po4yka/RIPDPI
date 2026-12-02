package com.poyka.ripdpi.ui.feature.settings

import com.poyka.ripdpi.data.ServiceTelemetrySnapshot

internal fun dhtMitigationSuggestionBody(serviceTelemetry: ServiceTelemetrySnapshot): String {
    val dhtCorrelationReason = serviceTelemetry.runtimeFieldTelemetry.dhtTriggerCorrelationReason
    return when {
        dhtCorrelationReason != null -> {
            "$dhtCorrelationReason Enable DHT trigger mitigation so known trigger CIDRs do not keep " +
                "destabilizing relay or WARP paths."
        }

        serviceTelemetry.hasRecentRoutingPressure() -> {
            "Recent runtime failures suggest control-plane instability while split routing is active. " +
                "Known DHT trigger CIDRs can destabilize WARP, relay, or control-plane paths on mobile networks."
        }

        else -> {
            "Split-routing protection is active, but DHT mitigation is still off. Known trigger CIDRs can " +
                "destabilize WARP, relay, or control-plane paths on mobile networks."
        }
    }
}

internal fun ServiceTelemetrySnapshot.hasRecentRoutingPressure(): Boolean =
    runtimeFieldTelemetry.dhtTriggerCorrelationActive ||
        listOf(proxyTelemetry, relayTelemetry, warpTelemetry).any { telemetry ->
            telemetry.lastFailureClass?.isNotBlank() == true || telemetry.lastError?.isNotBlank() == true
        }
