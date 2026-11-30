package com.poyka.ripdpi.service.provider.xray

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.ManagedTunnel
import com.poyka.ripdpi.core.RipDpiLogContext
import com.poyka.ripdpi.core.TunnelUpstream
import com.poyka.ripdpi.data.ActiveDnsSettings
import com.poyka.ripdpi.service.vpn.dns.ValidatedSplitStrictDnsPolicy
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput

/**
 * Per-start parameters the [XrayManagedTunnel] needs to drive the existing
 * [VpnTunnelRuntime]. The orchestrator's [ManagedTunnel.start] only carries the
 * resolved [TunnelUpstream]; everything else (active DNS, log context, override
 * reason) comes from the live VPN session and is supplied through this provider
 * at start time so the tunnel never holds stale session state across restarts.
 */
internal data class XrayTunnelStartParams(
    val activeDns: ActiveDnsSettings,
    val overrideReason: String?,
    val logContext: RipDpiLogContext?,
    val forceTunnelDns: Boolean,
    val splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy? = null,
    val configurationInput: VpnTunnelConfigurationInput,
    /** Session credentials of the Xray SOCKS inbound; the provider controller sets them per session. */
    val inboundCredentials: LocalSocksCredentials? = null,
)

/**
 * Mutable holder decoupling Hilt construction order from per-start data: the
 * [XrayProviderSessionController] sets the live params just before driving the
 * orchestrator, and [XrayManagedTunnel] reads them inside its (synchronous)
 * [ManagedTunnel.start]. Lifecycle calls are serialized, so no cross-thread
 * visibility race exists; `@Volatile` is belt-and-suspenders.
 */
internal class XrayTunnelStartParamsHolder {
    @Volatile
    var current: XrayTunnelStartParams? = null

    fun require(): XrayTunnelStartParams = checkNotNull(current) { "XrayTunnelStartParams not set before tunnel start" }
}

/**
 * Holds the secret-bearing rendered Xray config for exactly the duration of a
 * single orchestrator start, decoupling the suspend route build from the
 * orchestrator's synchronous `renderedConfigProvider`. The
 * [XrayProviderSessionController] sets it just before `orchestrator.start`, the
 * orchestrator reads it synchronously during start, and the controller clears it
 * immediately after — so the secret never lives on a long-lived object. Never
 * logged, telemetered, or persisted.
 */
internal class XrayRenderedConfigHolder {
    @Volatile
    var current: String? = null

    fun require(): String = checkNotNull(current) { "rendered xray config not set before start" }
}
