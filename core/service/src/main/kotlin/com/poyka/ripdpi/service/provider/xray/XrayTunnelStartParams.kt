package com.poyka.ripdpi.service.provider.xray

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.service.vpn.dns.ValidatedSplitStrictDnsPolicy
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput

internal data class XrayTunnelStartParams(
    val activeDns: ActiveDnsSettings,
    val overrideReason: String?,
    val logContext: RipDpiLogContext?,
    val forceTunnelDns: Boolean,
    val splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy? = null,
    val configurationInput: VpnTunnelConfigurationInput,
    val inboundCredentials: LocalSocksCredentials? = null,
)

internal class XrayTunnelStartParamsHolder {
    @Volatile
    var current: XrayTunnelStartParams? = null

    fun require(): XrayTunnelStartParams = checkNotNull(current) { "XrayTunnelStartParams not set before tunnel start" }
}

internal class XrayRenderedConfigHolder {
    @Volatile
    var current: String? = null

    fun require(): String = checkNotNull(current) { "rendered xray config not set before start" }
}
