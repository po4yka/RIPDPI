package com.poyka.ripdpi.diagnostics.dpi.reach

import com.poyka.ripdpi.core.detection.dpi.ProbeStage
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ConfirmationRunner
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16RetryObservation
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Stage
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferAttempt
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferDirection
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferOutcome
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.TlsVersion
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

internal class DomainTlsDownload(
    private val timeoutMs: Long,
    private val clientBuilder: (OkHttpClient.Builder.() -> Unit) -> OkHttpClient,
    private val confirmationRunner: Tcp16ConfirmationRunner?,
) {
    suspend fun run(
        endpoint: ReachabilityProbeEndpoint,
        kind: ReachabilityProbeKind,
        domain: String,
        stubIps: Set<String>,
    ): AttemptResult {
        val request =
            Request
                .Builder()
                .url("https://${endpoint.connectHost}:${endpoint.port}/")
                .header("Host", endpoint.hostHeader)
                .header("Accept-Encoding", "identity")
                .header("Connection", "close")
                .build()
        val tls = if (kind == ReachabilityProbeKind.TLS13) TlsVersion.TLS_1_3 else TlsVersion.TLS_1_2
        val scope = confirmationRunner?.scope()
        val client = clientBuilder {}
        val original = exchange(client, request, tls, domain, stubIps)
        val result = original.result
        if (result.status != AttemptStatus.TCP16_BAND_TIMEOUT || confirmationRunner == null) return result
        val confirmation =
            confirmationRunner.confirm(scope, request.url.host, original.transfer) {
                val peer = original.trace.directPeer ?: return@confirm null
                if (!original.trace.comparableTarget) return@confirm null
                val retry = exchange(client, request, tls, domain, stubIps, pinnedPeer = peer)
                Tcp16RetryObservation(
                    retry.transfer,
                    comparable = peer == retry.trace.directPeer && original.trace.sameResponse(retry.trace),
                )
            }
        return result.copy(confirmation = confirmation)
    }

    private suspend fun exchange(
        baseClient: OkHttpClient,
        request: Request,
        tls: TlsVersion,
        domain: String,
        stubIps: Set<String>,
        pinnedPeer: InetAddress? = null,
    ): DownloadExchange {
        val trace = DownloadTrace()
        val client =
            baseClient
                .newBuilder()
                .apply {
                    eventListener(trace)
                    addNetworkInterceptor { chain ->
                        if (trace.requestSent) throw ProtocolException("Unexpected HTTP follow-up")
                        chain.proceed(chain.request())
                    }
                    cache(null)
                    retryOnConnectionFailure(false)
                    followRedirects(false)
                    followSslRedirects(false)
                    connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                    connectionSpecs(
                        baseClient.connectionSpecs
                            .filter { it.isTls && it.tlsVersions?.contains(tls) != false }
                            .map { ConnectionSpec.Builder(it).tlsVersions(tls).build() },
                    )
                    if (pinnedPeer != null) {
                        proxy(Proxy.NO_PROXY)
                        dns(
                            object : Dns {
                                override fun lookup(hostname: String): List<InetAddress> {
                                    if (hostname != request.url.host) throw UnknownHostException(hostname)
                                    return listOf(pinnedPeer)
                                }
                            },
                        )
                    }
                }.build()
        val call = client.newCall(request)
        val start = System.nanoTime()
        val attempt =
            try {
                Closeable { call.cancel() }.withCancellation {
                    call.execute().use { response ->
                        trace.readResponse(response, domain, stubIps, bounded = pinnedPeer != null)
                    }
                }
            } catch (error: IOException) {
                DomainReachabilityScanner
                    .classifyException(
                        error = error,
                        stage = trace.stage,
                        bytesRead = trace.responseBytes,
                        knownObjectBytes = trace.expectedBodyBytes?.plus(trace.headerBytes),
                    ).copy(statusCode = trace.status)
            }
        val transfer = trace.transfer(attempt)
        return DownloadExchange(
            result = attempt.copy(latencyMs = elapsedMs(start), transfer = transfer),
            transfer = transfer,
            trace = trace,
        )
    }
}

private data class DownloadExchange(
    val result: AttemptResult,
    val transfer: Tcp16TransferAttempt,
    val trace: DownloadTrace,
)

private data class ResponseIdentity(
    val status: Int,
    val expectedBytes: Long?,
    val protocol: Protocol,
    val tls: TlsVersion?,
    val etag: String?,
    val lastModified: String?,
    val encoding: String?,
)

