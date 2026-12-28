import NetworkExtension
import XCTest
@testable import RipdpiKit

final class SecureDNSTests: XCTestCase {
    private let bootstrap = "192.0.2.53,2001:db8::54"

    private func configuration(_ dns: String, server: String = "192.0.2.1", trojan: Bool = false) throws -> TunnelConfiguration {
        let tunnel = NETunnelProviderProtocol()
        tunnel.serverAddress = server
        var options: [String: Any] = ["port": 1080, "dns": dns]
        if trojan {
            options["transport"] = "trojan"
            options["secretReference"] = UUID().uuidString
            options["profileID"] = UUID().uuidString
            options["profileRevision"] = "1"
        }
        tunnel.providerConfiguration = options
        return try TunnelConfiguration(tunnel)
    }

    func testSecureDNSUsesOneTunnelAddressAndExcludesOnlyTheProxy() throws {
        XCTAssertThrowsError(try configuration("https://dns.example/dns-query|" + bootstrap, server: "127.0.0.1"))
        for endpoint in ["https://dns.example/dns-query", "tls://dns.example", "direct+quic://dns.example"] {
            let dns = endpoint + "|" + bootstrap
            let config = try configuration(dns, server: "relay.example")
            XCTAssertEqual(config.dns, dns)
            XCTAssertEqual(TunnelConfiguration.dnsAddresses(dns), ["192.0.2.53", "2001:db8::54"])
            let conflicts = ["192.0.2.53", "64:ff9b::c000:235", "2001:db8::54", "10.77.0.2", "64:ff9b::a4d:2"]
            for server in conflicts {
                XCTAssertThrowsError(try configuration(dns, server: server))
            }
            XCTAssertThrowsError(try config.resolved(using: conflicts))
            for server in ["192.0.2.7", "2001:db8::7"] {
                let selected = try config.resolved(using: conflicts + [server])
                let settings = try selected.networkSettings()
                XCTAssertEqual(settings.dnsSettings?.servers, ["10.77.0.2"])
                XCTAssertEqual(settings.dnsSettings?.matchDomains, [""])
                let v4 = settings.ipv4Settings?.excludedRoutes?.map(\.destinationAddress) ?? []
                let v6 = settings.ipv6Settings?.excludedRoutes?.map(\.destinationAddress) ?? []
                XCTAssertEqual(v4 + v6, [server])
                XCTAssertThrowsError(try selected.networkSettings(resolverIndex: 1))
            }
        }
    }

    func testRouteNeverChangesImplicitly() throws {
        for trojan in [false, true] {
            let permitted = trojan ? ["direct+tls://dns.example", "direct+https://dns.example/dns-query"]
                                   : ["tls://dns.example", "https://dns.example/dns-query"]
            for endpoint in permitted + ["direct+quic://dns.example"] {
                let dns = endpoint + "|" + bootstrap
                XCTAssertTrue(TunnelConfiguration.supportsDNS(dns, trojan: trojan))
                let config = try configuration(dns, trojan: trojan)
                let secret = try TrojanCredentials(serverName: "relay.example", password: UUID().uuidString)
                XCTAssertThrowsError(try RipdpiEngine(config, credentials: trojan ? nil : secret))
                let engine = try RipdpiEngine(config, credentials: trojan ? secret : nil)
                engine.stop()
            }
            for endpoint in permitted {
                let dns = endpoint + "|" + bootstrap
                XCTAssertFalse(TunnelConfiguration.supportsDNS(dns, trojan: !trojan))
                XCTAssertThrowsError(try configuration(dns, trojan: !trojan))
            }
            XCTAssertTrue(TunnelConfiguration.supportsDNS(bootstrap, trojan: trojan))
        }
    }

    func testOnlyCanonicalSecureProfilesReachTheEngine() throws {
        let input = "https://DNS.Example./dns-query|192.0.2.53, 2001:DB8::54"
        XCTAssertEqual(TunnelConfiguration.canonicalDNS(input), "https://dns.example/dns-query|" + bootstrap)
        XCTAssertThrowsError(try configuration(input))
        let prefix = "tls://dns.example|"
        for endpoint in ["http://dns.example/dns-query", "https://dns.example", "https://dns.example/query",
                         "https://dns.example/dns-query?token=secret", "tls://user@dns.example", "tls://dns.example:853",
                         "tls://dns.example/", "tls://127.0.0.1", "quic://dns.example", "tls://днс.example",
                         "tls://dns.example#tag", "tls://dns.example\0", "tls://", "direct+direct+tls://dns.example"] {
            XCTAssertNil(TunnelConfiguration.canonicalDNS(endpoint + "|" + bootstrap), endpoint)
        }
        for addresses in ["", "10.77.0.2", "64:ff9b::a4d:2", "192.0.2.53,64:ff9b::c000:235", "dns.example",
                          bootstrap + ",192.0.2.5,192.0.2.6", bootstrap + "|192.0.2.4", bootstrap + ","] {
            let dns = prefix + addresses
            XCTAssertNil(TunnelConfiguration.canonicalDNS(dns))
            XCTAssertFalse(TunnelConfiguration.supportsDNS(dns, trojan: false))
            XCTAssertTrue(TunnelConfiguration.dnsAddresses(dns).isEmpty)
        }
        let padded = prefix + bootstrap + String(repeating: " ", count: 420 - prefix.utf8.count - bootstrap.utf8.count)
        XCTAssertEqual(TunnelConfiguration.canonicalDNS(padded), prefix + bootstrap)
        XCTAssertNil(TunnelConfiguration.canonicalDNS(padded + " "))
    }
}
