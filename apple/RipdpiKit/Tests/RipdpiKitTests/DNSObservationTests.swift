import XCTest
@testable import RipdpiKit

final class DNSObservationTests: XCTestCase {
    private let resolver = "192.0.2.53"

    private func packet(reply: Bool = false, id: UInt8 = 1, rcode: UInt8 = 0) -> Data {
        let client: [UInt8] = [10, 77, 0, 1]
        let server: [UInt8] = [192, 0, 2, 53]
        var data = Data([0x45, 0, 0, 47, 0, 0, 0x40, 0, 64, 17, 0, 0])
        data.append(contentsOf: reply ? server + client : client + server)
        data.append(contentsOf: reply ? [0, 53, 0xc0, 1] : [0xc0, 1, 0, 53])
        data.append(contentsOf: [0, 27, 0, 0])
        data.append(contentsOf: [0, id, reply ? 0x81 : 1, rcode, 0, 1, 0, 0, 0, 0, 0, 0])
        data.append(contentsOf: [1, 97, 0, 0, 1, 0, 1])
        return data
    }

    private func packet6(reply: Bool = false, rcode: UInt8 = 0) -> Data {
        let client: [UInt8] = [0xfd, 0x77] + Array(repeating: 0, count: 13) + [1]
        let server: [UInt8] = [0x20, 1, 0x0d, 0xb8] + Array(repeating: 0, count: 11) + [0x53]
        var data = Data([0x60, 0, 0, 0, 0, 27, 17, 64])
        data.append(contentsOf: reply ? server + client : client + server)
        data.append(packet(reply: reply, rcode: rcode).dropFirst(20))
        return data
    }

