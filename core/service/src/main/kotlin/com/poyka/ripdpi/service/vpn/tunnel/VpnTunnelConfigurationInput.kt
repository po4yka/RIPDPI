package com.poyka.ripdpi.service.vpn.tunnel

import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.proto.AppSettings

/** Immutable per-attempt TUN input, captured before provider/relay start and never exported. */
internal class VpnTunnelConfigurationInput(
    val settings: AppSettings,
    packageRoutingRules: List<PackageRoutingRule>,
    val awaitFlowOwner: Boolean = false,
) {
    val packageRoutingRules: List<PackageRoutingRule> = packageRoutingRules.toList()

    fun withRequestedDns(requested: VpnTunnelConfigurationInput): VpnTunnelConfigurationInput =
        VpnTunnelConfigurationInput(
            settings.toBuilder().setEncryptedDnsTlsRootsPem(requested.settings.encryptedDnsTlsRootsPem).build(),
            packageRoutingRules,
            awaitFlowOwner,
        )

    override fun toString(): String = "VpnTunnelConfigurationInput([REDACTED])"
}
