package com.poyka.ripdpi.ui.feature.connection.config

import com.poyka.ripdpi.data.RelayPresetSuggestion
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityRecord
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.RelayPresetSuggestionUiState
import com.poyka.ripdpi.data.status.FailureClass as RuntimeFailureClass

internal fun RelayPresetSuggestion?.toUiState(draft: ConnectionDraft): RelayPresetSuggestionUiState? =
    this
        ?.takeUnless { draft.relayPresetId == it.preset.id }
        ?.let { suggestion ->
            RelayPresetSuggestionUiState(
                presetId = suggestion.preset.id,
                title = suggestion.preset.title,
                reason = suggestion.reason,
            )
        }

internal fun resolveRelayPresetSuggestion(
    heuristicSuggestion: RelayPresetSuggestion?,
    serviceTelemetry: ServiceTelemetrySnapshot,
    capabilityRecords: List<ServerCapabilityRecord> = emptyList(),
    transportRemediation: TransportRemediationKind? = null,
): RelayPresetSuggestion? {
    val suggestion = heuristicSuggestion ?: return null
    val transportReason = transportRemediation?.toRelayPresetReason()
    val evidence = relayPresetEvidenceReason(serviceTelemetry)
    return when {
        transportReason != null -> suggestion.copy(reason = transportReason)
        evidence != null -> suggestion.copy(reason = evidence)
        capabilityRecords.isNotEmpty() -> suggestion
        else -> null
    }
}

internal fun ServiceTelemetrySnapshot.hasWhitelistPressureEvidence(): Boolean =
    recentPressureTexts().any { text ->
        text.contains("whitelist_sni") ||
            text.contains("transport_vpn") ||
            text.contains("fingerprint policy") ||
            text.contains("split tunnel")
    } ||
        runtimeFieldTelemetry.failureClass == RuntimeFailureClass.FingerprintPolicy

internal fun ServiceTelemetrySnapshot.hasRelayOrWarpDegradation(): Boolean =
    relayTelemetry.isDegradedControlPlane() ||
        warpTelemetry.isDegradedControlPlane() ||
        runtimeFieldTelemetry.failureClass in
        setOf(
            RuntimeFailureClass.TlsInterference,
            RuntimeFailureClass.Timeout,
            RuntimeFailureClass.ResetAbort,
            RuntimeFailureClass.WarpEndpoint,
            RuntimeFailureClass.FingerprintPolicy,
        )

private fun ServiceTelemetrySnapshot.recentPressureTexts(): List<String> =
    listOf(
        proxyTelemetry.lastFailureClass,
        proxyTelemetry.lastError,
        relayTelemetry.lastFailureClass,
        relayTelemetry.lastError,
        warpTelemetry.lastFailureClass,
        warpTelemetry.lastError,
    ).mapNotNull { value ->
        value?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
    }
