import NetworkExtension
import RipdpiConfiguration

public typealias TunnelConfiguration = RipdpiConfiguration.TunnelConfiguration
public typealias RipdpiError = RipdpiConfiguration.RipdpiError

extension TunnelConfiguration {
    var settings: NEPacketTunnelNetworkSettings {
        let result = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: server)
        result.mtu = NSNumber(value: RipdpiEngine.mtu)
        let ipv4 = NEIPv4Settings(addresses: ["10.77.0.1"], subnetMasks: ["255.255.255.0"])
        ipv4.includedRoutes = [.default()]
        ipv4.excludedRoutes = [NEIPv4Route(destinationAddress: server, subnetMask: "255.255.255.255")]
        result.ipv4Settings = ipv4
        let ipv6 = NEIPv6Settings(addresses: ["fd77::1"], networkPrefixLengths: [64])
        ipv6.includedRoutes = [.default()]
        result.ipv6Settings = ipv6
        let resolver = NEDNSSettings(servers: [dns])
        resolver.matchDomains = [""]
        result.dnsSettings = resolver
        return result
    }
}
