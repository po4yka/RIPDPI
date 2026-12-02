package com.poyka.ripdpi.diagnostics.application.planning

import com.poyka.ripdpi.data.network.AndroidLocalNetworkAccess
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.status.LocalNetworkAccessRequiredException
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskFamily
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.evidence.validateForScan
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ServiceTarget
import com.poyka.ripdpi.diagnostics.model.TelegramTarget
import com.poyka.ripdpi.diagnostics.model.probe.IpProbeMaxPort
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixPort
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixProbeType
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonPort
import java.net.URI

private const val ProxyPort = 1080
private const val HttpsPort = 443
private const val HttpPort = 80
private const val DnsPort = 53

internal data class LocalNetworkScanAdmission(
    val request: EngineScanRequestWire,
    val deferred: List<ProbeResult>,
)

internal suspend fun AndroidLocalNetworkAccess.prepareScanEndpoints(
    request: EngineScanRequestWire,
): LocalNetworkScanAdmission {
    val telegramMedia = request.telegramTarget?.validateForScan()
    val granted = hasAccess()
    if (granted || request.pathMode == ScanPathMode.IN_PATH) {
        if (!granted) request.proxyHost?.let { requireDirectEndpoint(it, request.proxyPort ?: ProxyPort) }
        return LocalNetworkScanAdmission(request, emptyList())
    }
    val filter = LocalNetworkScanFilter(this)
    val admitted = filter.admit(request, telegramMedia)
    val admittedDnsDomains = admitted.dnsTargets.map { it.domain.lowercase() }.toSet()
    return LocalNetworkScanAdmission(
        admitted.copy(
            probeTasks =
                admitted.probeTasks.filterNot { task ->
                    (task.family to task.targetId) in filter.deniedTasks ||
                        (
                            task.family == EngineProbeTaskFamily.DOH_JSON_SURVEY &&
                                task.targetId.lowercase() !in admittedDnsDomains
                        )
                },
        ),
        filter.deferred,
    )
}

private class LocalNetworkScanFilter(
    private val access: AndroidLocalNetworkAccess,
) {
    val deferred = mutableListOf<ProbeResult>()
    val deniedTasks = mutableSetOf<Pair<EngineProbeTaskFamily, String>>()

    suspend fun admit(
        request: EngineScanRequestWire,
        telegramMedia: URI?,
    ): EngineScanRequestWire = admitSingleEndpointProbes(admitTargetLists(request), telegramMedia)

    private suspend fun admitTargetLists(request: EngineScanRequestWire): EngineScanRequestWire =
        request.copy(
            tcpTargets =
                allowed(request.tcpTargets, EngineProbeTaskFamily.TCP, "tcp_connect", { it.id }) {
                    requireDirectEndpoint(it.ip, it.port)
                },
            domainTargets =
                allowed(request.domainTargets, EngineProbeTaskFamily.WEB, "domain_reachability", { it.host }) {
                    requireHosts(it.connectIps, it.connectIp, it.host, it.httpsPort ?: HttpsPort)
                    requireHosts(it.connectIps, it.connectIp, it.host, it.httpPort ?: HttpPort)
                },
            quicTargets =
                allowed(request.quicTargets, EngineProbeTaskFamily.QUIC, "quic_reachability", { it.host }) {
                    val validInitialTarget =
                        it.port in 1..IpProbeMaxPort && it.host.canonicalQuicProbeHostOrNull() != null
                    if (request.kind != ScanKind.CONNECTIVITY || validInitialTarget) {
                        requireHosts(it.connectIps, it.connectIp, it.host, it.port)
                    }
                },
            dnsTargets =
                allowed(request.dnsTargets, EngineProbeTaskFamily.DNS, "dns_integrity", { it.domain }) {
                    requireDnsTarget(it)
                },
            serviceTargets =
                allowed(
                    request.serviceTargets,
                    EngineProbeTaskFamily.SERVICE,
                    "service_reachability",
                    { it.id },
                ) {
                    requireServiceTarget(it)
                },
            circumventionTargets =
                allowed(
                    request.circumventionTargets,
                    EngineProbeTaskFamily.CIRCUMVENTION,
                    "circumvention_reachability",
                    { it.id },
                ) {
                    it.bootstrapUrl?.let { url -> requireProbeUrl(url) }
                    (it.handshakeIp ?: it.handshakeHost)?.let { host -> requireDirectEndpoint(host, it.handshakePort) }
                },
            throughputTargets =
                allowed(
                    request.throughputTargets,
                    EngineProbeTaskFamily.THROUGHPUT,
                    "throughput_window",
                    { it.id },
                ) {
                    val uri = URI(it.url)
                    requireHosts(it.connectIps, it.connectIp, uri.host.orEmpty(), it.port ?: uri.networkPort())
                },
        )

    private suspend fun admitSingleEndpointProbes(
        request: EngineScanRequestWire,
        telegramMedia: URI?,
    ): EngineScanRequestWire =
        request.copy(
            http3Probe =
                allowed(
                    listOfNotNull(request.http3Probe),
                    EngineProbeTaskFamily.HTTP3,
                    "http3",
                    { it.host },
                ) {
                    requireDirectEndpoint(it.connectIp ?: it.host, it.port)
                }.singleOrNull(),
            pmtuProbe =
                allowed(
                    listOfNotNull(request.pmtuProbe),
                    EngineProbeTaskFamily.PMTU,
                    "pmtu",
                    { it.host },
                ) {
                    requireDirectEndpoint(it.connectIpv4 ?: it.host, it.port)
                    requireDirectEndpoint(it.connectIpv6 ?: it.host, it.port)
                }.singleOrNull(),
            tlsHopComparison =
                allowed(
                    listOfNotNull(request.tlsHopComparison),
                    EngineProbeTaskFamily.TLS_HOP_COMPARISON,
                    "tls_hop_comparison",
                    { it.targetId },
                ) {
                    requireDirectEndpoint(it.host, TlsHopComparisonPort)
                    it.secondIp?.let { ip -> requireDirectEndpoint(ip, TlsHopComparisonPort) }
                }.singleOrNull(),
            quicVersionMatrix =
                allowed(
                    listOfNotNull(request.quicVersionMatrix),
                    EngineProbeTaskFamily.QUIC_VERSION_MATRIX,
                    QuicVersionMatrixProbeType,
                    { it.host },
                ) {
                    requireDirectEndpoint(it.connectIp ?: it.host, QuicVersionMatrixPort)
                }.singleOrNull(),
            telegramTarget = admitTelegramTarget(request.telegramTarget, telegramMedia),
        )

    private suspend fun admitTelegramTarget(
        target: TelegramTarget?,
        telegramMedia: URI?,
    ): TelegramTarget? =
        allowed(
            listOfNotNull(target),
            EngineProbeTaskFamily.TELEGRAM,
            "telegram_availability",
            { "telegram" },
        ) {
            val media = checkNotNull(telegramMedia)
            requireDirectEndpoint(media.host, media.networkPort())
            requireDirectEndpoint(it.uploadIp, it.uploadPort)
            it.dcEndpoints.forEach { endpoint -> requireDirectEndpoint(endpoint.ip, endpoint.port) }
        }.singleOrNull()

    private suspend fun <T> allowed(
        targets: List<T>,
        family: EngineProbeTaskFamily,
        probeType: String,
        id: (T) -> String,
        check: suspend AndroidLocalNetworkAccess.(T) -> Unit,
    ): List<T> =
        targets.filter { target ->
            try {
                access.check(target)
                true
            } catch (_: LocalNetworkAccessRequiredException) {
                deniedTasks += family to id(target)
                deferred +=
                    ProbeResult(
                        probeType = probeType,
                        target = id(target),
                        outcome = "capability_skipped",
                        details =
                            listOf(
                                ProbeDetail("permission", LocalNetworkPermission),
                                ProbeDetail("reason", "local_network_permission_required"),
                            ),
                    )
                false
            }
        }
}

