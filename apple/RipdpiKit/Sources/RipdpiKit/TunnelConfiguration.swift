import Darwin
import NetworkExtension
import RipdpiConfiguration

public typealias TunnelConfiguration = RipdpiConfiguration.TunnelConfiguration
public typealias RipdpiError = RipdpiConfiguration.RipdpiError

extension TunnelConfiguration {
    func resolveAddresses() throws -> [String] {
        if let address { return [address] }
        var hints = addrinfo()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        var head: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(server + ".", nil, &hints, &head) == 0, let head else { throw RipdpiError.startFailed }
        defer { freeaddrinfo(head) }
        var current: UnsafeMutablePointer<addrinfo>? = head
        var addresses = [String]()
        var buffer = [CChar](repeating: 0, count: Int(INET6_ADDRSTRLEN))
        while let entry = current?.pointee {
            current = entry.ai_next
            guard entry.ai_family == AF_INET || entry.ai_family == AF_INET6, let socket = entry.ai_addr,
                  getnameinfo(socket, entry.ai_addrlen, &buffer, socklen_t(buffer.count), nil, 0, NI_NUMERICHOST) == 0
            else { continue }
            addresses.append(String(cString: buffer))
        }
        return addresses
    }

    func networkSettings(resolverIndex: Int = 0) throws -> NEPacketTunnelNetworkSettings {
        guard let server = address, resolvers.indices.contains(resolverIndex) else { throw RipdpiError.invalidConfiguration }
        let result = NEPacketTunnelNetworkSettings(tunnelRemoteAddress: server)
        result.mtu = NSNumber(value: RipdpiEngine.mtu)
        let ipv4 = NEIPv4Settings(addresses: ["10.77.0.1"], subnetMasks: ["255.255.255.0"])
        ipv4.includedRoutes = [.default()]
        let ipv6 = NEIPv6Settings(addresses: ["fd77::1"], networkPrefixLengths: [64])
        ipv6.includedRoutes = [.default()]
        if server.contains(":") {
            ipv6.excludedRoutes = [NEIPv6Route(destinationAddress: server, networkPrefixLength: 128)]
        } else {
            ipv4.excludedRoutes = [NEIPv4Route(destinationAddress: server, subnetMask: "255.255.255.255")]
        }
        result.ipv4Settings = ipv4
        result.ipv6Settings = ipv6
        let resolver = NEDNSSettings(servers: [resolvers[resolverIndex]])
        resolver.matchDomains = [""]
        result.dnsSettings = resolver
        return result
    }
}