    func testIPv6MatchesBothFullAddressesAndRejectsTruncatedAndUnrelatedReplies() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: "2001:db8::53", now: { time })
        let query = packet6()
        dns.send(query) {}
        let reply = packet6(reply: true, rcode: 5)
        for index in [5, 6, 23, 39, 41, 43, 45, 49] {
            var invalid = reply
            invalid[index] ^= 1
            dns.received(invalid)
        }
        for size in 0..<reply.count { dns.received(reply.prefix(size)) }
        dns.received(packet(reply: true, rcode: 2))
        XCTAssertNil(dns.failure)
        dns.received((Data([0]) + reply).dropFirst())
        XCTAssertEqual(dns.failure?.code, 8)
        dns.send(query) {}
        time = 5000
        XCTAssertEqual(dns.failure?.code, 6)
        XCTAssertEqual(dns.failure?.count, 2)
    }

    func testIPv6OptionsAndFragmentBounds() {
        let dns = DNSObservation(resolver: "2001:db8::53")
        dns.send(packet6()) {}
        var reply = packet6(reply: true, rcode: 2)
        reply[6] = 44
        reply[5] += 16
        reply.insert(contentsOf: [60, 0, 0, 8, 0, 0, 0, 1, 17, 0, 0, 0, 0, 0, 0, 0], at: 40)
        dns.received(reply)
        reply[43] = 0
        reply[49] = 255
        dns.received(reply)
        XCTAssertNil(dns.failure)
        reply[49] = 0
        dns.received(reply)
        XCTAssertEqual(dns.failure?.code, 7)
    }

    func testRotationIgnoresStaleRepliesOverlappingFailuresAndRapidWraparound() throws {
        let queue = DispatchQueue(label: "test.resolvers")
        var updates = [Int]()
        var finish: ((Error?) -> Void)?
        let dns = DNSResolvers([resolver, "2001:db8::53"], control: queue) { index, done in
            updates.append(index)
            finish = done
        }
        let first = try queue.sync {
            dns.start()
            return try XCTUnwrap(dns.observation)
        }
        first.send(packet()) {}
        first.received(packet(reply: true, rcode: 3))
        queue.sync { XCTAssertTrue(updates.isEmpty) }
        for id: UInt8 in 1...3 {
            first.send(packet(id: id)) {}
            first.received(packet(reply: true, id: id, rcode: 2))
        }
        queue.sync {
            XCTAssertEqual(updates, [1])
            XCTAssertEqual(dns.index, 0)
            finish?(nil)
        }
        let second = try queue.sync { try XCTUnwrap(dns.observation) }
        first.send(packet()) {}
        first.received(packet(reply: true, rcode: 5))
        queue.sync { XCTAssertEqual(updates, [1]) }
        second.send(packet6()) {}
        second.received(packet6(reply: true, rcode: 5))
        queue.sync {
            XCTAssertEqual(updates, [1, 0])
            finish?(nil)
        }
        let third = try queue.sync { try XCTUnwrap(dns.observation) }
        XCTAssertEqual(third.failure?.count, 4)
        third.send(packet()) {}
        third.received(packet(reply: true, rcode: 2))
        queue.sync {
            XCTAssertEqual(dns.index, 0)
            XCTAssertEqual(dns.switches, 2)
            XCTAssertEqual(updates, [1, 0])
            dns.stop()
        }
        second.send(packet6()) {}
        second.received(packet6(reply: true, rcode: 5))
        queue.sync { XCTAssertNil(dns.observation) }
    }

    func testAppliedSettingsSurviveWorkerReplacementButOldFailuresDoNot() throws {
        let queue = DispatchQueue(label: "test.restart")
        var finish: ((Error?) -> Void)?
        let dns = DNSResolvers([resolver, "2001:db8::53"], control: queue) { _, done in finish = done }
        let old = try queue.sync {
            dns.start()
            return try XCTUnwrap(dns.observation)
        }
        old.send(packet()) {}
        old.received(packet(reply: true, rcode: 2))
        try queue.sync {
            dns.stop()
            dns.start()
            try XCTUnwrap(finish)(nil)
        }
        queue.sync {
            XCTAssertEqual(dns.index, 1)
            XCTAssertNil(dns.observation?.failure)
            dns.stop()
            dns.start()
            XCTAssertEqual(dns.index, 1)
            XCTAssertEqual(dns.switches, 0)
            XCTAssertNil(dns.observation?.failure)
        }
    }

    func testRetransmissionCannotDelayAutomaticFailover() {
        var time: UInt64 = 0
        var failures = 0
        let dns = DNSObservation(resolver: resolver, onFailure: { _ in failures += 1 }, now: { time })
        dns.send(packet()) {}
        time = 4_999
        dns.send(packet()) {}
        XCTAssertNil(dns.failure)
        time = 5_000
        XCTAssertEqual(dns.failure?.code, 6)
        XCTAssertEqual(failures, 1)
    }

    func testDeadlineStartsAfterSuccessfulWrite() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time })
        dns.send(packet()) {
            time = 12_000
            XCTAssertNil(dns.failure)
        }
        time = 16_999
        XCTAssertNil(dns.failure)
        time = 17_000
        XCTAssertEqual(dns.failure?.code, 6)
        XCTAssertEqual(dns.failure?.count, 1)
    }

    func testWriteFailurePropagatesAndDoesNotArmTimeout() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time })
        XCTAssertThrowsError(try dns.send(packet()) {
            time = 10_000
            throw URLError(.cancelled)
        }) { XCTAssertEqual(($0 as? URLError)?.code, .cancelled) }
        dns.received(packet(reply: true, rcode: 2))
        time = 20_000
        XCTAssertNil(dns.failure)
    }

    func testEarlyRepliesDoNotArmAnotherTimeout() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time })
        dns.send(packet()) {
            time = 6_000
            dns.received(packet(reply: true))
        }
        dns.send(packet(id: 2)) {
            dns.received(packet(reply: true, id: 2, rcode: 5))
        }
        time = 15_000
        XCTAssertEqual(dns.failure?.code, 8)
        XCTAssertEqual(dns.failure?.count, 1)
    }

    func testOnlyUnambiguousEDNSFailuresCount() {
        for rcode: UInt8 in [2, 5] {
            var time: UInt64 = 0
            let dns = DNSObservation(resolver: resolver, now: { time })
            var reply = packet(reply: true, rcode: rcode)
            reply[39] = 1
            reply.append(contentsOf: [0, 0, 41, 4, 208, 0, 0, 0x80, 0, 0, 4, 0, 12, 0, 0])
            reply[3] = UInt8(reply.count)
            reply[25] = UInt8(reply.count - 20)
            // Extended RCODE, other sections, invalid OPT type, version or option length.
            for index in [52, 35, 37, 39, 49, 53, 57, 61] {
                var ambiguous = reply
                ambiguous[index] ^= 1
                ambiguous[29] = UInt8(index)
                dns.send(packet(id: UInt8(index))) {}
                dns.received(ambiguous)
            }
            time = 6_000
            XCTAssertNil(dns.failure)
            dns.send(packet()) {}
            dns.received(reply)
            XCTAssertEqual(dns.failure?.code, rcode == 2 ? 7 : 8)
            XCTAssertEqual(dns.failure?.count, 1)
        }
    }

    func testOnlyMatchingAnswersCountAndOnlyOnce() {
        let dns = DNSObservation(resolver: resolver, now: { 0 }, wallTime: { 1234 })
        let refused = packet(reply: true, rcode: 5)
        dns.received(refused)
        XCTAssertNil(dns.failure)
        dns.send(packet()) {}
        for index in [15, 19, 21, 23, 29, 41, 44, 46] {
            var unrelated = refused
            unrelated[index] ^= 1
            dns.received(unrelated)
            XCTAssertNil(dns.failure)
        }
        var matching = refused
        matching[41] = 65
        dns.received(matching)
        dns.received(refused)
        XCTAssertEqual(dns.failure?.code, 8)
        XCTAssertEqual(dns.failure?.atMillis, 1234)
        XCTAssertEqual(dns.failure?.count, 1)
        dns.send(packet()) {}
        dns.received(packet(reply: true, rcode: 2))
        XCTAssertEqual(dns.failure?.code, 7)
        XCTAssertEqual(dns.failure?.count, 2)
    }

    func testNormalNegativeAndTruncatedAnswersClearPendingQueries() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time })
        for code: UInt8 in [0, 3, 2] {
            dns.send(packet(id: code)) {}
            var reply = packet(reply: true, id: code, rcode: code)
            if code == 2 { reply[30] |= 2 }
            dns.received(reply)
        }
        time = 6_000
        XCTAssertNil(dns.failure)
    }

    func testRetransmitExtendsDeadlineAndLateAnswerCannotCountTwice() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time }, wallTime: { 100_000 + time })
        dns.send(packet()) {}
        time = 4_000
        dns.send(packet()) {}
        time = 8_999
        XCTAssertNil(dns.failure)
        time = 12_000
        dns.received(packet(reply: true, rcode: 2))
        XCTAssertEqual(dns.failure?.code, 6)
        XCTAssertEqual(dns.failure?.atMillis, 109_000)
        XCTAssertEqual(dns.failure?.count, 1)
        time += 5_000
        XCTAssertEqual(dns.failure?.count, 1)
    }

    func testFirstFragmentWithMatchingQuestionDoesNotReportAnErrorOrTimeout() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time })
        dns.send(packet()) {}
        var fragment = packet(reply: true, rcode: 2)
        fragment.append(contentsOf: [0, 0, 0, 0, 0])
        fragment[3] = 52
        fragment[6] = 0x20
        fragment[25] = 80
        dns.received(fragment)
        time = 6_000
        XCTAssertNil(dns.failure)
    }

    func testIgnoreInvalidHeadersLengthsFragmentsAndQuestions() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time })
        for length in 0..<47 {
            var invalid = packet().prefix(length)
            if length >= 28 {
                invalid[3] = UInt8(length)
                invalid[25] = UInt8(length - 20)
            }
            dns.send(invalid) {}
        }
        let changes: [(Int, UInt8)] = [
            (0, 0x65), (0, 0x44), (0, 0x4f), (3, 46), (6, 0x20), (7, 1), (9, 6),
            (19, 54), (23, 54), (25, 26), (30, 0x81), (30, 3), (30, 9), (33, 2),
            (40, 0xc0), (40, 64), (40, 9), (42, 7)
        ]
        for (index, value) in changes {
            var invalid = packet()
            invalid[index] = value
            dns.send(invalid) {}
        }
        time = 5_000
        XCTAssertNil(dns.failure)
    }

    func testBoundedPendingQueriesAndReuseAfterExpiry() {
        var time: UInt64 = 0
        let dns = DNSObservation(resolver: resolver, now: { time })
        var writes = 0
        for id: UInt8 in 0...200 { dns.send(packet(id: id)) { writes += 1 } }
        dns.send(Data()) { writes += 1 }
        XCTAssertEqual(writes, 202)
        time = 5_000
        XCTAssertEqual(dns.failure?.count, 128)
        dns.send(packet()) {}
        dns.received(packet(reply: true, rcode: 5))
        XCTAssertEqual(dns.failure?.count, 129)
    }

    func testConcurrentWritersReadersAndSnapshots() {
        let dns = DNSObservation(resolver: resolver, now: { 0 })
        DispatchQueue.concurrentPerform(iterations: 64) { index in
            let id = UInt8(index)
            dns.send(packet(id: id)) {}
            _ = dns.failure
            dns.received(packet(reply: true, id: id, rcode: 2))
        }
        XCTAssertEqual(dns.failure?.count, 64)
    }
}
