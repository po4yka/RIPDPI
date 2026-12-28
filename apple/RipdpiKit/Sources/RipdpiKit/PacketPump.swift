import Foundation

final class PacketPump {
    typealias Batch = ([Data], [NSNumber]) -> Void

    private let control: DispatchQueue
    private let reader = DispatchQueue(label: "ripdpi.packet.read")
    private let writer = DispatchQueue(label: "ripdpi.packet.write")
    private let nextBatch: (@escaping Batch) -> Void
    private let deliver: ([Data], [NSNumber]) -> Bool
    private let failed: (Error) -> Void
    private var engine: RipdpiEngine?
    var applyDNS: DNSResolvers.Apply?
    private var dns: DNSResolvers?
    private var pending = false
    private var totals = TunnelStats()

    var stats: TunnelStats {
        var snapshot = totals
        snapshot.queueDrops = engine?.queueDrops
        snapshot.udpFailure = engine?.udpFailure
        snapshot.dnsFailure = dns?.observation?.failure
        if let dns, dns.observation != nil, dns.addresses.count > 1 {
            snapshot.dnsResolverIndex = dns.index
            snapshot.dnsSwitches = dns.switches
        }
        return snapshot
    }

    init(control: DispatchQueue, nextBatch: @escaping (@escaping Batch) -> Void,
         deliver: @escaping ([Data], [NSNumber]) -> Bool, failed: @escaping (Error) -> Void) {
        self.control = control
        self.nextBatch = nextBatch
        self.deliver = deliver
        self.failed = failed
    }

    deinit {
        if let engine {
            DispatchQueue.global().async { engine.stop() }
        }
    }

    func stop() {
        if let engine, !engine.stopAndReport() { totals.stopFailures += 1 }
        engine = nil
        totals.workerID = nil
        dns?.stop()
    }

    func start(_ config: TunnelConfiguration, reconnect: Bool,
               credentials: () throws -> TrojanCredentials? = { nil }) throws {
        stop()
        let current = try RipdpiEngine(config, credentials: credentials())
        engine = current
        totals.workerID = .random(in: 1...UInt64.max)
        if !reconnect || dns?.addresses != config.resolvers {
            dns = DNSResolvers(config.resolvers, control: control, apply: applyDNS)
        }
        dns?.start()
        if reconnect { totals.reconnects += 1 }
        requestBatch()
        reader.async { [weak self, control] in
            do {
                while true {
                    let packet = try current.read()
                    guard let family = packet.family else { throw RipdpiError.invalidPacket }
                    let accepted = try control.sync {
                        guard let self, self.engine === current else { return false }
                        guard self.deliver([packet], [NSNumber(value: family)]) else {
                            throw RipdpiError.packetFlowFailed
                        }
                        self.dns?.observation?.received(packet)
                        self.totals.receivedPackets += 1
                        self.totals.receivedBytes += UInt64(packet.count)
                        return true
                    }
                    if !accepted { return }
                }
            } catch {
                control.async { [weak self] in
                    guard let self, self.engine === current else { return }
                    self.failed(error)
                }
            }
        }
    }

    private func requestBatch() {
        guard !pending, let current = engine else { return }
        pending = true
        nextBatch { [weak self, control] packets, families in
            control.async { [weak self] in
                guard let self else { return }
                guard self.engine === current else {
                    self.totals.stalePackets += UInt64(packets.count)
                    self.pending = false
                    self.requestBatch()
                    return
                }
                self.submit(packets, families, to: current)
            }
        }
    }

    private func submit(_ packets: [Data], _ families: [NSNumber], to current: RipdpiEngine) {
        writer.async { [weak self, control, dns = dns?.observation] in
            var count = 0
            var bytes: UInt64 = 0
            let result = Result {
                guard packets.count == families.count else { throw RipdpiError.invalidPacket }
                for (packet, family) in zip(packets, families) {
                    guard packet.family == family.int32Value else { throw RipdpiError.invalidPacket }
                    if let dns {
                        try dns.send(packet) { try current.write(packet) }
                    } else {
                        try current.write(packet)
                    }
                    count += 1
                    bytes += UInt64(packet.count)
                }
            }
            control.async { [weak self, count, bytes] in
                guard let self else { return }
                self.pending = false
                self.totals.sentPackets += UInt64(count)
                self.totals.sentBytes += bytes
                if self.engine !== current {
                    self.totals.stalePackets += UInt64(packets.count - count)
                } else if case .failure(let error) = result {
                    self.failed(error)
                    return
                }
                self.requestBatch()
            }
        }
    }
}

struct TunnelFailure: Encodable {
    let code: UInt32
    let atMillis: UInt64
    let count: UInt64
}

struct TunnelStats: Encodable {
    var workerID: UInt64?
    var udpFailure: TunnelFailure?
    var dnsFailure: TunnelFailure?
    var dnsResolverIndex: Int?
    var dnsSwitches: UInt64?
    var sentBytes: UInt64 = 0
    var receivedBytes: UInt64 = 0
    var sentPackets: UInt64 = 0
    var receivedPackets: UInt64 = 0
    var reconnects: UInt64 = 0
    var stopFailures: UInt64 = 0
    var stalePackets: UInt64 = 0
    var queueDrops: UInt64?
    var physicalFootprint: UInt64?

    func snapshot() -> Data? {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout.size(ofValue: info) / MemoryLayout<integer_t>.size)
        let status = withUnsafeMutablePointer(to: &info) { pointer in
            pointer.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        var copy = self
        if status == KERN_SUCCESS { copy.physicalFootprint = info.phys_footprint }
        return try? JSONEncoder().encode(copy)
    }
}
