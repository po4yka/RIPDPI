package com.poyka.ripdpi.service.vpn.tunnel

import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.canonicalDefaultEncryptedDnsSettings
import com.poyka.ripdpi.service.vpn.dns.ValidatedSplitStrictDnsPolicy
import com.poyka.ripdpi.service.vpn.dns.vpnDnsAddressForProfile

internal data class VpnTunnelDnsPlan(
    val builderDnsAddress: String,
    val resolverDns: ActiveDnsSettings,
    val mapDnsEnabled: Boolean,
    val routeDnsThroughSocks5: Boolean,
    val splitStrictPolicy: ValidatedSplitStrictDnsPolicy? = null,
)

internal fun vpnTunnelDnsPlan(
    activeDns: ActiveDnsSettings,
    forceTunnelDns: Boolean,
    splitStrictPolicy: ValidatedSplitStrictDnsPolicy? = null,
): VpnTunnelDnsPlan {
    val resolverDns =
        if (forceTunnelDns && activeDns.mode != DnsModeEncrypted) {
            canonicalDefaultEncryptedDnsSettings()
        } else {
            activeDns
        }
    return VpnTunnelDnsPlan(
        builderDnsAddress =
            vpnDnsAddressForProfile(
                dnsMode = activeDns.mode,
                plainDnsIp = activeDns.dnsIp,
                forceTunnelDns = forceTunnelDns,
            ),
        resolverDns = resolverDns,
        mapDnsEnabled = resolverDns.mode == DnsModeEncrypted,
        // Relay fail-closed (forceTunnelDns) OR the user-facing
        // "route encrypted DNS through proxy" setting drive the native
        // MapDnsConfig "route-dns-through-socks5" flag.
        routeDnsThroughSocks5 = forceTunnelDns || activeDns.routeThroughProxy,
        splitStrictPolicy = splitStrictPolicy,
    )
}
