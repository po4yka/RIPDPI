import Network
import NetworkExtension
import XCTest
@testable import RipdpiKit

private let syn = Data([
    69, 0, 0, 40, 0, 0, 64, 0, 64, 6, 110, 125, 10, 77, 0, 1, 192, 0, 2, 5,
    156, 64, 1, 187, 0, 0, 0, 0, 0, 0, 0, 0, 80, 2, 255, 255, 69, 148, 0, 0
])

final class PacketTunnelTests: XCTestCase {
    private func configuration(
        server: String = "192.0.2.1", port: Any = 1080, dns: String = "192.0.2.53"
    ) throws -> TunnelConfiguration {
        let tunnel = NETunnelProviderProtocol()
        tunnel.serverAddress = server
        tunnel.providerConfiguration = ["port": port, "dns": dns]
        return try TunnelConfiguration(tunnel)
    }

    func testDefaultRoutesAndDNSExcludeOnlyProxy() throws {
        let settings = try configuration().networkSettings()
        XCTAssertEqual(settings.mtu, 1500)
        let ipv4 = try XCTUnwrap(settings.ipv4Settings)
        XCTAssertEqual(ipv4.addresses, ["10.77.0.1"])
        XCTAssertEqual(ipv4.includedRoutes?.map(\.destinationSubnetMask), ["0.0.0.0"])
        XCTAssertEqual(ipv4.excludedRoutes?.map(\.destinationAddress), ["192.0.2.1"])
        XCTAssertEqual(ipv4.excludedRoutes?.map(\.destinationSubnetMask), ["255.255.255.255"])
        let ipv6 = try XCTUnwrap(settings.ipv6Settings)
        XCTAssertEqual(ipv6.addresses, ["fd77::1"])
        XCTAssertEqual(ipv6.includedRoutes?.map(\.destinationNetworkPrefixLength), [0])
        XCTAssertEqual(settings.dnsSettings?.servers, ["192.0.2.53"])
        XCTAssertEqual(settings.dnsSettings?.matchDomains, [""])
    }

    func testIPv6ResolverStaysInsideTunnelForBothServerFamilies() throws {
        let dns = "2001:db8::53"
        let config = try configuration(server: "proxy.example", dns: dns)
        XCTAssertThrowsError(try config.resolved(using: ["2001:DB8:0:0::53"]))
        for server in ["192.0.2.8", "2001:db8::8"] {
            let settings = try config.resolved(using: [dns, server]).networkSettings()
            XCTAssertEqual(settings.dnsSettings?.servers, [dns])
            XCTAssertEqual(settings.dnsSettings?.matchDomains, [""])
            let v4 = settings.ipv4Settings?.excludedRoutes?.map(\.destinationAddress) ?? []
            let v6 = settings.ipv6Settings?.excludedRoutes?.map(\.destinationAddress) ?? []
            XCTAssertEqual(v4 + v6, [server])
        }
        for invalid in [dns, "2001:DB8::53", "::", "::1", "::ffff:192.0.2.53", "fe80::1%1", "fd77::4", "ff02::1"] {
            XCTAssertThrowsError(try configuration(server: dns, dns: invalid))
        }
        let translated = "64:ff9b::c000:235"
        XCTAssertThrowsError(try configuration(server: "192.0.2.53", dns: translated))
        XCTAssertEqual(TunnelConfiguration.candidates(["192.0.2.53", "192.0.2.1"], dns: translated), ["192.0.2.1"])
    }

