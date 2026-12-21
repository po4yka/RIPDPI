import Foundation
import RipdpiKit
import NetworkExtension
import Observation

@MainActor @Observable
final class Tunnel {
    private(set) var manager: NETunnelProviderManager?
    private(set) var status = NEVPNStatus.invalid
    private var saving = false
    private var restarting = false
    private var measurement: Task<Void, Never>?
    private(set) var stats: TunnelStats?
    private(set) var result: String?
    private(set) var error: String?
    var server = ""
    var port = "1080"
    var dns = ""

    private var providerID: String { Bundle.main.bundleIdentifier! + ".PacketTunnel" }
    var sampling: Bool { measurement != nil }
    var canStart: Bool {
        #if targetEnvironment(simulator)
        true
        #else
        manager != nil && !saving && (status == .disconnected || status == .invalid)
        #endif
    }

    var statusText: String {
        if saving { return "Saving" }
        if restarting { return "Restarting" }
        switch status {
        case .invalid: return manager == nil ? "Unavailable" : "Not configured"
        case .disconnected: return "Disconnected"
        case .connecting: return "Connecting"
        case .connected: return "Connected"
        case .reasserting: return "Reconnecting"
        case .disconnecting: return "Disconnecting"
        @unknown default: return "Unknown"
        }
    }

    func load() async {
        error = nil
        do {
            let profiles = try await NETunnelProviderManager.loadAllFromPreferences()
            let profile = profiles.first {
                ($0.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier == providerID
            }
            if let config = profile?.protocolConfiguration as? NETunnelProviderProtocol {
                server = config.serverAddress ?? ""
                dns = config.providerConfiguration?["dns"] as? String ?? ""
                port = String(config.providerConfiguration?["port"] as? Int ?? 1080)
            }
            manager = profile ?? NETunnelProviderManager()
            updateStatus()
        } catch {
            self.error = error.localizedDescription
        }
    }

    var profile: NETunnelProviderProtocol? {
        let config = NETunnelProviderProtocol()
        config.providerBundleIdentifier = providerID
        config.serverAddress = server
        config.providerConfiguration = ["port": Int(port) ?? 0, "dns": dns]
        guard (try? TunnelConfiguration(config)) != nil else { return nil }
        return config
    }

    func start() {
        guard canStart, let manager else { return }
        guard let config = profile else {
            error = "Enter distinct unicast IPv4 addresses and a port from 1 to 65535."
            return
        }
        error = nil
        saving = true
        manager.protocolConfiguration = config
        manager.localizedDescription = "RIPDPI tunnel test"
        manager.isEnabled = true
        Task {
            defer { saving = false }
            do {
                try await manager.saveToPreferences()
                try await manager.loadFromPreferences()
                try manager.connection.startVPNTunnel()
                updateStatus()
            } catch {
                self.error = error.localizedDescription
            }
        }
    }

    func stop() {
        restarting = false
        measurement?.cancel()
        manager?.connection.stopVPNTunnel()
    }

    func reconnect() {
        restarting = true
        measurement?.cancel()
        manager?.connection.stopVPNTunnel()
    }

    func updateStatus() {
        guard let connection = manager?.connection else { return }
        let previous = status
        status = connection.status
        if status != .connected {
            measurement?.cancel()
            stats = nil
            result = nil
        }
        if restarting && status == .disconnected {
            restarting = false
            do {
                try connection.startVPNTunnel()
                status = connection.status
            } catch {
                self.error = error.localizedDescription
            }
        } else if status == .invalid {
            restarting = false
        } else if status == .disconnected && (previous == .connecting || previous == .reasserting) {
            connection.fetchLastDisconnectError { failure in
                Task { @MainActor in
                    if self.status == .disconnected && !self.saving {
                        self.error = failure?.localizedDescription ?? "The tunnel could not connect."
                    }
                }
            }
        }
    }

    func sample(url: String? = nil) {
        guard let session = manager?.connection as? NETunnelProviderSession,
              session.status == .connected, !sampling else { return }
        error = nil
        result = nil
        measurement = Task {
            defer { measurement = nil }
            do {
                let before = try await TunnelStats.read(session)
                try Task.checkCancellation()
                stats = before
                guard let url else { return }
                let download = try await Download.measure(url, excluding: server)
                try Task.checkCancellation()
                let after = try await TunnelStats.read(session)
                try Task.checkCancellation()
                stats = after
                guard before.reconnects == after.reconnects, after.receivedBytes >= before.receivedBytes,
                      after.receivedBytes - before.receivedBytes >= download.bytes else {
                    self.error = "The network path changed or too few bytes reached the tunnel."
                    return
                }
                result = String(format: "Estimated %.2f Mbit/s · %lld bytes", download.rate, download.bytes)
            } catch {
                if !Task.isCancelled { self.error = error.localizedDescription }
            }
        }
    }
}