private suspend fun AndroidLocalNetworkAccess.requireDnsTarget(target: DnsTarget) {
    target.udpServer?.let { server ->
        val (host, port) = splitDnsServer(server)
        requireDirectEndpoint(host, port)
    }
    if (target.encryptedBootstrapIps.isNotEmpty()) {
        target.encryptedBootstrapIps.forEach { requireDirectEndpoint(it, target.encryptedPort ?: HttpsPort) }
    } else {
        target.encryptedHost?.let { requireDirectEndpoint(it, target.encryptedPort ?: HttpsPort) }
        target.encryptedDohUrl?.let { requireProbeUrl(it) }
    }
}

private suspend fun AndroidLocalNetworkAccess.requireServiceTarget(target: ServiceTarget) {
    target.bootstrapUrl?.let { requireProbeUrl(it) }
    target.mediaUrl?.let { requireProbeUrl(it) }
    (target.tcpEndpointIp ?: target.tcpEndpointHost)?.let { requireDirectEndpoint(it, target.tcpEndpointPort) }
    (target.quicConnectIp ?: target.quicHost)?.let { requireDirectEndpoint(it, target.quicPort) }
}

private suspend fun AndroidLocalNetworkAccess.requireHosts(
    ips: List<String>,
    ip: String?,
    host: String,
    port: Int,
) {
    val peers = (listOfNotNull(ip) + ips + host).filter(String::isNotBlank).distinct()
    peers.forEach { requireDirectEndpoint(it, port) }
}

private suspend fun AndroidLocalNetworkAccess.requireProbeUrl(url: String) {
    val uri = URI(url)
    uri.host?.let { requireDirectEndpoint(it, uri.networkPort()) }
}

private fun URI.networkPort(): Int = port.takeIf { it > 0 } ?: if (scheme == "http") HttpPort else HttpsPort

private val BracketedDnsServer = Regex("""^\[(.+)]:(\d+)$""")

private fun splitDnsServer(server: String): Pair<String, Int> {
    BracketedDnsServer.matchEntire(server)?.let { match ->
        return match.groupValues[1] to (match.groupValues[2].toIntOrNull() ?: DnsPort)
    }
    val colon = server.indexOf(':')
    val port = server.substring(colon + 1).toIntOrNull()
    return if (colon > 0 && colon == server.lastIndexOf(':') && port != null) {
        server.substring(0, colon) to port
    } else {
        server to DnsPort
    }
}
