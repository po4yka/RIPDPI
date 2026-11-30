package com.poyka.ripdpi.service.relay.health

import com.poyka.ripdpi.core.LocalSocks5Client
import com.poyka.ripdpi.core.LocalSocksCredentialRegistry
import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.data.NumericIp
import com.poyka.ripdpi.data.PayloadProbeControl
import com.poyka.ripdpi.data.diagnostics.DnsMessages
import com.poyka.ripdpi.data.diagnostics.FieldFailureStage
import com.poyka.ripdpi.data.diagnostics.FieldStall
import com.poyka.ripdpi.service.protect.isProxyUnixPath
import com.poyka.ripdpi.service.relay.health.RelayProbeEndpoint
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import com.poyka.ripdpi.service.session.LocalSocksRoute
import com.poyka.ripdpi.service.session.connectProxySocket
import com.poyka.ripdpi.service.session.localSocksProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.coroutines.executeAsync
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.inject.Inject

data class RelayProbeEndpoint(
    val host: String,
    val port: Int,
    val credentials: com.poyka.ripdpi.data.DiagnosticsProxyCredentials? = null,
    val unixPath: String? = null,
) {
    init {
        if (unixPath != null) {
            require(host.isBlank() && port == 0) { "Probe endpoint names a Unix path or a host and port, not both" }
            require(isProxyUnixPath(unixPath)) { "Probe endpoint Unix path is invalid" }
            requireNotNull(credentials) { "Probe endpoint Unix path needs credentials" }
        }
    }

    override fun toString(): String =
        if (unixPath == null) {
            "RelayProbeEndpoint(host=$host, port=$port, credentials=$credentials)"
        } else {
            "RelayProbeEndpoint(unix, credentials=$credentials)"
        }
}

data class RelayCapabilityProbeResult(
    val succeeded: Boolean,
    val statusCode: Int?,
    val latencyMs: Long,
    val failure: String?,
)

/** Per-capability evidence used by local acceptance diagnostics. */
data class RelayCapabilityProbeEvidence(
    val tcpSucceeded: Boolean,
    val tcpStatusCode: Int?,
    val tcpFailure: String?,
    val udpAssociationOpened: Boolean,
    val udpSucceeded: Boolean,
    val udpFailure: String?,
    val latencyMs: Long,
)

enum class RelayProbeFailure(
    val wireValue: String,
) {
    TcpConnect("tcp_connect"),
    TcpHttpStatus("tcp_http_status"),
    UdpProbeTargetMissing("udp_probe_target_missing"),
    UdpAssociateOpen("udp_associate_open"),
    UdpWrite("udp_write"),
    UdpReadTimeout("udp_read_timeout"),
    DnsResponse("dns_response"),
    UdpIo("udp_io"),
}

internal data class RelayTcpProbeResult(
    val succeeded: Boolean,
    val statusCode: Int? = null,
    val failure: RelayProbeFailure? = null,
    /** The field-report stage of a failed request, when its exception type names one. */
    val failureStage: FieldFailureStage? = null,
    /** The request hit its call, connect or read timeout. */
    val timedOut: Boolean = false,
    val receivedBytes: Long? = null,
    val stall: FieldStall? = null,
) {
    /** No HTTP response arrived: a connection error or a timeout, which a lossy path can cause once. */
    val transient: Boolean get() = !succeeded && statusCode == null && failure == RelayProbeFailure.TcpConnect
}

internal fun interface RelayTcpProbe {
    suspend fun probe(
        endpoint: RelayProbeEndpoint,
        url: String,
    ): RelayTcpProbeResult
}

internal data class RelayUdpProbeResult(
    val succeeded: Boolean,
    val associationOpened: Boolean,
    val failure: RelayProbeFailure? = null,
) {
    companion object {
        fun success(): RelayUdpProbeResult = RelayUdpProbeResult(succeeded = true, associationOpened = true)

        fun notRequired(): RelayUdpProbeResult = RelayUdpProbeResult(succeeded = true, associationOpened = false)

        fun failure(
            failure: RelayProbeFailure,
            associationOpened: Boolean = false,
        ): RelayUdpProbeResult =
            RelayUdpProbeResult(
                succeeded = false,
                associationOpened = associationOpened,
                failure = failure,
            )
    }
}

internal fun classifyUdpAssociationIoFailure(associationOpened: Boolean): RelayProbeFailure =
    if (associationOpened) RelayProbeFailure.UdpIo else RelayProbeFailure.UdpAssociateOpen

