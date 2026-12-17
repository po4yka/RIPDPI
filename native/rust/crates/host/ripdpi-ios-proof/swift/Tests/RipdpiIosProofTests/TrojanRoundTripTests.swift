import RipdpiIosProof
import RipdpiIosProofFFI
import XCTest

final class TrojanRoundTripTests: XCTestCase {
    private func connect(rootCertificatePEM: String?) throws -> TrojanSession {
        let environment = ProcessInfo.processInfo.environment
        let port = try XCTUnwrap(environment["RIPDPI_PROOF_PORT"].flatMap { UInt16($0) }, "RIPDPI_PROOF_PORT")
        let targetPort = try XCTUnwrap(
            environment["RIPDPI_PROOF_TARGET_PORT"].flatMap { UInt16($0) }, "RIPDPI_PROOF_TARGET_PORT")
        return try TrojanSession(
            serverHost: "127.0.0.1",
            serverPort: port,
            serverName: try XCTUnwrap(environment["RIPDPI_PROOF_SERVER_NAME"]),
            password: try XCTUnwrap(environment["RIPDPI_PROOF_PASSWORD"]),
            rootCertificatePEM: rootCertificatePEM,
            targetHost: "127.0.0.1",
            targetPort: targetPort,
            timeoutMilliseconds: 10_000)
    }

    func testRoundTripOverTLSOnTheHostLoopback() throws {
        let pemPath = try XCTUnwrap(ProcessInfo.processInfo.environment["RIPDPI_PROOF_CERTIFICATE_PEM_PATH"])
        let session = try connect(rootCertificatePEM: String(contentsOfFile: pemPath, encoding: .utf8))
        let payload = Array("round trip from the iOS simulator".utf8)
        try session.write(payload)
        XCTAssertEqual(try session.readExact(payload.count), payload)
    }

    func testUntrustedCertificateFailsTheHandshake() throws {
        XCTAssertThrowsError(try connect(rootCertificatePEM: nil)) { error in
            XCTAssertEqual((error as? RipdpiError)?.code, RIPDPI_CONNECT_FAILED)
            XCTAssertFalse((error as? RipdpiError)?.message.isEmpty ?? true)
        }
    }
}
