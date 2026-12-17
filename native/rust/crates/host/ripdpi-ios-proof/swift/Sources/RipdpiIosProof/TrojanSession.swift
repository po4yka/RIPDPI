import Foundation
import RipdpiIosProofFFI

public struct RipdpiError: Error, Equatable {
    public let code: Int32
    public let message: String
}

public final class TrojanSession {
    private let session: UInt64

    public init(
        serverHost: String,
        serverPort: UInt16,
        serverName: String,
        password: String,
        rootCertificatePEM: String?,
        targetHost: String,
        targetPort: UInt16,
        timeoutMilliseconds: UInt32
    ) throws {
        var session: UInt64 = 0
        try check { error in
            ripdpi_trojan_connect(
                serverHost, serverPort, serverName, password, rootCertificatePEM,
                targetHost, targetPort, timeoutMilliseconds, &session, error)
        }
        self.session = session
    }

    deinit {
        _ = ripdpi_trojan_close(session)
    }

    public func write(_ data: [UInt8]) throws {
        try check { error in ripdpi_trojan_write(session, data, data.count, error) }
    }

    public func readExact(_ count: Int) throws -> [UInt8] {
        var buffer = [UInt8](repeating: 0, count: count)
        try check { error in ripdpi_trojan_read_exact(session, &buffer, count, error) }
        return buffer
    }
}

private func check(_ call: (UnsafeMutablePointer<UnsafeMutablePointer<CChar>?>) -> Int32) throws {
    var error: UnsafeMutablePointer<CChar>?
    let code = call(&error)
    defer { ripdpi_string_free(error) }
    if code != RIPDPI_OK {
        throw RipdpiError(code: code, message: error.map { String(cString: $0) } ?? "")
    }
}
