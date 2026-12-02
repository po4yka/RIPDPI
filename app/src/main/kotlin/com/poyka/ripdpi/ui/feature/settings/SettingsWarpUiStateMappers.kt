package com.poyka.ripdpi.ui.feature.settings

import com.poyka.ripdpi.data.warp.toWarpSettingsModel
import com.poyka.ripdpi.proto.AppSettings

internal fun AppSettings.buildWarpUiState(
    suggestedAmneziaPresetId: String = "",
    suggestedAmneziaPresetLabel: String = "",
): WarpUiState {
    val warp = toWarpSettingsModel()
    return WarpUiState(
        enabled = warp.enabled,
        routeMode = warp.routeMode,
        routeHosts = warp.routeHosts,
        builtInRulesEnabled = warp.builtInRulesEnabled,
        profileId = warp.profile.profileId,
        accountKind = warp.profile.accountKind,
        zeroTrustOrg = warp.profile.zeroTrustOrg,
        setupState = warp.profile.setupState,
        lastScannerMode = warp.profile.lastScannerMode,
        endpointSelectionMode = warp.endpointSelectionMode,
        manualEndpointHost = warp.manualEndpoint.host,
        manualEndpointIpv4 = warp.manualEndpoint.ipv4,
        manualEndpointIpv6 = warp.manualEndpoint.ipv6,
        manualEndpointPort = warp.manualEndpoint.port,
        scannerAvailable = false,
        scannerEnabled = warp.scannerEnabled,
        scannerParallelism = warp.scannerParallelism,
        scannerMaxRttMs = warp.scannerMaxRttMs,
        amneziaPreset = warp.amneziaPreset,
        amneziaEnabled = warp.amnezia.enabled,
        amneziaJc = warp.amnezia.jc,
        amneziaJmin = warp.amnezia.jmin,
        amneziaJmax = warp.amnezia.jmax,
        amneziaWireProfile = warp.amnezia.wireProfile,
        amneziaI1 = warp.amnezia.i1,
        amneziaI2 = warp.amnezia.i2,
        amneziaI3 = warp.amnezia.i3,
        amneziaI4 = warp.amnezia.i4,
        amneziaI5 = warp.amnezia.i5,
        amneziaH1 = warp.amnezia.h1,
        amneziaH2 = warp.amnezia.h2,
        amneziaH3 = warp.amnezia.h3,
        amneziaH4 = warp.amnezia.h4,
        amneziaS1 = warp.amnezia.s1,
        amneziaS2 = warp.amnezia.s2,
        amneziaS3 = warp.amnezia.s3,
        amneziaS4 = warp.amnezia.s4,
        amneziaSuggestedPresetId = suggestedAmneziaPresetId,
        amneziaSuggestedPresetLabel = suggestedAmneziaPresetLabel,
    )
}
