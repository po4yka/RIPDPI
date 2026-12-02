package com.poyka.ripdpi.settings.state

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.blocksTrafficOnEngineFailure
import com.poyka.ripdpi.data.strategy.DefaultAppRoutingRussianPresetId
import com.poyka.ripdpi.data.strategy.effectiveAppRoutingEnabledPresetIds
import com.poyka.ripdpi.diagnostics.model.network.SystemPrivateDnsStatus
import com.poyka.ripdpi.platform.launcher.LauncherIconManager
import com.poyka.ripdpi.platform.rawPacketOperationsEnabled
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.routing.app.RoutingProtectionCatalogSnapshot
import com.poyka.ripdpi.ui.state.SettingsUiState

internal fun AppSettings.toUiState(
    isHydrated: Boolean = true,
    serviceStatus: AppStatus = AppStatus.Halted,
    proxyTelemetry: NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "proxy"),
    serviceTelemetry: ServiceTelemetrySnapshot = ServiceTelemetrySnapshot(),
    hostAutolearnStorePresent: Boolean = false,
    rememberedNetworkCount: Int = 0,
    runtimeOverrideRememberedPolicy: Boolean = false,
    biometricAvailability: Int = androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS,
    routingProtectionSnapshot: RoutingProtectionCatalogSnapshot = RoutingProtectionCatalogSnapshot(),
    suggestedWarpAmneziaPresetId: String = "",
    suggestedWarpAmneziaPresetLabel: String = "",
    seqovlSupported: Boolean = false,
    systemPrivateDnsStatus: SystemPrivateDnsStatus = SystemPrivateDnsStatus.UNKNOWN,
): SettingsUiState {
    val normalizedMode = ripdpiMode.ifEmpty { "vpn" }
    val chain = analyzeChainFlags()
    val isVpn = normalizedMode == "vpn"

    return SettingsUiState(
        settings = this,
        appTheme = appTheme.ifEmpty { "system" },
        hapticFeedbackDisabled = hapticFeedbackDisabled,
        dynamicColorEnabled = dynamicColorEnabled,
        uiPersona = uiPersona.ifEmpty { "simple" },
        appIconVariant = LauncherIconManager.normalizeIconKey(appIconVariant),
        themedAppIconEnabled =
            LauncherIconManager.normalizeIconStyle(appIconStyle) == LauncherIconManager.ThemedIconStyle,
        ripdpiMode = normalizedMode,
        dns = buildDnsUiState(activeDnsSettings(), systemPrivateDnsStatus),
        ipv6Enable = ipv6Enable,
        enableCmdSettings = enableCmdSettings,
        cmdArgs = cmdArgs,
        proxy = buildProxyUiState(),
        desync = buildDesyncUiState(chain),
        fake = buildFakeUiState(),
        desyncHttp = desyncHttp,
        desyncHttps = desyncHttps,
        desyncUdp = desyncUdp,
        hostsMode = hostsMode.ifEmpty { "disable" },
        hostsBlacklist = hostsBlacklist,
        hostsWhitelist = hostsWhitelist,
        tlsPrelude = buildTlsPreludeUiState(chain),
        quic = buildQuicUiState(),
        detectionResistance = buildDetectionResistanceUiState(),
        warp = buildWarpUiState(suggestedWarpAmneziaPresetId, suggestedWarpAmneziaPresetLabel),
        routingProtection = buildRoutingProtectionUiState(routingProtectionSnapshot, serviceTelemetry),
        autolearn = buildAutolearnUiState(proxyTelemetry, hostAutolearnStorePresent, rememberedNetworkCount),
        adaptiveFallback = buildAdaptiveFallbackUiState(proxyTelemetry, runtimeOverrideRememberedPolicy),
        httpParser = buildHttpParserUiState(),
        onboardingComplete = onboardingComplete,
        webrtcProtectionEnabled = webrtcProtectionEnabled,
        excludeRussianAppsEnabled =
            effectiveAppRoutingEnabledPresetIds().contains(DefaultAppRoutingRussianPresetId),
        fullTunnelMode = fullTunnelMode,
        blockTrafficOnEngineFailure = blocksTrafficOnEngineFailure(),
        startOnBootEnabled = startOnBoot,
        biometricEnabled = biometricEnabled,
        biometricAvailability = biometricAvailability,
        backupPinHash = backupPin,
        diagnosticsMonitorEnabled = diagnosticsMonitorEnabled,
        diagnosticsSampleIntervalSeconds =
            diagnosticsSampleIntervalSeconds
                .takeIf { it > 0 }
                ?: AppSettingsSerializer.defaultValue.diagnosticsSampleIntervalSeconds,
        diagnosticsHistoryRetentionDays =
            diagnosticsHistoryRetentionDays
                .takeIf { it > 0 }
                ?: AppSettingsSerializer.defaultValue.diagnosticsHistoryRetentionDays,
        diagnosticsExportIncludeHistory = diagnosticsExportIncludeHistory,
        strategyPackAllowRollbackOverride = strategyPackAllowRollbackOverride,
        pcapCaptureEnabled = pcapCaptureEnabled,
        rawPacketOperationsEnabled = rawPacketOperationsEnabled(),
        communityApiUrl = communityApiUrl,
        serviceStatus = serviceStatus,
        activeMode = serviceTelemetry.mode,
        isVpn = isVpn,
        selectedMode = if (isVpn) Mode.VPN else Mode.Proxy,
        useCmdSettings = enableCmdSettings,
        desyncEnabled = chain.desyncEnabled,
        isFake = chain.isFake,
        usesFakeTransport = chain.usesFakeTransport,
        seqovlSupported = seqovlSupported,
        usesSeqOverlapFakeProfile = chain.usesSeqOverlapFakeProfile,
        hasHostFake = chain.hasHostFake,
        hasDisoob = chain.hasDisoob,
        isOob = chain.isOob,
        desyncHttpEnabled = chain.desyncHttpEnabled,
        desyncHttpsEnabled = chain.desyncHttpsEnabled,
        desyncUdpEnabled = chain.desyncUdpEnabled,
        tlsRecEnabled = chain.tlsRecEnabled,
        isHydrated = isHydrated,
    )
}
