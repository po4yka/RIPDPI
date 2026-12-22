package com.poyka.ripdpi.ui.feature.settings

import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.strategy.toStrategyPackSettingsModel
import com.poyka.ripdpi.diagnostics.model.network.SystemPrivateDnsStatus
import com.poyka.ripdpi.platform.launcher.LauncherIconManager
import com.poyka.ripdpi.platform.rawPacketOperationsEnabled
import com.poyka.ripdpi.proto.AppSettings

internal fun AppSettings.toUiState(
    isHydrated: Boolean = true,
    runtime: SettingsRuntimeInputs = SettingsRuntimeInputs(),
    biometricAvailability: Int = androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS,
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
        trafficPolicy = buildTrafficPolicyUiState(runtime),
        autolearn = buildAutolearnUiState(runtime),
        adaptiveFallback = buildAdaptiveFallbackUiState(runtime),
        httpParser = buildHttpParserUiState(),
        onboardingComplete = onboardingComplete,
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
        strategyPacks = toStrategyPackSettingsModel(),
        pcapCaptureEnabled = pcapCaptureEnabled,
        rawPacketOperationsEnabled = rawPacketOperationsEnabled(),
        communityApiUrl = communityApiUrl,
        serviceStatus = runtime.service.status,
        activeMode = runtime.service.mode,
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