internal fun interface RelayUdpAssociateProbe {
    suspend fun probe(
        endpoint: RelayProbeEndpoint,
        dnsTarget: InetSocketAddress,
    ): RelayUdpProbeResult
}

/**
 * Verifies the capabilities required by a VPN session through the candidate's
 * local SOCKS listener. TCP and UDP probes run concurrently so adding a UDP
 * requirement does not extend the initial-race deadline.
 */
class RelayCapabilityProbe internal constructor(
    private val tcpProbe: RelayTcpProbe,
    private val udpProbe: RelayUdpAssociateProbe,
    private val payloadHealthProbe: RelayUdpPayloadHealthProbe = Socks5DnsUdpPayloadHealthProbe(),
) {
    @Inject
    constructor() : this(
        tcpProbe = OkHttpRelayTcpProbe(),
        udpProbe = Socks5DnsUdpAssociateProbe(),
        payloadHealthProbe = Socks5DnsUdpPayloadHealthProbe(),
    )

    /** cancel-safe: child probes either expose cancellable calls or bounded blocking I/O. */
    suspend fun probe(
        endpoint: RelayProbeEndpoint,
        url: String,
        requirements: EgressRequirements,
    ): RelayCapabilityProbeResult {
        val evidence = probeEvidence(endpoint, url, requirements)
        return RelayCapabilityProbeResult(
            succeeded = evidence.tcpSucceeded && evidence.udpSucceeded,
            statusCode = evidence.tcpStatusCode,
            latencyMs = evidence.latencyMs,
            failure = evidence.tcpFailure ?: evidence.udpFailure,
        )
    }

    /** cancel-safe: child probes either expose cancellable calls or bounded blocking I/O. */
    suspend fun probeEvidence(
        endpoint: RelayProbeEndpoint,
        url: String,
        requirements: EgressRequirements,
    ): RelayCapabilityProbeEvidence =
        coroutineScope {
            val startedAt = System.nanoTime()
            val tcp =
                if (requirements.tcpConnect) {
                    async { tcpProbe.probe(endpoint, url) }
                } else {
                    null
                }
            val udp =
                if (requirements.udpAssociate) {
                    val dnsTarget = requirements.udpAssociateTarget
                    if (dnsTarget == null) {
                        null
                    } else {
                        async { udpProbe.probe(endpoint, dnsTarget) }
                    }
                } else {
                    null
                }
            val tcpResult = tcp?.await() ?: RelayTcpProbeResult(succeeded = true)
            val udpResult =
                when {
                    udp != null -> udp.await()
                    requirements.udpAssociate -> RelayUdpProbeResult.failure(RelayProbeFailure.UdpProbeTargetMissing)
                    else -> RelayUdpProbeResult.notRequired()
                }
            RelayCapabilityProbeEvidence(
                tcpSucceeded = tcpResult.succeeded,
                tcpStatusCode = tcpResult.statusCode,
                tcpFailure = tcpResult.failure?.wireValue,
                udpAssociationOpened = udpResult.associationOpened,
                udpSucceeded = udpResult.succeeded,
                udpFailure = udpResult.failure?.wireValue,
                latencyMs = elapsedMillis(startedAt),
            )
        }

    /** cancel-safe: the SOCKS UDP ladder uses bounded blocking socket deadlines. */
    suspend fun probePayloadHealth(
        endpoint: RelayProbeEndpoint,
        families: Set<RelayUdpPayloadFamily>,
        targets: Map<RelayUdpPayloadFamily, InetSocketAddress>,
    ): RelayUdpPayloadHealthEvidence = payloadHealthProbe.probe(endpoint, families, targets)
}

