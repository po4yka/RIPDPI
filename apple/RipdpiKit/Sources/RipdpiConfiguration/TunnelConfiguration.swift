import Darwin
import Network
import NetworkExtension

public enum RipdpiError: Error {
    case invalidConfiguration
    case invalidPacket
    case startFailed
    case stopped
    case packetFlowFailed
    case alreadyRunning
}

public struct TunnelConfiguration: Sendable {
    public struct TrojanReference: Equatable, Sendable {
        public let id: UUID
        public let profileID: UUID
        public let revision: UInt64
    }

    public let trojan: TrojanReference?
    public let server: String
    package private(set) var address: String?
    public let port: UInt16
    public let dns: String
    package let resolvers: [String]
    package let secureDNS: Bool
    private static let dnsGateway = "10.77.0.2"

    package static func validAddress(_ value: String) -> Bool {
        guard let ip = IPv4Address(value), ip.rawValue.map({ String($0) }).joined(separator: ".") == value,
              let first = ip.rawValue.first, (1..<224).contains(first) else { return false }
        return value != "10.77.0.1"
    }

    private static let nat64: [UInt8] = [0, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0]

    private struct DNS {
        let endpoint: String?
        let addresses: [String]

        var canonical: String {
            (endpoint.map { $0 + "|" } ?? "") + addresses.joined(separator: ",")
        }

        func supports(trojan: Bool) -> Bool {
            guard let endpoint, !endpoint.hasPrefix("direct+quic://") else { return true }
            return endpoint.hasPrefix("direct+") == trojan
        }

        func conflicts(server: String) -> Bool {
            guard let key = addressKey(server) else { return false }
            if endpoint != nil, key == addressKey(dnsGateway) { return true }
            if endpoint?.hasPrefix("https://") == true, server.hasPrefix("127.") { return true }
            return addresses.contains { addressKey($0) == key }
        }
    }

    public static func canonicalDNS(_ value: String) -> String? {
        parseDNS(value)?.canonical
    }

    public static func supportsDNS(_ value: String, trojan: Bool) -> Bool {
        parseDNS(value)?.supports(trojan: trojan) == true
    }

    public static func dnsAddresses(_ value: String) -> [String] {
        parseDNS(value)?.addresses ?? []
    }

    private static func parseDNS(_ value: String) -> DNS? {
        guard value.utf8.count <= 420 else { return nil }
        let parts = value.components(separatedBy: "|")
        if parts.count == 1 {
            guard value.utf8.count <= 256, let addresses = canonicalAddresses(value) else { return nil }
            return DNS(endpoint: nil, addresses: addresses)
        }
        guard parts.count == 2, let addresses = canonicalAddresses(parts[1]),
              !addresses.contains(dnsGateway) else { return nil }
        let endpoint = parts[0].components(separatedBy: "://")
        guard endpoint.count == 2 else { return nil }
        let scheme = endpoint[0]
        let path: String
        switch scheme {
        case "https", "direct+https": path = "/dns-query"
        case "tls", "direct+tls", "direct+quic": path = ""
        default: return nil
        }
        guard path.isEmpty || endpoint[1].hasSuffix(path),
              let host = canonicalHostname(String(endpoint[1].dropLast(path.count))) else { return nil }
        return DNS(endpoint: "\(scheme)://\(host)\(path)", addresses: addresses)
    }

    private static func canonicalAddresses(_ value: String) -> [String]? {
        let entries = value.components(separatedBy: ",")
        guard entries.count <= 3 else { return nil }
        var keys = Set<Data>()
        var addresses = [String]()
        for entry in entries {
            let literal = entry.trimmingCharacters(in: .whitespacesAndNewlines)
            let address: String
            if validAddress(literal), !literal.hasPrefix("127."), !literal.hasPrefix("169.254.") {
                address = literal
            } else if let ipv6 = canonicalIPv6(literal) {
                address = ipv6
            } else { return nil }
            guard let key = addressKey(address), keys.insert(key).inserted else { return nil }
            addresses.append(address)
        }
        return addresses
    }

