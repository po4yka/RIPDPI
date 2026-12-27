import Darwin
import NetworkExtension
import RipdpiConfiguration

public typealias TunnelConfiguration = RipdpiConfiguration.TunnelConfiguration
public typealias RipdpiError = RipdpiConfiguration.RipdpiError

extension TunnelConfiguration {
    func resolveAddress() throws -> Self {
        if address != nil { return self }
        var hints = addrinfo()
        hints.ai_family = AF_INET
        hints.ai_socktype = SOCK_STREAM
        var head: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(server + ".", nil, &hints, &head) == 0, let head else { throw RipdpiError.startFailed }
        defer { freeaddrinfo(head) }
        var current: UnsafeMutablePointer<addrinfo>? = head
        var addresses = [String]()
        var buffer = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
        while let entry = current?.pointee {
            current = entry.ai_next
            guard entry.ai_family == AF_INET, let socket = entry.ai_addr,
                  getnameinfo(socket, entry.ai_addrlen, &buffer, socklen_t(buffer.count), nil, 0, NI_NUMERICHOST) == 0
            else { continue }
            addresses.append(String(cString: buffer))
        }
        return try resolved(using: addresses)
    }

    func networkSettings() throws -> NEPacketTunnelNetworkSettings {
        guard let server = address else { throw RipdpiError.invalidConfiguration }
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
