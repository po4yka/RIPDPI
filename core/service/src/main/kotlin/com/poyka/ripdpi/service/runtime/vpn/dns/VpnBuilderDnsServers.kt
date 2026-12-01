package com.poyka.ripdpi.service.runtime.vpn.dns

import com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface
import com.poyka.ripdpi.service.vpn.tunnel.effectiveDnsServers

internal fun vpnBuilderDnsServers(
    dns: String,
    ipv6: Boolean,
    profileInterface: VpnProfileInterface?,
): List<String> =
    profileInterface?.effectiveDnsServers(dns)
        ?: listOf(dns).filter(String::isNotBlank).also { servers ->
            require(ipv6 || servers.none { ':' in it }) { "IPv6 DNS server requires IPv6 tunnel routing" }
        }
