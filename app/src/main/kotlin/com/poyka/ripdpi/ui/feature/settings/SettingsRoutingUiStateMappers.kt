package com.poyka.ripdpi.ui.feature.settings

import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.status.blocksTrafficOnEngineFailure
import com.poyka.ripdpi.data.strategy.DhtMitigationModeOff
import com.poyka.ripdpi.data.strategy.effectiveAppRoutingEnabledPresetIds
import com.poyka.ripdpi.data.strategy.normalizeAppRoutingPolicyMode
import com.poyka.ripdpi.data.strategy.normalizeDhtMitigationMode
import com.poyka.ripdpi.data.strategy.normalizeHostAutolearnMaxHosts
import com.poyka.ripdpi.data.strategy.normalizeHostAutolearnPenaltyTtlHours
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.routing.app.RoutingProtectionCatalogSnapshot
import kotlinx.collections.immutable.toImmutableList

internal data class SettingsRuntimeInputs(
    val service: ServiceTelemetrySnapshot = ServiceTelemetrySnapshot(),
    val catalog: RoutingProtectionCatalogSnapshot = RoutingProtectionCatalogSnapshot(),
    val hostAutolearnStorePresent: Boolean = false,
    val rememberedNetworkCount: Int = 0,
    val runtimeOverrideRememberedPolicy: Boolean = false,
)

internal fun AppSettings.buildAutolearnUiState(runtime: SettingsRuntimeInputs): HostAutolearnUiState {
    val proxyTelemetry = runtime.service.proxyTelemetry
    return HostAutolearnUiState(
        hostAutolearnEnabled = hostAutolearnEnabled,
        hostAutolearnPenaltyTtlHours = normalizeHostAutolearnPenaltyTtlHours(hostAutolearnPenaltyTtlHours),
        hostAutolearnMaxHosts = normalizeHostAutolearnMaxHosts(hostAutolearnMaxHosts),
        networkStrategyMemoryEnabled = networkStrategyMemoryEnabled,
        wsTunnelMode = wsTunnelMode.ifEmpty { if (wsTunnelEnabled) "always" else "off" },
        wsTunnelInsecureSniActive = hasActiveInsecureWsTunnelSni(),
        wsTunnelWorkerUrl = wsTunnelWorkerUrl,
        wsTunnelWorkerCredentialRef = wsTunnelWorkerCredentialRef,
        rememberedNetworkCount = runtime.rememberedNetworkCount,
        hostAutolearnRuntimeEnabled = proxyTelemetry.autolearnEnabled,
        hostAutolearnStorePresent = runtime.hostAutolearnStorePresent,
        hostAutolearnLearnedHostCount = proxyTelemetry.learnedHostCount,
        hostAutolearnPenalizedHostCount = proxyTelemetry.penalizedHostCount,
        hostAutolearnBlockedHostCount = proxyTelemetry.blockedHostCount,
        hostAutolearnLastBlockSignal = proxyTelemetry.lastBlockSignal,
        hostAutolearnLastBlockProvider = proxyTelemetry.lastBlockProvider,
        hostAutolearnLastHost = proxyTelemetry.lastAutolearnHost,
        hostAutolearnLastGroup = proxyTelemetry.lastAutolearnGroup,
        hostAutolearnLastAction = proxyTelemetry.lastAutolearnAction,
    )
}

