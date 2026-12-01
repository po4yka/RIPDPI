package com.poyka.ripdpi.service.policy.applied

import com.poyka.ripdpi.service.vpn.dns.ValidatedSplitStrictDnsPolicy
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput

/** Available only after native bridge readiness; the input includes merged profile interface settings. */
internal class RuntimeTunnelReadyEvidence(
    val configurationInput: VpnTunnelConfigurationInput,
    val forceTunnelDns: Boolean,
    val resolverDns: com.poyka.ripdpi.data.dns.ActiveDnsSettings,
    val splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy?,
    val interfacePolicySignature: String,
    val sharedProxyPath: Boolean = false,
) {
    val encryptedDnsUsesProxy: Boolean
        get() = splitStrictDnsPolicy != null || forceTunnelDns || resolverDns.routeThroughProxy

    val encryptedDnsUsesSharedProxy: Boolean
        get() = encryptedDnsUsesProxy && sharedProxyPath

    override fun toString(): String = "RuntimeTunnelReadyEvidence([REDACTED])"
}