internal class OkHttpRelayTcpProbe(
    private val timeoutMillis: Long = TcpProbeTimeoutMillis,
    private val expectedPayload: PayloadProbeControl? = null,
    private val clientBuilder: () -> OkHttpClient.Builder = { OkHttpClient.Builder() },
) : RelayTcpProbe {
    override suspend fun probe(
        endpoint: RelayProbeEndpoint,
        url: String,
    ): RelayTcpProbeResult {
        require(expectedPayload == null || expectedPayload.url == url)
        val client =
            clientBuilder()
                .localSocksProxy(endpoint)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .build()
        val call =
            client.newCall(
                Request
                    .Builder()
                    .url(url)
                    .apply { if (expectedPayload != null) header("Accept-Encoding", "identity") }
                    .get()
                    .build(),
            )
        var received = 0L
        val counting = expectedPayload != null
        return coroutineScope {
            val reader =
                async(Dispatchers.IO) {
                    try {
                        call.executeAsync().use { response ->
                            when {
                                response.code !in SuccessfulStatusRange ||
                                    (expectedPayload != null && response.code != PayloadSuccessStatus) -> {
                                    RelayTcpProbeResult(false, response.code, RelayProbeFailure.TcpHttpStatus)
                                }

                                else -> {
                                    var bodyTimedOut = false
                                    var bodyError: IOException? = null
                                    val complete =
                                        try {
                                            expectedPayload?.let { control ->
                                                consumeVerifiedPayload(response, control) { received = it.toLong() }
                                            } ?: consumeBoundedPayload(response)
                                        } catch (error: java.io.InterruptedIOException) {
                                            bodyTimedOut = true
                                            bodyError = error
                                            false
                                        } catch (error: IOException) {
                                            bodyError = error
                                            false
                                        }
                                    val stall =
                                        expectedPayload
                                            ?.takeIf { !complete }
                                            ?.let { relayBodyStall(bodyError, received, it.expectedBytes) }
                                    RelayTcpProbeResult(
                                        complete,
                                        response.code,
                                        if (complete) null else RelayProbeFailure.TcpConnect,
                                        failureStage = stall?.let { FieldFailureStage.PostHandshakeStall },
                                        timedOut = bodyTimedOut,
                                        receivedBytes = received.takeIf { counting },
                                        stall = stall,
                                    )
                                }
                            }
                        }
                    } catch (error: java.io.InterruptedIOException) {
                        // OkHttp reports its call timeout as a bare InterruptedIOException("timeout").
                        tcpConnectFailure(error, timedOut = true).copy(receivedBytes = received.takeIf { counting })
                    } catch (error: IOException) {
                        tcpConnectFailure(error, timedOut = false).copy(receivedBytes = received.takeIf { counting })
                    }
                }
            try {
                reader.await()
            } finally {
                // Cancellation must close the socket while the IO child is still reading its body.
                if (!reader.isCompleted) call.cancel()
            }
        }
    }
}

private fun tcpConnectFailure(
    error: IOException,
    timedOut: Boolean,
) = RelayTcpProbeResult(
    succeeded = false,
    failure = RelayProbeFailure.TcpConnect,
    failureStage = relayProbeFailureStage(error),
    timedOut = timedOut,
)

/** Exact bytes and digest; redirects, compression, partial ranges and truncated bodies never qualify. */
internal fun consumeVerifiedPayload(
    response: Response,
    expected: PayloadProbeControl,
    onBodyReadStarted: () -> Unit = {},
    onBodyReadFinished: () -> Unit = {},
    onBytesRead: (Int) -> Unit = {},
): Boolean {
    val identityEncoding = response.header("Content-Encoding")?.equals("identity", ignoreCase = true) != false
    val validHeaders =
        response.code == PayloadSuccessStatus && response.header("Content-Range") == null && identityEncoding
    val declared = response.body.contentLength()
    val validLength = declared < 0 || declared == expected.expectedBytes.toLong()
    if (!validHeaders || !validLength) return false
    val digest = MessageDigest.getInstance("SHA-256")
    return response.body.byteStream().use { input ->
        var received = 0
        val buffer = ByteArray(TcpPayloadReadBufferBytes)
        while (received <= expected.expectedBytes) {
            val count = input.read(buffer, 0, minOf(buffer.size, expected.expectedBytes - received + 1))
            if (count == -1) break
            if (received == 0 && count > 0) onBodyReadStarted()
            received += count
            onBytesRead(received)
            digest.update(buffer, 0, count)
        }
        onBodyReadFinished()
        received == expected.expectedBytes &&
            digest.digest().joinToString("") { "%02x".format(it) } == expected.sha256
    }
}

/** Success requires EOF, a complete declared body, and a bounded decoded payload. */
private fun consumeBoundedPayload(response: Response): Boolean {
    val body = response.body
    val declaredSize = response.header("Content-Length")?.toLongOrNull() ?: body.contentLength()
    if (declaredSize > MaximumTcpPayloadBytes) return false
    return body.byteStream().use { input ->
        var received = 0L
        val buffer = ByteArray(TcpPayloadReadBufferBytes)
        var count = input.read(buffer)
        while (count != -1) {
            received += count
            if (received > MaximumTcpPayloadBytes) break
            count = input.read(buffer, 0, minOf(buffer.size.toLong(), MaximumTcpPayloadBytes - received + 1).toInt())
        }
        received <= MaximumTcpPayloadBytes && (declaredSize < 0 || received == declaredSize)
    }
}

