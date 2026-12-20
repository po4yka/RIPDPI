package com.poyka.ripdpi.service.provider.warp.endpoint

import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.data.profile.WarpCredentials
import com.poyka.ripdpi.data.profile.WarpEndpointCacheEntry
import com.poyka.ripdpi.data.warp.WarpAccountKindZeroTrust
import com.poyka.ripdpi.data.warp.WarpScannerModeAutomatic
import com.poyka.ripdpi.data.warp.WarpScannerModeManual
import com.poyka.ripdpi.data.warp.normalizeWarpScannerMode
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode

/** Inputs belong to one profile revision and must not follow live settings during a scan. */
class WarpEndpointScanContext(
    val credentials: WarpCredentials,
    val config: RipDpiWarpConfig,
    val scannerMode: String = WarpScannerModeAutomatic,
    val requiredProtection: RelaySocketProtection? = null,
) {
    override fun toString(): String = "WarpEndpointScanContext([REDACTED])"

    internal fun withCredentials(updated: WarpCredentials): WarpEndpointScanContext =
        WarpEndpointScanContext(updated, config, scannerMode, requiredProtection)

    internal fun bind(probe: WarpEndpointProbe): WarpEndpointProbe =
        object : WarpEndpointProbe {
            override suspend fun probe(
                candidate: WarpEndpointCacheEntry,
                timeoutMillis: Int,
            ): WarpEndpointCacheEntry? = probe.probe(candidate, timeoutMillis, this@WarpEndpointScanContext)
        }

    companion object {
        internal fun forRuntime(
            credentials: WarpCredentials,
            config: RipDpiWarpConfig,
            mode: RelayRuntimeNetworkMode,
        ): WarpEndpointScanContext =
            WarpEndpointScanContext(
                credentials,
                config,
                if (credentials.accountKind ==
                    WarpAccountKindZeroTrust
                ) {
                    WarpScannerModeManual
                } else {
                    WarpScannerModeAutomatic
                },
                if (mode ==
                    RelayRuntimeNetworkMode.Vpn
                ) {
                    RelaySocketProtection.VpnRequired
                } else {
                    RelaySocketProtection.Inactive
                },
            )

        fun capture(
            credentials: WarpCredentials,
            settings: AppSettings,
        ): WarpEndpointScanContext =
            WarpEndpointScanContext(
                credentials,
                RipDpiProxyUIPreferences.fromSettings(settings).warp,
                normalizeWarpScannerMode(settings.warpLastScannerMode),
            )
    }
}
