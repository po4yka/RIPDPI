import Foundation
import Network

final class DNSObservation {
    private struct Question: Equatable {
        let address: Data
        let port: UInt16
        let id: UInt16
        let digest: Int
    }

    private let resolver: Data?
    private let now: () -> UInt64
    private let wallTime: () -> UInt64
    private let lock = NSLock()
    private var pending: [(question: Question, deadline: UInt64?)] = []
    private let timer: DispatchSourceTimer?
    private let onFailure: ((DNSObservation) -> Void)?
    private var latest: TunnelFailure? {
        didSet { onFailure?(self) }
    }

    init(resolver: String, previous: TunnelFailure? = nil, onFailure: ((DNSObservation) -> Void)? = nil,
         now: @escaping () -> UInt64 = { DispatchTime.now().uptimeNanoseconds / 1_000_000 },
         wallTime: @escaping () -> UInt64 = { UInt64(Date().timeIntervalSince1970 * 1_000) }) {
        self.resolver = IPv4Address(resolver)?.rawValue ?? IPv6Address(resolver)?.rawValue
        self.now = now
        self.wallTime = wallTime
        self.latest = previous
        self.onFailure = onFailure
        timer = onFailure == nil ? nil : DispatchSource.makeTimerSource()
        timer?.setEventHandler { [weak self] in
            guard let self else { return }
            self.lock.withLock {
                self.expire(at: self.now())
                self.schedule()
            }
        }
        timer?.activate()
    }

    private func schedule() {
        guard let timer else { return }
        guard let deadline = pending.first?.deadline else {
            timer.schedule(deadline: .distantFuture)
            return
        }
        let time = now()
        timer.schedule(deadline: .now() + .milliseconds(Int(deadline - min(time, deadline))))
    }

    var failure: TunnelFailure? {
        lock.withLock {
            expire(at: now())
            return latest
        }
    }

    func send(_ packet: Data, write: () throws -> Void) rethrows {
        guard let (question, _) = parse(packet, reply: false) else { return try write() }
        let tracked = lock.withLock {
            expire(at: now())
            if let index = pending.firstIndex(where: { $0.question == question }) {
                if timer != nil { return false }
                pending.remove(at: index)
            }
            guard pending.count < 128 else { return false }
            // The reader can deliver a reply before the single writer returns.
            pending.append((question, nil))
            return true
        }
        guard tracked else { return try write() }
        var accepted = false
        defer {
            lock.withLock {
                guard let index = pending.firstIndex(where: { $0.question == question }) else { return }
                if accepted { pending[index].deadline = now() + 5_000 }
                else { pending.remove(at: index) }
                if index == 0 { schedule() }
            }
        }
        try write()
        accepted = true
    }

    func received(_ packet: Data) {
        guard let (question, code) = parse(packet, reply: true) else { return }
        lock.withLock {
            expire(at: now())
            guard let index = pending.firstIndex(where: { $0.question == question }) else { return }
            pending.remove(at: index)
            if index == 0 { schedule() }
            if let code {
                latest = TunnelFailure(code: code, atMillis: wallTime(), count: (latest?.count ?? 0) + 1)
            }
        }
    }

    private func expire(at time: UInt64) {
        let expired = pending.prefix { ($0.deadline ?? .max) <= time }
        guard let last = expired.last?.deadline else { return }
        // A delayed stats poll must not make an old timeout look recent.
        let wall = wallTime()
        latest = TunnelFailure(code: 6, atMillis: wall - min(wall, time - last),
                               count: (latest?.count ?? 0) + UInt64(expired.count))
        pending.removeFirst(expired.count)
    }