    func testAllResolversAreDistinctAndOnlyTheChosenServerGetsAnExclusion() throws {
        let list = "192.0.2.53,2001:db8::54,64:ff9b::c000:237"
        XCTAssertEqual(TunnelConfiguration.canonicalDNS("192.0.2.53, 2001:DB8::54 ,64:ff9b::192.0.2.55"), list)
        XCTAssertEqual(TunnelConfiguration.candidates(["2001:db8::54", "192.0.2.7"],
                                                      dns: "192.0.2.53, 2001:db8::54"), ["192.0.2.7"])
        let config = try configuration(server: "relay.example", dns: list)
        let aliases = ["64:ff9b::c000:235", "2001:DB8::54", "192.0.2.55"]
        XCTAssertThrowsError(try config.resolved(using: aliases))
        let selected = try config.resolved(using: aliases + ["2001:db8::7"])
        for (index, address) in list.components(separatedBy: ",").enumerated() {
            let settings = try selected.networkSettings(resolverIndex: index)
            XCTAssertEqual(settings.dnsSettings?.servers, [address])
            XCTAssertEqual(settings.dnsSettings?.matchDomains, [""])
            XCTAssertEqual(settings.ipv6Settings?.excludedRoutes?.map(\.destinationAddress), ["2001:db8::7"])
            XCTAssertTrue(settings.ipv4Settings?.excludedRoutes?.isEmpty ?? true)
            XCTAssertThrowsError(try configuration(server: address, dns: list))
        }
        XCTAssertThrowsError(try selected.networkSettings(resolverIndex: 3))
        XCTAssertThrowsError(try configuration(server: "192.0.2.55", dns: list))
        for invalid in ["", "192.0.2.53,", ",192.0.2.53", "192.0.2.53, 192.0.2.54",
                        "192.0.2.53,fd77::1", "192.0.2.53,64:ff9b::c000:235", "2001:db8::1,2001:0DB8::1",
                        list + ",192.0.2.56"] {
            XCTAssertThrowsError(try configuration(dns: invalid))
        }
    }

    func testDomainResolutionPinsOnlyTheChosenServerForOneSession() throws {
        let config = try configuration(server: "proxy.example")
        XCTAssertThrowsError(try config.networkSettings())
        XCTAssertThrowsError(try RipdpiEngine(config, credentials: nil))
        XCTAssertThrowsError(try RipdpiEngine(server: config.server, port: config.port))
        let invalid = ["::1", "::", "fd77::2", "::ffff:192.0.2.9", "64:ff9b::c000:235", "fe80::1", "ff02::5", "192.0.2.53", "127.0.0.1", "0.0.0.0", "10.77.0.18",
                       "224.0.0.1", "169.254.1.1", "1.2.03.4", "bad"]
        XCTAssertThrowsError(try config.resolved(using: invalid))
        let chosen = try config.resolved(using: invalid + ["192.0.2.7", "192.0.2.9"])
        XCTAssertEqual(chosen.server, "proxy.example")
        let routes = try chosen.networkSettings()
        XCTAssertEqual(routes.tunnelRemoteAddress, "192.0.2.7")
        XCTAssertEqual(routes.ipv4Settings?.excludedRoutes?.map(\.destinationAddress), ["192.0.2.7"])
        XCTAssertEqual(try chosen.resolved(using: ["192.0.2.8"]).address, "192.0.2.7")
        XCTAssertEqual(try config.resolved(using: ["192.0.2.8"]).address, "192.0.2.8")
        XCTAssertEqual(try configuration().resolveAddresses(), ["192.0.2.1"])
    }

    func testIPv6ExcludesOnlyTheSelectedHost() throws {
        let config = try configuration(server: "2001:db8::1")
        let settings = try config.networkSettings()
        XCTAssertEqual(settings.tunnelRemoteAddress, "2001:db8::1")
        XCTAssertTrue(settings.ipv4Settings?.excludedRoutes?.isEmpty ?? true)
        XCTAssertEqual(settings.ipv6Settings?.excludedRoutes?.map(\.destinationAddress), ["2001:db8::1"])
        XCTAssertEqual(settings.ipv6Settings?.excludedRoutes?.map(\.destinationNetworkPrefixLength), [128])
        XCTAssertEqual(settings.dnsSettings?.servers, ["192.0.2.53"])
        for ip in ["::", "::1", "fe80::2", "fe80::2%en0", "ff02::1", "fd77::9", "::ffff:192.0.2.9",
                   "64:ff9b::c000:235", "64:ff9b::7f00:1", "2001:db8::1%4", "2001:db8::1\0a"] {
            XCTAssertThrowsError(try configuration(server: ip), ip)
        }
    }

    func testCandidatesInterleaveFamiliesAndSkipUnsafeDuplicates() throws {
        let answers = ["::", "2001:DB8::1", "2001:db8:0:0::1", "2001:db8::2", "192.0.2.53", "192.0.2.4"]
        XCTAssertEqual(TunnelConfiguration.candidates(answers, dns: "192.0.2.53"),
                       ["2001:db8::1", "192.0.2.4", "2001:db8::2"])
        let many = (1...20).map { "192.0.2.\($0)" } + ["2001:db8::1"]
        let candidates = TunnelConfiguration.candidates(many, dns: nil)
        XCTAssertEqual(candidates.count, 8)
        XCTAssertEqual(candidates[1], "2001:db8::1")
    }

