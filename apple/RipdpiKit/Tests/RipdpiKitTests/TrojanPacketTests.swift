import NetworkExtension
import XCTest
@testable import RipdpiKit

final class TrojanPacketTests: XCTestCase {
    private func profile(_ port: UInt16) -> NETunnelProviderProtocol {
        let profile = NETunnelProviderProtocol()
        profile.serverAddress = "127.0.0.1"
        profile.providerConfiguration = [
            "port": Int(port), "dns": "192.0.2.53", "transport": "trojan",
            "profileID": UUID().uuidString, "profileRevision": "2", "secretReference": UUID().uuidString
        ]
        return profile
    }

    func testIncompleteProfilesNeverFallBackToSOCKS() throws {
        for key in ["secretReference", "transport", "profileID", "profileRevision"] {
            let value = profile(443)
            value.providerConfiguration?[key] = nil
            XCTAssertThrowsError(try TunnelConfiguration(value))
        }
        let value = profile(443)
        value.providerConfiguration?["password"] = "invalid"
        XCTAssertThrowsError(try TunnelConfiguration(value))
        XCTAssertThrowsError(try TrojanCredentials(serverName: "localhost", password: "a\0b"))
        XCTAssertThrowsError(try TrojanCredentials(serverName: "localhost\0", password: "a"))
        let config = try TunnelConfiguration(profile(443))
        XCTAssertThrowsError(try RipdpiEngine(config, credentials: nil))
    }

    func testResolvingTrojanPreservesTheCredentialBinding() throws {
        let tunnel = profile(443)
        tunnel.serverAddress = "private.example"
        let original = try TunnelConfiguration(tunnel)
        let selected = try original.resolved(using: ["192.0.2.105"])
        XCTAssertEqual(selected.server, original.server)
        XCTAssertEqual(selected.trojan, original.trojan)
        XCTAssertEqual(selected.address, "192.0.2.105")
        XCTAssertEqual(try selected.networkSettings().ipv4Settings?.excludedRoutes?.first?.destinationAddress,
                       selected.address)
    }

    func testLongIPv6TrojanAddressStartsWithOriginalBinding() throws {
        let tunnel = profile(443)
        tunnel.serverAddress = "private.example"
        let original = try TunnelConfiguration(tunnel)
        let address = "2001:db8:1234:5678:90ab:cdef:1234:5678"
        let selected = try original.resolved(using: [address])
        XCTAssertEqual(selected.address, address)
        XCTAssertEqual(selected.server, original.server)
        XCTAssertEqual(selected.trojan, original.trojan)
        let secret = try TrojanCredentials(serverName: "edge.example", password: UUID().uuidString)
        let engine = try RipdpiEngine(selected, credentials: secret)
        engine.stop()
    }

    func testTrojanUDPThroughPacketEngine() throws {
        let env = ProcessInfo.processInfo.environment
        let port = try XCTUnwrap(env["RIPDPI_TEST_TROJAN_PORT"].flatMap(UInt16.init))
        let target = try XCTUnwrap(env["RIPDPI_TEST_UDP_PORT"].flatMap(UInt16.init))
        let root = try String(contentsOfFile: XCTUnwrap(env["RIPDPI_TEST_CA"]), encoding: .utf8)
        let secret = try TrojanCredentials(serverName: XCTUnwrap(env["RIPDPI_TEST_TLS_NAME"]),
                                           password: XCTUnwrap(env["RIPDPI_TEST_PASSWORD"]), rootPEM: root)
        let config = try TunnelConfiguration(profile(port))
        let engine = try RipdpiEngine(config, credentials: secret)
        defer { engine.stop() }
        let done = expectation(description: "Trojan UDP reply")
        DispatchQueue.global().async {
            defer { done.fulfill() }
            let packet = Data([69, 0, 0, 32, 0, 0, 64, 0, 64, 17, 177, 126, 10, 77, 0, 1, 127, 0, 0, 1,
                               195, 81, UInt8(target >> 8), UInt8(truncatingIfNeeded: target), 0, 12, 0, 0, 1, 2, 3, 4])
            do {
                try engine.write(packet)
                let reply = try engine.read()
                guard reply.count == packet.count else { return XCTFail("Unexpected reply size") }
                XCTAssertEqual(reply[12..<20], Data([127, 0, 0, 1, 10, 77, 0, 1]))
                XCTAssertEqual(reply[20..<22], packet[22..<24])
                XCTAssertEqual(reply[22..<24], packet[20..<22])
                XCTAssertEqual(reply.suffix(4), packet.suffix(4))
                XCTAssertNil(engine.udpFailure)
            } catch { XCTFail("Trojan UDP failed") }
        }
        wait(for: [done], timeout: 10)
    }

    func testRestartRequiresANewSecretLookup() throws {
        let config = try TunnelConfiguration(profile(443))
        let control = DispatchQueue(label: "trojan.restart")
        let pump = PacketPump(control: control,
                              nextBatch: { _ in }, deliver: { _, _ in true }, failed: { _ in XCTFail() })
        try control.sync {
            defer { pump.stop() }
            try pump.start(config, reconnect: false) {
                try TrojanCredentials(serverName: "localhost", password: "test")
            }
            XCTAssertNotNil(pump.stats.queueDrops)
            XCTAssertThrowsError(try pump.start(config, reconnect: true) { throw RipdpiError.invalidConfiguration })
            XCTAssertNil(pump.stats.queueDrops)
        }
    }
}
