import Foundation
import NetworkExtension

struct TunnelStats: Decodable {
    let receivedBytes: Int64
    let physicalFootprint: Int64?
    let reconnects: Int64

    static func read(_ session: NETunnelProviderSession) async throws -> Self {
        guard session.status == .connected else { throw URLError(.networkConnectionLost) }
        let data: Data? = try await withCheckedThrowingContinuation { continuation in
            do {
                try session.sendProviderMessage(Data("stats".utf8)) { data in
                    continuation.resume(returning: data)
                }
            } catch {
                continuation.resume(throwing: error)
            }
        }
        guard let data else { throw URLError(.cannotParseResponse) }
        return try JSONDecoder().decode(Self.self, from: data)
    }
}

private final class NoRedirects: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession, task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}

struct Download {
    let bytes: Int64
    let rate: Double

    static func measure(_ address: String, excluding server: String) async throws -> Self {
        guard let url = URL(string: address), url.scheme?.lowercased() == "https",
              let host = url.host, host != server, url.user == nil, url.password == nil else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForResource = 60
        let client = URLSession(configuration: configuration)
        defer { client.invalidateAndCancel() }
        let start = ProcessInfo.processInfo.systemUptime
        let (file, response) = try await client.download(for: request, delegate: NoRedirects())
        let elapsed = ProcessInfo.processInfo.systemUptime - start
        defer { try? FileManager.default.removeItem(at: file) }
        guard let http = response as? HTTPURLResponse, http.statusCode == 200, http.url == url,
              (http.value(forHTTPHeaderField: "Content-Encoding") ?? "identity").lowercased() == "identity",
              let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize, size > 0,
              elapsed > 0 else { throw URLError(.badServerResponse) }
        return Self(bytes: Int64(size), rate: Double(size) * 8 / elapsed / 1_000_000)
    }
}
