import CRipdpi
import Foundation
import os

/// Use separate background queues for blocking reads and writes. Stop wakes both.
public final class RipdpiEngine: Sendable {
    public static let mtu = 1500
    private let handle: OSAllocatedUnfairLock<UInt64>

    public init(server: String, port: UInt16) throws {
        guard TunnelConfiguration.validAddress(server), port > 0 else {
            throw RipdpiError.invalidConfiguration
        }
        let id = ripdpi_start(server, port)
        guard id != 0 else { throw RipdpiError.startFailed }
        handle = OSAllocatedUnfairLock(initialState: id)
    }

    deinit {
        let id = handle.withLock { $0 }
        if id != 0 {
            DispatchQueue.global().async { _ = Self.stopWorker(id) }
        }
    }

    var queueDrops: UInt64? {
        handle.withLock { id in
            guard id != 0 else { return nil }
            let count = ripdpi_queue_drops(id)
            return count == .max ? nil : count
        }
    }

    var udpFailure: TunnelFailure? {
        handle.withLock { id in
            let failure = ripdpi_udp_failure(id)
            guard failure.count > 0 else { return nil }
            return TunnelFailure(code: failure.code, atMillis: failure.at_millis, count: failure.count)
        }
    }

    public func stop() {
        _ = stopAndReport()
    }

    private static func stopWorker(_ id: UInt64) -> Bool {
        let stopped = ripdpi_stop(id) == 0
        if !stopped { Logger().error("The packet worker did not stop cleanly.") }
        return stopped
    }

    func stopAndReport() -> Bool {
        handle.withLock { id in
            guard id != 0 else { return true }
            defer { id = 0 }
            return Self.stopWorker(id)
        }
    }

    public func read() throws -> Data {
        let id = handle.withLock { $0 }
        guard id != 0 else { throw RipdpiError.stopped }
        var packet = Data(count: Self.mtu)
        let count = packet.withUnsafeMutableBytes {
            ripdpi_read(id, $0.bindMemory(to: UInt8.self).baseAddress, $0.count)
        }
        guard count > 0, count <= Self.mtu else { throw RipdpiError.stopped }
        packet.count = Int(count)
        return packet
    }

    public func write(_ packet: Data) throws {
        guard packet.count <= Self.mtu, packet.family != nil else { throw RipdpiError.invalidPacket }
        let id = handle.withLock { $0 }
        guard id != 0 else { throw RipdpiError.stopped }
        let count = packet.withUnsafeBytes {
            ripdpi_write(id, $0.bindMemory(to: UInt8.self).baseAddress, $0.count)
        }
        guard count == packet.count else { throw RipdpiError.stopped }
    }
}

extension Data {
    var family: Int32? {
        guard let first else { return nil }
        switch first >> 4 {
        case 4 where count >= 20: return AF_INET
        case 6 where count >= 40: return AF_INET6
        default: return nil
        }
    }
}