    public static func addressKey(_ value: String) -> Data? {
        if let ip = IPv4Address(value) { return ip.rawValue }
        guard let bytes = IPv6Address(value)?.rawValue else { return nil }
        return bytes.starts(with: nat64) ? Data(bytes.suffix(4)) : bytes
    }

    public static func conflicts(server: String, dns: String) -> Bool {
        parseDNS(dns)?.conflicts(server: server) == true
    }

    public static func canonicalIPv6(_ value: String, dns: String? = nil) -> String? {
        guard value.contains(":"), value.utf8.count < INET6_ADDRSTRLEN,
              value.utf8.allSatisfy({ $0 == 58 || $0 == 46 || (48...57).contains($0) ||
                  (65...70).contains($0) || (97...102).contains($0) }),
              let ip = IPv6Address(value), !ip.isAny, !ip.isLoopback, !ip.isLinkLocal, !ip.isMulticast,
              !ip.isIPv4Mapped, !ip.isIPv4Compatabile, !ip.is6to4,
              !ip.rawValue.starts(with: [0xfd, 0x77, 0, 0, 0, 0, 0, 0]) else { return nil }
        let suffix = ip.rawValue.suffix(4).map(String.init).joined(separator: ".")
        if value.contains("."), value.split(separator: ":").last != Substring(suffix) { return nil }
        if let dns, conflicts(server: value, dns: dns) { return nil }
        if ip.rawValue.starts(with: nat64), !eligibleIPv4(suffix, dns: nil) { return nil }
        var buffer = [CChar](repeating: 0, count: Int(INET6_ADDRSTRLEN))
        return ip.rawValue.withUnsafeBytes { bytes in
            guard inet_ntop(AF_INET6, bytes.baseAddress, &buffer, socklen_t(buffer.count)) != nil else { return nil }
            return String(cString: buffer)
        }
    }

    private static func eligibleIPv4(_ ip: String, dns: String?) -> Bool {
        guard validAddress(ip), !ip.hasPrefix("127."), !ip.hasPrefix("169.254."),
              !ip.hasPrefix("10.77.0.") else { return false }
        return dns.map { !conflicts(server: ip, dns: $0) } ?? true
    }

    public static func candidates(_ answers: [String], dns: String?) -> [String] {
        var seen = Set<String>()
        var result = [String]()
        for answer in answers {
            guard let ip = eligibleIPv4(answer, dns: dns) ? answer : canonicalIPv6(answer, dns: dns),
                  seen.insert(ip).inserted else { continue }
            result.append(ip)
        }
        if let first = result.first, let other = result.firstIndex(where: { $0.contains(":") != first.contains(":") }) {
            result.insert(result.remove(at: other), at: 1)
        }
        return Array(result.prefix(8))
    }

    public static func canonicalHostname(_ value: String) -> String? {
        guard value.utf8.count <= 254 else { return nil }
        let host = value.hasSuffix(".") ? String(value.dropLast()) : value
        let labels = host.split(separator: ".", omittingEmptySubsequences: false)
        var numeric = in_addr()
        guard host.utf8.count <= 253, labels.count >= 2,
              labels.last?.utf8.contains(where: { (65...90).contains($0) || (97...122).contains($0) }) == true,
              labels.allSatisfy({ label in
                  (1...63).contains(label.utf8.count) && label.first != "-" && label.last != "-" &&
                      label.utf8.allSatisfy { (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) || $0 == 45 }
              }), inet_aton(host, &numeric) == 0, labels.last?.lowercased() != "localhost" else { return nil }
        return host.lowercased()
    }

    package func resolved(using answers: [String]) throws -> Self {
        if address != nil { return self }
        guard let ip = Self.candidates(answers, dns: dns).first else { throw RipdpiError.invalidConfiguration }
        var result = self
        result.address = ip
        return result
    }