internal class Socks5DnsUdpAssociateProbe internal constructor(
    private val timeoutMillis: Int,
) : RelayUdpAssociateProbe {
    constructor() : this(
        timeoutMillis = UdpProbeTimeoutMillis,
    )

    /**
     * cancel-safe at the coroutine boundary: all blocking socket operations
     * have a fixed deadline and every socket is closed before returning.
     */
    override suspend fun probe(
        endpoint: RelayProbeEndpoint,
        dnsTarget: InetSocketAddress,
    ): RelayUdpProbeResult =
        try {
            runInterruptible(Dispatchers.IO) { probeBlocking(endpoint, dnsTarget) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            RelayUdpProbeResult.failure(RelayProbeFailure.UdpReadTimeout)
        } catch (_: IOException) {
            RelayUdpProbeResult.failure(RelayProbeFailure.UdpIo)
        }

    private fun probeBlocking(
        endpoint: RelayProbeEndpoint,
        dnsTarget: InetSocketAddress,
    ): RelayUdpProbeResult {
        var associationOpened = false
        return try {
            endpoint.connectProbeSocket(timeoutMillis).use { control ->
                control.soTimeout = timeoutMillis
                val input = DataInputStream(control.getInputStream())
                val output = DataOutputStream(control.getOutputStream())
                negotiateLocalSocksAuthentication(endpoint, input, output)
                val udpRelay = openUdpAssociation(control.inetAddress, input, output)
                associationOpened = true
                openUdpProbeSocket(control.localAddress, udpRelay.address).use { udp ->
                    udp.soTimeout = timeoutMillis
                    probeSingleDnsDatagram(udp, udpRelay, dnsTarget, timeoutMillis)
                }
            }
        } catch (_: ProtocolException) {
            RelayUdpProbeResult.failure(classifyUdpAssociationIoFailure(associationOpened), associationOpened)
        } catch (_: SocketTimeoutException) {
            RelayUdpProbeResult.failure(classifyUdpAssociationIoFailure(associationOpened), associationOpened)
        } catch (_: IOException) {
            RelayUdpProbeResult.failure(classifyUdpAssociationIoFailure(associationOpened), associationOpened)
        }
    }
}

private fun probeSingleDnsDatagram(
    udp: DatagramSocket,
    udpRelay: InetSocketAddress,
    dnsTarget: InetSocketAddress,
    timeoutMillis: Int,
): RelayUdpProbeResult {
    val query = dnsQuery()
    val outcome = sendDnsProbePayloadOutcome(udp, udpRelay, dnsTarget, query, timeoutMillis)
    return when (outcome) {
        DnsProbePayloadOutcome.Acknowledged -> {
            RelayUdpProbeResult.success()
        }

        DnsProbePayloadOutcome.WriteFailed -> {
            RelayUdpProbeResult.failure(RelayProbeFailure.UdpWrite, associationOpened = true)
        }

        DnsProbePayloadOutcome.ReadTimeout -> {
            RelayUdpProbeResult.failure(RelayProbeFailure.UdpReadTimeout, associationOpened = true)
        }

        DnsProbePayloadOutcome.ResponseMismatch -> {
            RelayUdpProbeResult.failure(RelayProbeFailure.DnsResponse, associationOpened = true)
        }

        DnsProbePayloadOutcome.IoFailure -> {
            RelayUdpProbeResult.failure(RelayProbeFailure.UdpIo, associationOpened = true)
        }
    }
}

/** Presents the session credentials the listener's owner registered; NO-AUTH when it registered none. */
internal fun negotiateLocalSocksAuthentication(
    endpoint: RelayProbeEndpoint,
    input: DataInputStream,
    output: DataOutputStream,
) {
    LocalSocks5Client.authenticate(
        input,
        output,
        endpoint.localCredentials(),
    )
}

internal fun openUdpAssociation(
    controlRemoteAddress: InetAddress,
    input: DataInputStream,
    output: DataOutputStream,
): InetSocketAddress {
    output.write(SocksUdpAssociateRequest)
    output.flush()
    requireSocksProtocol(
        input.readUnsignedByte() == SocksVersion.toInt() && input.readUnsignedByte() == ReplySucceeded,
        "SOCKS UDP ASSOCIATE was rejected",
    )
    requireSocksProtocol(
        input.readUnsignedByte() == SocksReserved.toInt(),
        "SOCKS UDP ASSOCIATE reserved byte is invalid",
    )
    val relayAddress = readSocksAddress(input, controlRemoteAddress)
    val relayPort = input.readUnsignedShort()
    requireSocksProtocol(relayPort != SocksPortZero, "SOCKS UDP ASSOCIATE returned port zero")
    val effectiveAddress = effectiveUdpRelayAddress(relayAddress, controlRemoteAddress)
    return InetSocketAddress(effectiveAddress, relayPort)
}

internal fun effectiveUdpRelayAddress(
    relayAddress: InetAddress,
    controlRemoteAddress: InetAddress,
): InetAddress =
    if (relayAddress.isAnyLocalAddress) {
        controlRemoteAddress
    } else {
        relayAddress
    }

private fun requireSocksProtocol(
    condition: Boolean,
    message: String,
) {
    if (!condition) throw ProtocolException(message)
}

private fun readSocksAddress(
    input: DataInputStream,
    controlRemoteAddress: InetAddress,
): InetAddress =
    when (input.readUnsignedByte()) {
        AddressIpv4.toInt() -> {
            InetAddress.getByAddress(input.readNBytesExact(Ipv4AddressBytes))
        }

        AddressIpv6.toInt() -> {
            InetAddress.getByAddress(input.readNBytesExact(Ipv6AddressBytes))
        }

        AddressDomain.toInt() -> {
            val name = input.readNBytesExact(input.readUnsignedByte()).toString(Charsets.UTF_8)
            if (name.equals("localhost", ignoreCase = true) || name.equals("localhost.", ignoreCase = true)) {
                controlRemoteAddress
            } else {
                NumericIp.parseAddress(name)?.toInetAddress()
                    ?: throw ProtocolException("SOCKS relay name requires a resolver policy")
            }
        }

        else -> {
            throw ProtocolException("SOCKS address type is unsupported")
        }
    }

private fun dnsQuery(payloadSizeBytes: Int? = null): ByteArray {
    val nonce =
        buildString(DnsNonceLabelBytes) {
            repeat(DnsNonceLabelBytes) { append(DnsNonceAlphabet[DnsSecureRandom.nextInt(DnsNonceAlphabet.length)]) }
        }
    return DnsMessages.query("$nonce.invalid", payloadSize = payloadSizeBytes)
}

private fun DataInputStream.readNBytesExact(size: Int): ByteArray = ByteArray(size).also { bytes -> readFully(bytes) }

private fun elapsedMillis(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

private const val TcpProbeTimeoutMillis = 10_000L
private const val MaximumTcpPayloadBytes = 65_536L
private const val TcpPayloadReadBufferBytes = 8_192
private const val UdpProbeTimeoutMillis = 5_000
private const val Ipv4AddressBytes = 4
private const val Ipv6AddressBytes = 16
private const val DnsNonceLabelBytes = 12
private const val SocksVersion: Byte = 5
private const val SocksReserved: Byte = 0
private const val SocksPortZero = 0
private const val UdpAssociateCommand: Byte = 3
private const val ReplySucceeded = 0
private const val AddressIpv4: Byte = 1
private const val AddressDomain: Byte = 3
private const val AddressIpv6: Byte = 4
private val SuccessfulStatusRange = 200..299
private const val DnsNonceAlphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
private val DnsSecureRandom = SecureRandom()
private val SocksUdpAssociateRequest =
    byteArrayOf(
        SocksVersion,
        UdpAssociateCommand,
        SocksReserved,
        AddressIpv4,
        SocksReserved,
        SocksReserved,
        SocksReserved,
        SocksReserved,
        SocksReserved,
        SocksReserved,
    )

private const val PayloadSuccessStatus = 200

/** Routes OkHttp through the listener at [endpoint], presenting the session credentials its owner registered. */
internal fun OkHttpClient.Builder.localSocksProxy(endpoint: RelayProbeEndpoint): OkHttpClient.Builder =
    localSocksProxy(endpoint.localSocksRoute())

internal fun RelayProbeEndpoint.localSocksRoute(): LocalSocksRoute =
    LocalSocksRoute(host, port, localCredentials(), unixPath = unixPath)

internal fun RelayProbeEndpoint.connectProbeSocket(timeoutMillis: Int): Socket =
    localSocksRoute().connectProxySocket(timeoutMillis)

internal fun RelayProbeEndpoint.localCredentials(): LocalSocksCredentials? =
    credentials?.let { LocalSocksCredentials(it.username, it.password) }
        ?: if (unixPath == null) LocalSocksCredentialRegistry.lookup(host, port) else null
