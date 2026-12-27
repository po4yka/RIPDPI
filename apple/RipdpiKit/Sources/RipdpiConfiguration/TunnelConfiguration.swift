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

public struct TunnelConfiguration {
    public struct TrojanReference: Equatable, Sendable {
        public let id: UUID
        public let profileID: UUID
        public let revision: UInt64
    }

    public let trojan: TrojanReference?
    public let server: String
    public let port: UInt16
    public let dns: String

    package static func validAddress(_ value: String) -> Bool {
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
        self.port = port
        self.dns = dns
    }
}