    public init(_ configuration: NEVPNProtocol) throws {
        guard let tunnel = configuration as? NETunnelProviderProtocol,
              let server = tunnel.serverAddress,
              let options = tunnel.providerConfiguration,
              let number = options["port"] as? NSNumber,
              CFGetTypeID(number) != CFBooleanGetTypeID(),
              let port = UInt16(exactly: number.doubleValue), port > 0,
              let dns = options["dns"] as? String, let parsed = Self.parseDNS(dns), parsed.canonical == dns,
              !parsed.conflicts(server: server),
              Self.validAddress(server) || Self.canonicalHostname(server) == server ||
                  Self.canonicalIPv6(server) == server else {
            throw RipdpiError.invalidConfiguration
        }
        // Legacy profiles have no selector. Never downgrade an incomplete secret reference.
        if options["transport"] != nil || options["secretReference"] != nil {
            guard options["transport"] as? String == "trojan",
                  Set(options.keys) == ["transport", "secretReference", "profileID", "profileRevision", "port", "dns"],
                  let raw = options["secretReference"] as? String, let id = UUID(uuidString: raw),
                  let profile = options["profileID"] as? String, let profileID = UUID(uuidString: profile),
                  let value = options["profileRevision"] as? String, let revision = UInt64(value),
                  revision > 0, String(revision) == value else { throw RipdpiError.invalidConfiguration }
            trojan = TrojanReference(id: id, profileID: profileID, revision: revision)
        } else {
            guard Set(options.keys).isSubset(of: ["profileID", "profileRevision", "port", "dns"]) else {
                throw RipdpiError.invalidConfiguration
            }
            trojan = nil
        }
        guard parsed.supports(trojan: trojan != nil) else { throw RipdpiError.invalidConfiguration }
        self.server = server
        address = Self.canonicalHostname(server) == nil ? server : nil
        self.port = port
        self.dns = dns
        secureDNS = parsed.endpoint != nil
        resolvers = secureDNS ? [Self.dnsGateway] : parsed.addresses
    }
}

extension TunnelConfiguration {
    public static func preferredAddress(_ answers: [String], port: UInt16, dns: String?) async throws -> String {
        let options = candidates(answers, dns: dns)
        guard let first = options.first, port > 0, let endpoint = NWEndpoint.Port(rawValue: port)
        else { throw RipdpiError.invalidConfiguration }
        try Task.checkCancellation()
        if options.count == 1 { return first }
        return try await race(options, port: endpoint)
    }

    package static func race(_ options: [String], port endpoint: Network.NWEndpoint.Port) async throws -> String {
        try await race(options) { ip in
            let connection = NWConnection(host: NWEndpoint.Host(ip), port: endpoint, using: .tcp)
            let states = AsyncStream<Bool> { stream in
                connection.stateUpdateHandler = { state in
                    switch state {
                    case .ready: stream.yield(true)
                    case .failed, .cancelled: stream.yield(false)
                    default: break
                    }
                }
            }
            defer { connection.cancel() }
            guard !Task.isCancelled else { return false }
            connection.start(queue: .global(qos: .userInitiated))
            for await ready in states { return ready }
            return false
        }
    }

    package static func race(_ options: [String], probe: @escaping @Sendable (String) async -> Bool) async throws -> String {
        let winner = try await withThrowingTaskGroup(of: String?.self, returning: String?.self) { group in
            for (index, ip) in options.enumerated() {
                group.addTask {
                    if index > 0 { try? await Task.sleep(for: .milliseconds(250 * index)) }
                    guard !Task.isCancelled, await probe(ip) else { return nil }
                    return ip
                }
            }
            group.addTask {
                try await Task.sleep(for: .seconds(4))
                throw RipdpiError.startFailed
            }
            defer { group.cancelAll() }
            var failures = 0
            for try await result in group {
                if let result { return result }
                failures += 1
                if failures == options.count || Task.isCancelled { break }
            }
            return nil
        }
        try Task.checkCancellation()
        guard let winner else { throw RipdpiError.startFailed }
        return winner
    }
}
