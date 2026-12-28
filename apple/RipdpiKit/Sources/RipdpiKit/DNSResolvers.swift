import Foundation

final class DNSResolvers {
    typealias Apply = (Int, @escaping (Error?) -> Void) -> Void

    let addresses: [String]
    private let control: DispatchQueue
    private let apply: Apply?
    private var changing = false
    private var retryAfter = DispatchTime.now()
    private(set) var index = 0
    private(set) var switches: UInt64 = 0
    private(set) var observation: DNSObservation?

    init(_ addresses: [String], control: DispatchQueue, apply: Apply?) {
        self.addresses = addresses
        self.control = control
        self.apply = apply
    }

    func start() {
        switches = 0
        observe(previous: nil)
    }

    func stop() {
        observation = nil
    }

    private func observe(previous: TunnelFailure?) {
        guard addresses.count > 1 else {
            observation = DNSObservation(resolver: addresses[index])
            return
        }
        observation = DNSObservation(resolver: addresses[index], previous: previous, onFailure: { [weak self, control] source in
            control.async { [weak self] in
                guard let self, self.observation === source else { return }
                self.advance()
            }
        })
    }

    private func advance() {
        guard let apply, !changing, DispatchTime.now() >= retryAfter else { return }
        changing = true
        let next = (index + 1) % addresses.count
        apply(next) { [weak self, control] error in
            control.async { [weak self] in
                guard let self else { return }
                self.changing = false
                if error != nil || next == 0 { self.retryAfter = .now() + .seconds(30) }
                guard error == nil else { return }
                self.index = next
                guard let observation = self.observation else { return }
                self.switches += 1
                self.observe(previous: observation.failure)
            }
        }
    }
}
