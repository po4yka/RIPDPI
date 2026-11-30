package com.poyka.ripdpi.services

/**
 * DNS servers for [android.net.VpnService.Builder.addDnsServer].
 *
 * A DNS server implicitly allows its address family on the VPN network. A family that the
 * tunnel does not route then falls through to the underlying network, so an IPv6 server
 * without IPv6 tunnel routing fails the start instead of leaking.
 */
internal fun vpnBuilderDnsServers(
    dns: String,
    ipv6: Boolean,
    profileInterface: VpnProfileInterface?,
): List<String> =
    profileInterface?.effectiveDnsServers(dns)
        ?: listOf(dns).filter(String::isNotBlank).also { servers ->
            require(ipv6 || servers.none { ':' in it }) { "IPv6 DNS server requires IPv6 tunnel routing" }
        }
