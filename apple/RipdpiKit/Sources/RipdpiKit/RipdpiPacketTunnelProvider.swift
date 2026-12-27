import Network
import NetworkExtension

open class RipdpiPacketTunnelProvider: NEPacketTunnelProvider {
    private let control = DispatchQueue(label: "ripdpi.packet.control")
    private var pump: PacketPump?
    private var monitor: NWPathMonitor?
    private var previous: Network.NWPath?
    private var starting: ((Error?) -> Void)?

    /// Resolve the reference on the control queue. Each replacement worker needs a fresh lookup.
    open func trojanCredentials(for configuration: TunnelConfiguration) throws -> TrojanCredentials {
        throw RipdpiError.invalidConfiguration
    }

    private func startWorker(_ pump: PacketPump, _ config: TunnelConfiguration, reconnect: Bool) throws {
        try pump.start(config, reconnect: reconnect) {
            guard config.trojan != nil else { return nil }
            do { return try self.trojanCredentials(for: config) }
            catch { throw RipdpiError.invalidConfiguration }
        }
    }

    public final override func startTunnel(
        options: [String: NSObject]?, completionHandler: @escaping (Error?) -> Void
    ) {
        control.async { [self] in
            guard self.pump == nil else { return completionHandler(RipdpiError.alreadyRunning) }
            do {
                let config = try TunnelConfiguration(self.protocolConfiguration)
                let flow = self.packetFlow
                let pump = PacketPump(
                    control: self.control,
                    nextBatch: { flow.readPackets(completionHandler: $0) },
                    deliver: { flow.writePackets($0, withProtocols: $1) },
                    failed: { [weak self] error in self?.fail(error) })
                self.pump = pump
                self.starting = completionHandler
                self.setTunnelNetworkSettings(config.settings) { error in
                    self.control.async {
                        guard self.pump === pump else { return }
                        do {
                            if let error { throw error }
                            try self.startWorker(pump, config, reconnect: false)
                            self.watchPath(config, pump)
                            self.starting = nil
                            completionHandler(nil)
                        } catch {
                            self.fail(error)
                        }
                    }
                }
            } catch {
                completionHandler(error)
            }
        }
    }

    public final override func stopTunnel(
        with reason: NEProviderStopReason, completionHandler: @escaping () -> Void
    ) {
        control.async { [self] in
            self.close()
            self.starting?(RipdpiError.stopped)
            self.starting = nil
            completionHandler()
        }
    }

    public final override func handleAppMessage(_ messageData: Data, completionHandler: ((Data?) -> Void)?) {
        control.async { [self] in
            completionHandler?(messageData == Data("stats".utf8) ? self.pump?.stats.snapshot() : nil)
        }
    }

    private func watchPath(_ config: TunnelConfiguration, _ pump: PacketPump) {
        let monitor = NWPathMonitor()
        self.monitor = monitor
        monitor.pathUpdateHandler = { [weak self, weak pump] path in
            guard let self, let pump, self.pump === pump, path != self.previous else { return }
            let first = self.previous == nil
            self.previous = path
            guard path.status == .satisfied else {
                self.reasserting = true
                pump.stop()
                return
            }
            guard !first else { return }
            self.reasserting = true
            do {
                try self.startWorker(pump, config, reconnect: true)
                self.reasserting = false
            } catch {
                self.fail(error)
            }
        }
        monitor.start(queue: control)
    }

    private func fail(_ error: Error) {
        close()
        if let starting {
            self.starting = nil
            starting(error)
        } else {
            cancelTunnelWithError(error)
        }
    }

    private func close() {
        monitor?.cancel()
        monitor = nil
        previous = nil
        pump?.stop()
        pump = nil
        reasserting = false
    }
}
