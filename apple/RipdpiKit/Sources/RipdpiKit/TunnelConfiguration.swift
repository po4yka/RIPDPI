import Network
import NetworkExtension

public struct TunnelConfiguration {
    public let server: String
    public let port: UInt16
    public let dns: String

    static func validAddress(_ value: String) -> Bool {
        guard let ip = IPv4Address(value), ip.rawValue.map({ String($0) }).joined(separator: ".") == value,
              let first = ip.rawValue.first, (1..<224).contains(first) else { return false }
        return value != "10.77.0.1"
    }

    public init(_ configuration: NEVPNProtocol) throws {
        guard let tunnel = configuration as? NETunnelProviderProtocol,
              let server = tunnel.serverAddress, Self.validAddress(server),
              let options = tunnel.providerConfiguration,
              let number = options["port"] as? NSNumber,
              CFGetTypeID(number) != CFBooleanGetTypeID(),
              let port = UInt16(exactly: number.doubleValue), port > 0,
              let dns = options["dns"] as? String, Self.validAddress(dns),
              !dns.hasPrefix("127."), !dns.hasPrefix("169.254."), dns != server else {
            throw RipdpiError.invalidConfiguration
        }
        self.server = server
        self.port = port
        self.dns = dns
    }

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
