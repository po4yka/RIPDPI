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
    private var pending = false
    private(set) var stats = TunnelStats()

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
        engine?.stop()
        engine = nil
    }

    func start(_ config: TunnelConfiguration, reconnect: Bool) throws {
        stop()
        let current = try RipdpiEngine(server: config.server, port: config.port)
        engine = current
        if reconnect { stats.reconnects += 1 }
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
                        self.stats.receivedPackets += 1
                        self.stats.receivedBytes += UInt64(packet.count)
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
                    self.pending = false
                    self.requestBatch()
                    return
                }
                self.submit(packets, families, to: current)
            }
        }
    }

    private func submit(_ packets: [Data], _ families: [NSNumber], to current: RipdpiEngine) {
        writer.async { [weak self, control] in
            let result = Result {
                guard packets.count == families.count else { throw RipdpiError.invalidPacket }
                for (packet, family) in zip(packets, families) {
                    guard packet.family == family.int32Value else { throw RipdpiError.invalidPacket }
                    try current.write(packet)
                }
            }
            control.async { [weak self] in
                guard let self else { return }
                self.pending = false
                if self.engine === current {
                    switch result {
                    case .success:
                        self.stats.sentPackets += UInt64(packets.count)
                        self.stats.sentBytes += packets.reduce(UInt64(0)) { $0 + UInt64($1.count) }
                    case .failure(let error):
                        self.failed(error)
                        return
                    }
                }
                self.requestBatch()
            }
        }
    }
}

struct TunnelStats: Encodable {
    var sentBytes: UInt64 = 0
    var receivedBytes: UInt64 = 0
    var sentPackets: UInt64 = 0
    var receivedPackets: UInt64 = 0
    var reconnects: UInt64 = 0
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