    func testTCPSelectionFallsBackToAnIPv6ListenerWithoutSendingData() async throws {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: .ipv6(.loopback), port: .any)
        let listener = try NWListener(using: parameters)
        let ready = expectation(description: "listening")
        let closed = expectation(description: "probe closed")
        let queue = DispatchQueue(label: "selection.listener")
        listener.stateUpdateHandler = { state in
            if case .ready = state { ready.fulfill() }
        }
        listener.newConnectionHandler = { connection in
            connection.start(queue: queue)
            connection.receive(minimumIncompleteLength: 1, maximumLength: 1) { data, _, _, _ in
                XCTAssertTrue(data?.isEmpty ?? true)
                connection.cancel()
                closed.fulfill()
            }
        }
        listener.start(queue: queue)
        defer { listener.cancel() }
        await fulfillment(of: [ready], timeout: 5)
        let port = try XCTUnwrap(listener.port)
        let winner = try await TunnelConfiguration.race(["127.0.0.1", "::1"], port: port)
        XCTAssertEqual(winner, "::1")
        await fulfillment(of: [closed], timeout: 5)
    }

    func testReachableAlternativeWinsAndCancelsStalledFirstProbe() async throws {
        let cancelled = expectation(description: "probe cancelled")
        let winner = try await TunnelConfiguration.race(["2001:db8::1", "192.0.2.1"]) { ip in
            if ip == "192.0.2.1" { return true }
            do { try await Task.sleep(for: .seconds(10)) }
            catch { cancelled.fulfill() }
            return false
        }
        XCTAssertEqual(winner, "192.0.2.1")
        await fulfillment(of: [cancelled], timeout: 1)
        do {
            _ = try await TunnelConfiguration.race(["192.0.2.1", "2001:db8::1"]) { _ in false }
            XCTFail("No candidate accepted TCP")
        } catch RipdpiError.startFailed {}
    }

    func testHostnamesRejectAmbiguousNumericAndNonDNSInputs() {
        XCTAssertEqual(TunnelConfiguration.canonicalHostname("PROXY.example."), "proxy.example")
        for raw in ["127.1", "0x7f.0x1", "012.0.0.1", "123.45", "foo.localhost", "localhost",
                    "-bad.example", "a..b", "a.b.", "🦊.example", "host.example:443", "host.example\0x"] {
            XCTAssertThrowsError(try configuration(server: raw))
        }
    }

    func testStopBeforeLookupPreventsTheDNSRequest() throws {
        let config = try configuration(server: "example.org")
        let request = ServerLookup()
        let control = DispatchQueue(label: "test.control")
        let worker = DispatchQueue(label: "test.worker")
        worker.suspend()
        control.sync {
            request.start(config, on: control, worker: worker, resolve: {
                XCTFail("Cancelled lookup sent DNS")
                throw RipdpiError.startFailed
            }) { _ in XCTFail("Stopped session resumed") }
            request.cancel()
        }
        worker.resume()
        worker.sync {}
        control.sync {}
    }

    func testTimeoutRejectsTheLateAnswer() throws {
        let request = ServerLookup()
        let control = DispatchQueue(label: "test.control")
        let worker = DispatchQueue(label: "test.worker")
        let started = DispatchSemaphore(value: 0)
        let release = DispatchSemaphore(value: 0)
        let timedOut = expectation(description: "timeout")
        timedOut.assertForOverFulfill = true
        let config = try configuration()
        control.sync {
            request.start(config, on: control, worker: worker, timeout: .milliseconds(10), resolve: {
                started.signal()
                _ = release.wait(timeout: .now() + 3)
                return ["192.0.2.1"]
            }) { result in
                if case .success = result { XCTFail("Late answer accepted") }
                timedOut.fulfill()
            }
            XCTAssertEqual(started.wait(timeout: .now() + 2), .success)
        }
        wait(for: [timedOut], timeout: 2)
        release.signal()
        worker.sync {}
        control.sync {}
    }

    func testInvalidProfilesCannotStart() {
        for port in [0, -1, 65536, true, 12.5, "1080"] as [Any] {
            XCTAssertThrowsError(try configuration(port: port))
        }
        for server in ["0.0.0.0", "example..org", "10.77.0.1", "127.0.0.1\0x", "224.0.0.1"] {
            XCTAssertThrowsError(try configuration(server: server))
            XCTAssertThrowsError(try RipdpiEngine(server: server, port: 1080))
        }
        for dns in ["192.0.2.1", "10.77.0.1", "127.0.0.1", "169.254.1.2", "example.org"] {
            XCTAssertThrowsError(try configuration(dns: dns))
        }
    }

    func testStopUnblocksReaderAndRetiresHandle() throws {
        let engine = try RipdpiEngine(server: "127.0.0.1", port: 1080)
        XCTAssertEqual(engine.queueDrops, 0)
        XCTAssertThrowsError(try engine.write(Data()))
        XCTAssertThrowsError(try engine.write(Data(repeating: 0x45, count: 1501)))
        let started = expectation(description: "read begins")
        let stopped = expectation(description: "read returns")
        DispatchQueue.global().async {
            started.fulfill()
            do {
                _ = try engine.read()
                XCTFail("Stopped engine returned a packet")
            } catch {
                XCTAssertEqual(error as? RipdpiError, .stopped)
            }
            stopped.fulfill()
        }
        wait(for: [started], timeout: 2)
        XCTAssertTrue(engine.stopAndReport())
        XCTAssertNil(engine.queueDrops)
        wait(for: [stopped], timeout: 2)
        engine.stop()
        XCTAssertThrowsError(try engine.write(syn))
    }

    func testReconnectDiscardsOldBatchAndReturnsSynAck() throws {
        let queue = DispatchQueue(label: "test.reconnect")
        let config = try configuration(server: "127.0.0.1")
        let received = expectation(description: "SYN-ACK from Rust")
        var batch: PacketPump.Batch?
        let pump = PacketPump(control: queue, nextBatch: { next in
            XCTAssertNil(batch)
            batch = next
        }, deliver: { packets, protocols in
            XCTAssertEqual(protocols, [NSNumber(value: AF_INET)])
            guard let reply = packets.first, reply.count >= 40 else { return false }
            XCTAssertEqual(reply[12..<20], Data([192, 0, 2, 5, 10, 77, 0, 1]))
            XCTAssertEqual(reply[20..<24], Data([1, 187, 156, 64]))
            XCTAssertEqual(reply[28..<32], Data([0, 0, 0, 1]))
            XCTAssertEqual(reply[33] & 0x12, 0x12)
            received.fulfill()
            return true
        }, failed: { XCTFail("Unexpected pump failure: \($0)") })
        defer { queue.sync { pump.stop() } }
        try queue.sync {
            try pump.start(config, reconnect: false)
            pump.stop()
            try pump.start(config, reconnect: true)
            let stale = try XCTUnwrap(batch)
            batch = nil
            stale([Data()], [NSNumber(value: AF_INET)])
        }
        try queue.sync {
            let active = try XCTUnwrap(batch)
            batch = nil
            active([syn], [NSNumber(value: AF_INET)])
        }
        wait(for: [received], timeout: 5)
        let snapshot = try queue.sync { try XCTUnwrap(pump.stats.snapshot()) }
        let stats = try JSONDecoder().decode([String: UInt64].self, from: snapshot)
        XCTAssertEqual(stats["reconnects"], 1)
        XCTAssertEqual(stats["stalePackets"], 1)
        XCTAssertEqual(stats["stopFailures"], 0)
        XCTAssertEqual(stats["queueDrops"], 0)
        XCTAssertGreaterThanOrEqual(try XCTUnwrap(stats["receivedBytes"]), 40)
    }

    func testRepeatedStopAndPathReplacementRetireWorkerStatistics() throws {
        let config = try configuration(server: "127.0.0.1")
        let queue = DispatchQueue(label: "test.replacements")
        let pump = PacketPump(control: queue, nextBatch: { _ in }, deliver: { _, _ in true },
                              failed: { XCTFail("Unexpected failure: \($0)") })
        try queue.sync {
            var ids = Set<UInt64>()
            for attempt in 0..<30 {
                try pump.start(config, reconnect: false)
                XCTAssertTrue(ids.insert(try XCTUnwrap(pump.stats.workerID)).inserted)
                if attempt < 20 {
                    try pump.start(config, reconnect: true)
                    XCTAssertTrue(ids.insert(try XCTUnwrap(pump.stats.workerID)).inserted)
                    XCTAssertNil(pump.stats.udpFailure)
                    XCTAssertNil(pump.stats.dnsFailure)
                }
                pump.stop()
                XCTAssertNil(pump.stats.workerID)
            }
            XCTAssertEqual(pump.stats.reconnects, 20)
            XCTAssertEqual(pump.stats.stopFailures, 0)
        }
    }

    func testPartialBatchCountsOnlyAcceptedPackets() throws {
        let queue = DispatchQueue(label: "test.partial")
        let failed = expectation(description: "invalid second packet")
        let config = try configuration(server: "127.0.0.1")
        let pump = PacketPump(control: queue, nextBatch: { next in
            next([syn, Data()], [NSNumber(value: AF_INET), NSNumber(value: AF_INET)])
        }, deliver: { _, _ in true }, failed: { error in
            XCTAssertEqual(error as? RipdpiError, .invalidPacket)
            failed.fulfill()
        })
        defer { queue.sync { pump.stop() } }
        try queue.sync { try pump.start(config, reconnect: false) }
        wait(for: [failed], timeout: 5)
        let stats = queue.sync { pump.stats }
        XCTAssertEqual(stats.sentPackets, 1)
        XCTAssertEqual(stats.sentBytes, UInt64(syn.count))
        XCTAssertEqual(stats.stalePackets, 0)
    }

    func testWriteRejectionFailsTheSession() throws {
        let queue = DispatchQueue(label: "test.write")
        let config = try configuration(server: "127.0.0.1")
        let rejected = expectation(description: "packet flow refused output")
        var sent = false
        let pump = PacketPump(control: queue, nextBatch: { next in
            guard !sent else { return }
            sent = true
            next([syn], [NSNumber(value: AF_INET)])
        }, deliver: { _, _ in false }, failed: { error in
            XCTAssertEqual(error as? RipdpiError, .packetFlowFailed)
            rejected.fulfill()
        })
        defer { queue.sync { pump.stop() } }
        try queue.sync { try pump.start(config, reconnect: false) }
        wait(for: [rejected], timeout: 5)
        XCTAssertEqual(queue.sync { pump.stats.receivedPackets }, 0)
    }

    private func remoteEngine() throws -> RipdpiEngine {
        let environment = ProcessInfo.processInfo.environment
        let host = try XCTUnwrap(environment["RIPDPI_TEST_SOCKS_HOST"])
        XCTAssertFalse(host.hasPrefix("127."))
        let port = try XCTUnwrap(environment["RIPDPI_TEST_SOCKS_PORT"].flatMap(UInt16.init))
        return try RipdpiEngine(server: host, port: port)
    }

    private func ipv6Engine() throws -> RipdpiEngine {
        let port = try XCTUnwrap(ProcessInfo.processInfo.environment["RIPDPI_TEST_IPV6_PORT"].flatMap(UInt16.init))
        return try RipdpiEngine(server: "::1", port: port)
    }

    func testRemoteTCPConnect() throws { try checkTCP(remoteEngine()) }
    func testIPv6TCPConnect() throws { try checkTCP(ipv6Engine()) }

    private func checkTCP(_ engine: RipdpiEngine) throws {
        defer { engine.stop() }
        let received = expectation(description: "SOCKS CONNECT payload")
        DispatchQueue.global().async {
            defer { received.fulfill() }
            do {
                try engine.write(syn)
                let reply = try engine.read()
                guard reply.count >= 40, reply[33] & 0x12 == 0x12 else { return XCTFail("Missing SYN-ACK") }
                var ack = syn
                ack[27] = 1
                let next = reply[24..<28].reduce(UInt32(0)) { ($0 << 8) | UInt32($1) } &+ 1
                ack.replaceSubrange(28..<32, with: withUnsafeBytes(of: next.bigEndian) { Array($0) })
                ack[33] = 0x10
                ack[36] = 0
                ack[37] = 0
                var sum = 6 + 20
                for i in stride(from: 12, to: 40, by: 2) {
                    sum += Int(ack[i]) * 256 + Int(ack[i + 1])
                }
                while sum > 65535 { sum = (sum & 65535) + (sum >> 16) }
                ack[36] = UInt8(255 - (sum >> 8))
                ack[37] = UInt8(255 - (sum & 255))
                try engine.write(ack)
                var payload = Data()
                while payload.count < 6 {
                    let packet = try engine.read()
                    guard packet.count >= 40, packet[9] == 6, packet[33] & 4 == 0 else {
                        return XCTFail("TCP connection failed")
                    }
                    payload.append(packet.dropFirst(20 + Int(packet[32] >> 4) * 4))
                }
                XCTAssertEqual(payload, Data("ripdpi".utf8))
            } catch {
                XCTFail("TCP exchange failed: \(error)")
            }
        }
        wait(for: [received], timeout: 10)
    }

    private var dnsQuery: Data {
        return Data([
            69, 0, 0, 57, 0, 0, 64, 0, 64, 17, 110, 49, 10, 77, 0, 1, 192, 0, 2, 53,
            195, 80, 0, 53, 0, 37, 0, 0,
            172, 171, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0,
            6, 114, 105, 112, 100, 112, 105, 4, 116, 101, 115, 116, 0, 0, 1, 0, 1
        ])
    }

    private var dnsQuery6: Data {
        var query = Data([0x60, 0, 0, 0, 0, 37, 17, 64])
        query.append(IPv6Address("fd77::1")!.rawValue)
        query.append(IPv6Address("2001:db8::53")!.rawValue)
        query.append(contentsOf: [195, 80, 0, 53, 0, 37, 0x3b, 0xbc])
        query.append(dnsQuery.dropFirst(28))
        return query
    }

    func testWorkerFailuresThroughSOCKS() throws {
        let port = try XCTUnwrap(ProcessInfo.processInfo.environment["RIPDPI_TEST_FAILURE_PORT"].flatMap(Int.init))
        let queue = DispatchQueue(label: "test.failures")
        var batch: PacketPump.Batch?
        let pump = PacketPump(control: queue, nextBatch: { batch = $0 }, deliver: { _, _ in true },
                              failed: { XCTFail("Unexpected failure: \($0)") })
        defer { queue.sync { pump.stop() } }
        var switched: XCTestExpectation?
        var requested = [Int]()
        pump.applyDNS = { index, done in
            requested.append(index)
            done(requested.count == 3 ? RipdpiError.startFailed : nil)
            switched?.fulfill()
        }
        for code: UInt32 in 1...8 {
            let ipv6 = code == 7
            let list = code >= 6 ? "192.0.2.53,2001:db8::53,192.0.2.54" : "192.0.2.53"
            let config = try configuration(server: "127.0.0.1", port: port, dns: list)
            let update = code >= 6 ? expectation(description: "DNS update without a stats poll") : nil
            try queue.sync {
                switched = update
                try pump.start(config, reconnect: code > 1 && code != 8)
                XCTAssertNil(pump.stats.udpFailure)
                XCTAssertNil(pump.stats.dnsFailure)
                // Retire the outstanding read from the previous worker.
                if code > 1 { try XCTUnwrap(batch)([], []) }
            }
            try queue.sync {
                try XCTUnwrap(batch)([ipv6 ? dnsQuery6 : dnsQuery], [NSNumber(value: ipv6 ? AF_INET6 : AF_INET)])
            }
            if let update {
                wait(for: [update], timeout: 8)
                queue.sync {
                    XCTAssertEqual(pump.stats.dnsResolverIndex, code == 8 ? 0 : Int(code - 5))
                    XCTAssertEqual(pump.stats.dnsSwitches, code == 8 ? 0 : 1)
                }
            }
            let deadline = ProcessInfo.processInfo.systemUptime + (code == 3 ? 14 : 8)
            var failure: TunnelFailure?
            repeat {
                Thread.sleep(forTimeInterval: 0.02)
                failure = queue.sync { code <= 5 ? pump.stats.udpFailure : pump.stats.dnsFailure }
            } while failure == nil && ProcessInfo.processInfo.systemUptime < deadline
            let event = try XCTUnwrap(failure, "Missing failure code \(code)")
            XCTAssertEqual(event.code, code)
            XCTAssertEqual(event.count, 1)
            XCTAssertGreaterThan(event.atMillis, 0)
            if code > 5 { XCTAssertNil(queue.sync { pump.stats.udpFailure }) }
        }
        XCTAssertEqual(queue.sync { requested }, [1, 2, 1])
    }

    func testDNSExchangeThroughSOCKS() throws { try checkDNS(remoteEngine()) }
    func testDNSExchangeThroughIPv6SOCKS() throws { try checkDNS(ipv6Engine()) }

    func testIPv6DNSThroughIPv4SOCKS() throws { try checkDNS(remoteEngine(), ipv6: true) }
    func testIPv6DNSThroughIPv6SOCKS() throws { try checkDNS(ipv6Engine(), ipv6: true) }

    private func checkDNS(_ engine: RipdpiEngine, ipv6: Bool = false) throws {
        defer { engine.stop() }
        let query = ipv6 ? dnsQuery6 : dnsQuery
        try engine.write(query)
        let received = expectation(description: "DNS A response")
        DispatchQueue.global().async {
            defer { received.fulfill() }
            do {
                let reply = try engine.read()
                let udp = ipv6 ? 40 : 20
                let source = ipv6 ? 8 : 12
                let destination = ipv6 ? 24 : 16
                guard reply.count >= query.count + 16 else { return XCTFail("Incomplete answer") }
                XCTAssertEqual(reply[0] >> 4, query[0] >> 4)
                XCTAssertEqual(reply[ipv6 ? 6 : 9], 17)
                XCTAssertEqual(reply[source..<destination], query[destination..<udp])
                XCTAssertEqual(reply[destination..<udp], query[source..<destination])
                XCTAssertEqual(reply[udp..<(udp + 4)], Data([0, 53, 195, 80]))
                XCTAssertEqual(reply[(udp + 8)..<(udp + 10)], Data([172, 171]))
                XCTAssertEqual(reply[udp + 10] & 0x80, 0x80)
                XCTAssertEqual(reply[(udp + 14)..<(udp + 16)], Data([0, 1]))
                XCTAssertEqual(reply.suffix(4), Data([203, 0, 113, 7]))
            } catch {
                XCTFail("DNS read failed: \(error)")
            }
        }
        wait(for: [received], timeout: 10)
    }

    func testLoopbackThroughput() throws {
        let port = try XCTUnwrap(ProcessInfo.processInfo.environment["RIPDPI_TEST_LOOPBACK_PORT"].flatMap(UInt16.init))
        let engine = try RipdpiEngine(server: "127.0.0.1", port: port)
        defer { engine.stop() }
        let finished = expectation(description: "UDP echo")
        DispatchQueue.global().async {
            defer { finished.fulfill() }
            var packet = Data([
                69, 0, 4, 204, 0, 0, 64, 0, 64, 17, 105, 206, 10, 77, 0, 1, 192, 0, 2, 5,
                195, 81, 0, 7, 4, 184, 0, 0
            ])
            packet.append(Data(count: 1200))
            let start = ProcessInfo.processInfo.systemUptime
            do {
                for id in 0..<1024 {
                    packet[28] = UInt8(id >> 8)
                    packet[29] = UInt8(truncatingIfNeeded: id)
                    try engine.write(packet)
                    let reply = try engine.read()
                    guard reply.count == packet.count, reply.dropFirst(28) == packet.dropFirst(28),
                          reply[12..<24] == Data([192, 0, 2, 5, 10, 77, 0, 1, 0, 7, 195, 81]) else {
                        return XCTFail("Invalid UDP echo")
                    }
                }
                let elapsed = ProcessInfo.processInfo.systemUptime - start
                let snapshot = try XCTUnwrap(TunnelStats().snapshot())
                let metrics = try JSONDecoder().decode([String: UInt64].self, from: snapshot)
                let bytes = try XCTUnwrap(metrics["physicalFootprint"])
                print("UDP echo 1024 x 1200 bytes in \(elapsed) s, test process footprint \(bytes) bytes")
            } catch {
                XCTFail("UDP echo failed: \(error)")
            }
        }
        wait(for: [finished], timeout: 30)
    }
}
