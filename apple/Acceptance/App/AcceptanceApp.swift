import NetworkExtension
import SwiftUI

@main
struct AcceptanceApp: App {
    var body: some Scene {
        WindowGroup { TunnelView() }
    }
}

@MainActor
private struct TunnelView: View {
    @State private var tunnel = Tunnel()
    @State private var downloadURL = ""

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent("SOCKS5") {
                        TextField("IPv4 address", text: $tunnel.server)
                            .keyboardType(.numbersAndPunctuation)
                    }
                    LabeledContent("Port") {
                        TextField("1–65535", text: $tunnel.port)
                            .keyboardType(.numberPad)
                    }
                    LabeledContent("DNS") {
                        TextField("IPv4 address", text: $tunnel.dns)
                            .keyboardType(.numbersAndPunctuation)
                    }
                } footer: {
                    Text("Use an isolated test network. SOCKS5 does not encrypt device traffic.")
                }
                .multilineTextAlignment(.trailing)
                .disabled(!tunnel.canStart)

                #if targetEnvironment(simulator)
                Section {
                    LabeledContent("Profile", value: tunnel.profile == nil ? "Incomplete or invalid" : "Valid")
                } footer: {
                    Text("The simulator validates the profile only. Use a physical iPhone to start the system VPN.")
                }
                #else
                Section {
                    LabeledContent("VPN", value: tunnel.statusText)
                    if tunnel.canStart {
                        Button("Start") { tunnel.start() }
                    } else if tunnel.status == .connected || tunnel.status == .reasserting || tunnel.status == .connecting {
                        Button("Reconnect") { tunnel.reconnect() }
                            .disabled(tunnel.status != .connected)
                        Button("Stop", role: .destructive) { tunnel.stop() }
                    }
                }
                #endif
                if let error = tunnel.error {
                    Text(error).foregroundStyle(.red)
                    #if !targetEnvironment(simulator)
                    if tunnel.manager == nil {
                        Button("Reload") { Task { await tunnel.load() } }
                    }
                    #endif
                }
                if tunnel.status == .connected {
                    Section {
                        Button("Read tunnel counters") { tunnel.sample() }
                            .disabled(tunnel.sampling)
                        if let stats = tunnel.stats {
                            LabeledContent("Received", value: stats.receivedBytes.formatted(.byteCount(style: .file)))
                            LabeledContent("Path reconnects", value: String(stats.reconnects))
                            if let bytes = stats.physicalFootprint {
                                LabeledContent("Extension memory", value: bytes.formatted(.byteCount(style: .memory)))
                            }
                        }
                        TextField("HTTPS test file URL", text: $downloadURL)
                            .keyboardType(.URL)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Button("Measure download") { tunnel.sample(url: downloadURL) }
                            .disabled(tunnel.sampling || downloadURL.isEmpty)
                        if tunnel.sampling {
                            ProgressView()
                        } else if let result = tunnel.result {
                            Text(result)
                        }
                    }
                }
            }
            .navigationTitle("Tunnel test")
            .scrollDismissesKeyboard(.immediately)
            #if !targetEnvironment(simulator)
            .task { await tunnel.load() }
            .onReceive(NotificationCenter.default.publisher(for: .NEVPNStatusDidChange)) { _ in
                tunnel.updateStatus()
            }
            #endif
        }
    }
}
