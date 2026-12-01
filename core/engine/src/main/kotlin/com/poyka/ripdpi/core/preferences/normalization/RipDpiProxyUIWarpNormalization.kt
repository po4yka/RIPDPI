package com.poyka.ripdpi.core.preferences.normalization

import com.poyka.ripdpi.core.MaxValidPortNumber
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.data.awg.isAwgNumericAddress
import com.poyka.ripdpi.data.warp.DefaultWarpLocalSocksPort
import com.poyka.ripdpi.data.warp.DefaultWarpManualEndpointPort
import com.poyka.ripdpi.data.warp.WarpAmneziaPresetOff
import com.poyka.ripdpi.data.warp.normalizeWarpEndpointSelectionMode
import com.poyka.ripdpi.data.warp.normalizeWarpRouteMode

internal fun normalizeWarpConfig(config: RipDpiWarpConfig): RipDpiWarpConfig {
    require(
        config.awgDnsServers.isEmpty() ||
            (isAwgNumericAddress(config.localSocksHost) && config.localSocksPort in 1..MaxValidPortNumber),
    ) {
        "AWG DNS authority requires a valid numeric upstream"
    }
    return config.copy(
        awgDnsServers = config.awgDnsServers.toList(),
        routeMode = normalizeWarpRouteMode(config.routeMode),
        routeHosts = config.routeHosts.trim(),
        endpointSelectionMode = normalizeWarpEndpointSelectionMode(config.endpointSelectionMode),
        manualEndpoint =
            config.manualEndpoint.copy(
                host = config.manualEndpoint.host.trim(),
                ipv4 = config.manualEndpoint.ipv4.trim(),
                ipv6 = config.manualEndpoint.ipv6.trim(),
                port =
                    config.manualEndpoint.port.takeIf { it in 1..MaxValidPortNumber }
                        ?: DefaultWarpManualEndpointPort,
            ),
        scannerParallelism = config.scannerParallelism.coerceAtLeast(1),
        scannerMaxRttMs = config.scannerMaxRttMs.coerceAtLeast(1),
        amneziaPreset = config.amneziaPreset.trim().ifBlank { WarpAmneziaPresetOff },
        localSocksHost = config.localSocksHost.ifBlank { "127.0.0.1" },
        localSocksPort = config.localSocksPort.takeIf { it in 1..MaxValidPortNumber } ?: DefaultWarpLocalSocksPort,
    )
}
