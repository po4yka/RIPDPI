package com.poyka.ripdpi.services

private const val TunnelIpv4PrefixLen = 32
private const val TunnelIpv6PrefixLen = 128
private const val TunnelIpv4Address = "10.10.10.10"
private const val TunnelIpv6Address = "fd00::1"

internal data class VpnTunnelRouteEntry(
    val address: String,
    val prefixLength: Int,
)

internal data class VpnTunnelRoutePlan(
    val addresses: List<VpnTunnelRouteEntry>,
    val routes: List<VpnTunnelRouteEntry>,
)

internal fun vpnTunnelRoutePlan(ipv6Enabled: Boolean): VpnTunnelRoutePlan =
    VpnTunnelRoutePlan(
        addresses =
            buildList {
                add(VpnTunnelRouteEntry(TunnelIpv4Address, TunnelIpv4PrefixLen))
                if (ipv6Enabled) {
                    add(VpnTunnelRouteEntry(TunnelIpv6Address, TunnelIpv6PrefixLen))
                }
            },
        routes =
            buildList {
                add(VpnTunnelRouteEntry("0.0.0.0", 0))
                if (ipv6Enabled) {
                    add(VpnTunnelRouteEntry("::", 0))
                }
            },
    )
