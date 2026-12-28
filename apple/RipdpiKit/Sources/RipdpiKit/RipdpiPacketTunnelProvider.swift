import Network
import NetworkExtension

open class RipdpiPacketTunnelProvider: NEPacketTunnelProvider {
    private let control = DispatchQueue(label: "ripdpi.packet.control")
    private var pump: PacketPump?
    private var monitor: NWPathMonitor?
    private var previous: Network.NWPath?
    private var lookup: ServerLookup?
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
                if config.address == nil, config.trojan != nil {
                    do { _ = try self.trojanCredentials(for: config) }
                    catch { throw RipdpiError.invalidConfiguration }
                }
                let flow = self.packetFlow
                let pump = PacketPump(
                    control: self.control,
                    nextBatch: { flow.readPackets(completionHandler: $0) },
                    deliver: { flow.writePackets($0, withProtocols: $1) },
                    failed: { [weak self] error in self?.fail(error) })
                self.pump = pump
                self.starting = completionHandler
                if config.address != nil {
                    install(config, pump)
                } else {
                    let request = ServerLookup()
                    lookup = request
                    request.start(config, on: control, resolve: { try config.resolveAddresses() }) { [weak self, weak pump] result in
                        guard let self, let pump, self.pump === pump else { return }
                        self.lookup = nil
                        do { self.install(try result.get(), pump) }
                        catch { self.fail(error) }
                    }
                }
            } catch {
                completionHandler(error)
            }
        }
    }

    private func install(_ config: TunnelConfiguration, _ pump: PacketPump) {
        pump.applyDNS = { [weak self] index, done in
            do {
                let settings = try config.networkSettings(resolverIndex: index)
                self?.setTunnelNetworkSettings(settings, completionHandler: done)
            } catch { done(error) }
        }
        do {
            setTunnelNetworkSettings(try config.networkSettings()) { error in
                self.control.async {
                    guard self.pump === pump, let completion = self.starting else { return }
                    do {
                        if let error { throw error }
                        try self.startWorker(pump, config, reconnect: false)
                        self.watchPath(config, pump)
                        self.starting = nil
                        completion(nil)
                    } catch { self.fail(error) }
                }
            }
        } catch { fail(error) }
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
        lookup?.cancel()
        lookup = nil
        monitor?.cancel()
        monitor = nil
        previous = nil
        pump?.stop()
        pump = nil
        reasserting = false
    }
}

// The control queue owns one lookup per start. Darwin can finish after Stop.
final class ServerLookup: @unchecked Sendable {
    private var work: DispatchWorkItem?
    private var selection: Task<Void, Never>?

    func start(_ config: TunnelConfiguration, on control: DispatchQueue,
               worker: DispatchQueue = .global(qos: .userInitiated),
               timeout: DispatchTimeInterval = .seconds(12), resolve: @escaping () throws -> [String],
               completion: @escaping (Result<TunnelConfiguration, Error>) -> Void) {
        let item = DispatchWorkItem { [weak self] in
            let result = Result { try resolve() }
            control.async { [weak self] in
                guard let self, self.work != nil else { return }
                self.selection = Task { [weak self] in
                    let outcome: Result<TunnelConfiguration, Error>
                    do {
                        let ip = try await TunnelConfiguration.preferredAddress(
                            result.get(), port: config.port, dns: config.dns)
                        outcome = .success(try config.resolved(using: [ip]))
                    } catch { outcome = .failure(error) }
                    control.async { [weak self] in
                        guard let self, self.work != nil else { return }
                        self.work = nil
                        self.selection = nil
                        completion(outcome)
                    }
                }
            }
        }
        work = item
        control.asyncAfter(deadline: .now() + timeout) { [weak self] in
            guard let self, self.work != nil else { return }
            self.cancel()
            completion(.failure(RipdpiError.startFailed))
        }
        worker.async(execute: item)
    }

    func cancel() {
        selection?.cancel()
        selection = nil
        work?.cancel()
        work = nil
    }
}