internal fun AppSettings.buildTrafficPolicyUiState(runtime: SettingsRuntimeInputs): TrafficPolicyUiState {
    val snapshot = runtime.catalog
    val enabledPresetIds = effectiveAppRoutingEnabledPresetIds().toSet()
    val presets =
        snapshot.presets.map { preset ->
            val confirmedCount = snapshot.detectedApps.count { it.presetId == preset.id && it.vpnDetection }
            RoutingProtectionPresetUiState(
                id = preset.id,
                title = preset.title,
                enabled = preset.id in enabledPresetIds,
                matchedPackages = preset.matchedPackages.toImmutableList(),
                detectionMethod = preset.detectionMethod,
                fixCoverage = preset.fixCoverage,
                limitations = preset.limitations,
                confirmedDetectorCount = confirmedCount,
            )
        }
    val suggestions = buildRoutingProtectionSuggestions(presets, snapshot, runtime.service)
    return TrafficPolicyUiState(
        policyMode = normalizeAppRoutingPolicyMode(appRoutingPolicyMode),
        enabledPresetIds = enabledPresetIds.toList().sorted().toImmutableList(),
        antiCorrelationEnabled = antiCorrelationEnabled,
        dhtMitigationMode = normalizeDhtMitigationMode(dhtMitigationMode),
        fullTunnelMode = fullTunnelMode,
        webrtcProtectionEnabled = webrtcProtectionEnabled,
        blockTrafficOnEngineFailure = blocksTrafficOnEngineFailure(),
        presets = presets.toImmutableList(),
        detectedApps =
            snapshot.detectedApps
                .map { app ->
                    RoutingProtectionDetectedAppUiState(
                        packageName = app.packageName,
                        presetTitle = app.presetTitle,
                        detectionMethod = app.detectionMethod,
                        fixCoverage = app.fixCoverage,
                        vpnDetection = app.vpnDetection,
                        severity = app.severity,
                    )
                }.toImmutableList(),
        suggestions = suggestions.toImmutableList(),
    )
}

private const val FullTunnelSuggestionDetectedAppsThreshold = 3

private fun AppSettings.buildRoutingProtectionSuggestions(
    presets: List<RoutingProtectionPresetUiState>,
    snapshot: RoutingProtectionCatalogSnapshot,
    serviceTelemetry: ServiceTelemetrySnapshot,
): List<RoutingProtectionSuggestionUiState> =
    buildList {
        if (!fullTunnelMode && presets.any { it.matchedPackages.isNotEmpty() && !it.enabled }) {
            add(
                RoutingProtectionSuggestionUiState(
                    id = "exact_app_routing",
                    title = "Suggest app routing presets",
                    body =
                        "Whitelist-sensitive apps are installed. Enable direct routing for the matched presets " +
                            "instead of assuming split tunneling stays hidden.",
                ),
            )
        }
        if (!fullTunnelMode && snapshot.detectedApps.size >= FullTunnelSuggestionDetectedAppsThreshold) {
            add(
                RoutingProtectionSuggestionUiState(
                    id = "full_tunnel",
                    title = "Suggest full tunnel mode",
                    body =
                        "Several risky apps are installed. Full tunnel mode removes per-app routing differences " +
                            "when exact exclusions are not enough.",
                ),
            )
        }
        if (!fullTunnelMode && !antiCorrelationEnabled && snapshot.detectedApps.isNotEmpty()) {
            add(
                RoutingProtectionSuggestionUiState(
                    id = "anti_correlation",
                    title = "Suggest anti-correlation mode",
                    body =
                        "Anti-correlation keeps domestic destinations direct while forcing CDN-heavy paths " +
                            "through VPN or relay. It is meant for mobile whitelist pressure, not generic " +
                            "split tunneling.",
                ),
            )
        }
        if (shouldSuggestDhtMitigation(presets, serviceTelemetry)) {
            add(
                RoutingProtectionSuggestionUiState(
                    id = "dht_mitigation",
                    title = "Suggest DHT trigger mitigation",
                    body = dhtMitigationSuggestionBody(serviceTelemetry),
                    bodyVariant =
                        when {
                            serviceTelemetry.runtimeFieldTelemetry.dhtTriggerCorrelationReason != null -> "correlated"
                            serviceTelemetry.hasRecentRoutingPressure() -> "runtime_pressure"
                            else -> "active"
                        },
                    evidenceDetail = serviceTelemetry.runtimeFieldTelemetry.dhtTriggerCorrelationReason,
                    correlationDestination = serviceTelemetry.tunnelTelemetry.lastDhtTriggerEndpoint,
                    correlationFailureClass = serviceTelemetry.runtimeFieldTelemetry.failureClass,
                ),
            )
        }
    }

private fun AppSettings.shouldSuggestDhtMitigation(
    presets: List<RoutingProtectionPresetUiState>,
    serviceTelemetry: ServiceTelemetrySnapshot,
): Boolean =
    !fullTunnelMode &&
        normalizeDhtMitigationMode(dhtMitigationMode) == DhtMitigationModeOff &&
        (presets.any { it.enabled } || antiCorrelationEnabled || serviceTelemetry.hasRecentRoutingPressure())