    private func parse(_ packet: Data, reply: Bool) -> (Question, UInt32?)? {
        func word(_ offset: Int) -> UInt16 {
            UInt16(packet[offset]) << 8 | UInt16(packet[offset + 1])
        }
        let ip = packet.startIndex
        guard let resolver, packet.count >= 20 else { return nil }
        let source: Int
        var udp: Int
        var fragmented = false
        switch (packet[ip] >> 4, resolver.count) {
        case (4, 4):
            guard packet[ip + 9] == 17, word(ip + 2) == packet.count,
                  word(ip + 6) & 0x9fff == 0 else { return nil }
            source = ip + 12
            udp = ip + Int(packet[ip] & 15) * 4
            guard udp >= ip + 20 else { return nil }
            fragmented = word(ip + 6) & 0x2000 != 0
            if fragmented && word(ip + 6) & 0x4000 != 0 { return nil }
        case (6, 16):
            guard packet.count >= 40, word(ip + 4) == packet.count - 40 else { return nil }
            source = ip + 8
            udp = ip + 40
            var next = packet[ip + 6]
            for kind: UInt8 in [0, 44, 60] where next == kind {
                guard udp + 8 <= packet.endIndex else { return nil }
                next = packet[udp]
                if kind == 44 {
                    guard word(udp + 2) <= 1 else { return nil }
                    fragmented = word(udp + 2) == 1
                    udp += 8
                } else {
                    udp += (Int(packet[udp + 1]) + 1) * 8
                }
            }
            guard next == 17 else { return nil }
        default: return nil
        }
        let remote = reply ? source : source + resolver.count
        let local = reply ? source + resolver.count : source
        let dns = udp + 8
        guard dns + 12 <= packet.endIndex,
              packet[remote..<(remote + resolver.count)] == resolver,
              word(udp + (reply ? 0 : 2)) == 53 else { return nil }
        let payload = packet.endIndex - udp
        if fragmented {
            guard reply, payload.isMultiple(of: 8),
                  word(udp + 4) > payload else { return nil }
        } else if word(udp + 4) != payload { return nil }
        let port = word(udp + (reply ? 2 : 0))
        let flags = word(dns + 2)
        guard port != 0, flags & 0xf840 == (reply ? 0x8000 : 0),
              reply || flags & 0x020f == 0, word(dns + 4) == 1,
              let (digest, end) = questionHash(packet, start: dns + 12) else { return nil }
        let address = Data(packet[local..<(local + resolver.count)])
        let question = Question(address: address, port: port, id: word(dns), digest: digest)
        // A matching reply clears the timeout even when its full RCODE is ambiguous.
        let code = flags & 0x020f
        guard reply, !fragmented, code == 2 || code == 5,
              word(dns + 6) == 0, word(dns + 8) == 0 else { return (question, nil) }
        switch word(dns + 10) {
        case 0:
            guard end == packet.endIndex else { return (question, nil) }
        case 1:
            // Only a single root-owned EDNS(0) OPT with no extended RCODE is conclusive.
            guard end + 11 <= packet.endIndex, packet[end] == 0, word(end + 1) == 41,
                  word(end + 5) == 0, word(end + 7) & 0x7fff == 0,
                  word(end + 9) == packet.endIndex - end - 11 else { return (question, nil) }
            var option = end + 11
            while option < packet.endIndex {
                guard option + 4 <= packet.endIndex else { return (question, nil) }
                option += 4 + Int(word(option + 2))
            }
            guard option == packet.endIndex else { return (question, nil) }
        default:
            return (question, nil)
        }
        return (question, code == 2 ? 7 : 8)
    }

    private func questionHash(_ packet: Data, start: Int) -> (Int, Int)? {
        var hash = Hasher()
        var cursor = start
        while cursor < packet.endIndex && cursor - start < 255 {
            let length = Int(packet[cursor])
            cursor += 1
            if length == 0 {
                guard cursor + 4 <= packet.endIndex else { return nil }
                for byte in packet[cursor..<(cursor + 4)] { hash.combine(byte) }
                return (hash.finalize(), cursor + 4)
            }
            // A single question has no preceding name to reference with a compression pointer.
            guard length <= 63, cursor + length <= packet.endIndex else { return nil }
            hash.combine(length)
            for byte in packet[cursor..<(cursor + length)] {
                hash.combine((65...90).contains(byte) ? byte + 32 : byte)
            }
            cursor += length
        }
        return nil
    }
}
