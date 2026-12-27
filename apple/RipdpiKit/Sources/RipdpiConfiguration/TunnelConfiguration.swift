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

    package static func validAddress(_ value: String) -> Bool {
        guard let ip = IPv4Address(value), ip.rawValue.map({ String($0) }).joined(separator: ".") == value,
              let first = ip.rawValue.first, (1..<224).contains(first) else { return false }
        return value != "10.77.0.1"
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
        guard let ip = answers.first(where: {
            Self.validAddress($0) && $0 != dns && !$0.hasPrefix("127.") &&
            !$0.hasPrefix("169.254.") && !$0.hasPrefix("10.77.0.")
        }) else { throw RipdpiError.invalidConfiguration }
        var result = self
        result.address = ip
        return result
    }

    public init(_ configuration: NEVPNProtocol) throws {
        guard let tunnel = configuration as? NETunnelProviderProtocol,
              let server = tunnel.serverAddress, Self.validAddress(server) || Self.canonicalHostname(server) == server,
              let options = tunnel.providerConfiguration,
              let number = options["port"] as? NSNumber,
              CFGetTypeID(number) != CFBooleanGetTypeID(),
              let port = UInt16(exactly: number.doubleValue), port > 0,
              let dns = options["dns"] as? String, Self.validAddress(dns),
              !dns.hasPrefix("127."), !dns.hasPrefix("169.254."), dns != server else {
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
        self.server = server
        address = Self.validAddress(server) ? server : nil
        self.port = port
        self.dns = dns
    }
}