private class DownloadTrace : EventListener() {
    var stage = ProbeStage.TCP_CONNECT
        private set
    var directPeer: InetAddress? = null
        private set
    private var identity: ResponseIdentity? = null
    val expectedBodyBytes get() = identity?.expectedBytes
    val status get() = identity?.status
    var headerBytes = 0
        private set
    private var bodyBytes = 0L
    val responseBytes get() = (headerBytes + bodyBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    private var writeStart: Long? = null
    private var written: Long? = null
    val requestSent get() = written != null
    private var bodyComplete = false
    private val prefix = ByteArrayOutputStream()
    val comparableTarget get() =
        identity?.let { it.status == HttpStatusOk && it.expectedBytes != null && it.tls != null } ==
            true

    fun sameResponse(other: DownloadTrace): Boolean {
        if (identity != other.identity || !comparableTarget) return false
        val first = prefix.toByteArray()
        val second = other.prefix.toByteArray()
        val common = minOf(first.size, second.size)
        return common >= Tcp16StallBand.first && (0 until common).all { first[it] == second[it] }
    }

    override fun connectStart(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
    ) {
        stage = ProbeStage.TCP_CONNECT
    }

    override fun secureConnectStart(call: Call) {
        stage = ProbeStage.TLS_HANDSHAKE
    }

    override fun connectionAcquired(
        call: Call,
        connection: Connection,
    ) {
        directPeer = connection.socket().inetAddress.takeIf { connection.route().proxy.type() == Proxy.Type.DIRECT }
    }

    override fun requestHeadersStart(call: Call) {
        stage = ProbeStage.SENDING_DATA
        writeStart = System.nanoTime()
    }

    override fun requestHeadersEnd(
        call: Call,
        request: Request,
    ) {
        written = System.nanoTime()
        stage = ProbeStage.READING_DATA
    }

    fun readResponse(
        response: Response,
        domain: String,
        stubIps: Set<String>,
        bounded: Boolean,
    ): AttemptResult {
        stage = ProbeStage.READING_DATA
        headerBytes =
            "HTTP/1.1 ${response.code} ${response.message}\r\n".length +
            response.headers.sumOf { (name, value) -> name.length + value.length + ": \r\n".length } + "\r\n".length
        identity =
            ResponseIdentity(
                response.code,
                response.body.contentLength().takeIf { it >= 0 },
                response.protocol,
                response.handshake?.tlsVersion,
                response.header("ETag"),
                response.header("Last-Modified"),
                response.header("Content-Encoding"),
            )
        val origin = "https://$domain/"
        val location = response.header("Location")
        val headersOnly = responseAttempt(origin, response.code, location, 0, stubIps, null)
        if (headersOnly.blockpageFingerprint != null) return headersOnly
        val body = response.body.byteStream()
        val buffer = ByteArray(HttpReadBufferSize)
        val limit = if (bounded) RetryBodyBudget else Long.MAX_VALUE
        while (bodyBytes < limit) {
            val read = body.read(buffer, 0, minOf(buffer.size.toLong(), limit - bodyBytes).toInt())
            if (read < 0) break
            bodyBytes += read
            val remaining = (Tcp16StallBand.last.toInt() - prefix.size()).coerceAtLeast(0)
            prefix.write(buffer, 0, minOf(read, remaining))
        }
        bodyComplete = expectedBodyBytes?.let { it == bodyBytes } ?: (bodyBytes < limit)
        val htmlPrefix = prefix.toByteArray().copyOf(minOf(prefix.size(), BlockpageEvidence.MaxBodyBytes))
        val fingerprint = BlockpageEvidence.body(htmlPrefix, response.header("Content-Type"))
        return responseAttempt(
            origin,
            response.code,
            location,
            bodyBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            stubIps,
            fingerprint,
        ).withTcp16Coverage(responseBytes)
    }

    fun transfer(attempt: AttemptResult): Tcp16TransferAttempt {
        val now = System.nanoTime()
        val txEnd = written ?: now
        val outcome =
            when {
                attempt.status == AttemptStatus.TCP16_BAND_TIMEOUT -> Tcp16TransferOutcome.STALLED
                bodyComplete -> Tcp16TransferOutcome.COMPLETE
                else -> Tcp16TransferOutcome.FAILED
            }
        return Tcp16TransferAttempt(
            direction = Tcp16TransferDirection.DOWNLOAD,
            stage =
                when (stage) {
                    ProbeStage.TLS_HANDSHAKE -> Tcp16Stage.TLS_HANDSHAKE
                    ProbeStage.SENDING_DATA -> Tcp16Stage.WRITE_REQUEST
                    ProbeStage.READING_DATA -> Tcp16Stage.READ_RESPONSE
                    else -> Tcp16Stage.CONNECT
                },
            outcome = outcome,
            txBytes = written?.let { 0L },
            rxBytes = written?.let { bodyBytes },
            txElapsedMs = writeStart?.let { TimeUnit.NANOSECONDS.toMillis(txEnd - it) },
            rxElapsedMs = written?.let { TimeUnit.NANOSECONDS.toMillis(now - it) },
            peerIp = directPeer?.hostAddress,
        )
    }
}

private const val HttpStatusOk = 200
private const val RetryBodyBudget = 256L * 1024
