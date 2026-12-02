package com.poyka.ripdpi.diagnostics.dpi.reach

import com.poyka.ripdpi.core.detection.dpi.DpiErrorClassifier
import com.poyka.ripdpi.core.detection.dpi.DpiProbeError
import com.poyka.ripdpi.core.detection.dpi.IpAddressClassifier
import com.poyka.ripdpi.core.detection.dpi.IpAddressType
import com.poyka.ripdpi.core.detection.dpi.ProbeStage
import com.poyka.ripdpi.data.diagnostics.network.DiagnosticsTlsClientState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.TlsVersion
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

enum class DomainVerdict {
    OK,
    BLOCKED,
    TLS_VERSION_BLOCK,
    ISP_PAGE,
    TCP16_BAND,
    DNS_FAIL,
    UNREACHABLE,
    FAKE_IP,
}

enum class AttemptStatus {
    OK,

    NOT_COVERED,
    BLOCKED,
    REDIR_OK,
    REDIR_SUSPICIOUS,
    ISP_PAGE,
    FAKE_IP,
    TCP16_BAND_TIMEOUT,
    ERROR,
}

enum class ReachabilityProbeKind {
    TLS13,
    TLS12,
    HTTP,
}

data class AttemptResult(
    val status: AttemptStatus,
    val detail: String = "",
    val bytesRead: Int = 0,
    val latencyMs: Long = 0,
    val stage: ProbeStage = ProbeStage.TCP_CONNECT,
    val error: DpiProbeError? = null,
    val statusCode: Int? = null,
    val dnsStubCandidate: Boolean = false,
    val blockpageFingerprint: String? = null,
)

data class DomainReachabilityResult(
    val domain: String,
    val resolvedIps: List<String>,
    val tls13: AttemptResult,
    val tls12: AttemptResult,
    val http: AttemptResult,
    val verdict: DomainVerdict,
    val tlsClientState: DiagnosticsTlsClientState? = null,
    val requestedHosts: List<String>? = null,
)

data class ReachabilityProbeEndpoint(
    val connectHost: String,
    val port: Int,
    val hostHeader: String,
)

typealias DomainAddressResolver = suspend (domain: String) -> List<String>

typealias DomainReachabilityAttemptRunner = suspend (
    domain: String,
    kind: ReachabilityProbeKind,
    stubIps: Set<String>,
    requestedHost: String?,
) -> AttemptResult

class DomainReachabilityScanner(
    private val resolver: DomainAddressResolver = SystemDomainAddressResolver()::resolveA,
    private val attemptRunner: DomainReachabilityAttemptRunner = OkHttpDomainReachabilityAttemptRunner()::invoke,
    private val tlsClientStateProvider: () -> DiagnosticsTlsClientState? = { null },
    private val maxConcurrent: Int = DefaultMaxConcurrent,
) {
    private val semaphore = Semaphore(maxConcurrent)

    fun withMaxConcurrent(maxConcurrent: Int): DomainReachabilityScanner =
        DomainReachabilityScanner(
            resolver = resolver,
            attemptRunner = attemptRunner,
            tlsClientStateProvider = tlsClientStateProvider,
            maxConcurrent = maxConcurrent,
        )

    suspend fun scan(
        domains: List<String>,
        stubIps: Set<String>,
        randomHostname: Boolean = false,
    ): List<DomainReachabilityResult> =
        coroutineScope {
            domains
                .map { domain ->
                    async {
                        semaphore.withPermit {
                            scanDomain(domain, stubIps, randomHostname = randomHostname)
                        }
                    }
                }.map { deferred -> deferred.await() }
        }

    private suspend fun scanDomain(
        domain: String,
        stubIps: Set<String>,
        randomHostname: Boolean,
    ): DomainReachabilityResult {
        val resolvedIps = resolveDomainIps(domain)
        return preflightShortCircuit(domain, resolvedIps)
            ?: runFullScan(domain, resolvedIps.orEmpty(), stubIps, randomHostname)
    }

    private suspend fun resolveDomainIps(domain: String): List<String>? =
        try {
            resolver(domain)
        } catch (error: CancellationException) {
            throw error
        } catch (_: UnknownHostException) {
            null
        } catch (_: IOException) {
            null
        }

    private fun preflightShortCircuit(
        domain: String,
        resolvedIps: List<String>?,
    ): DomainReachabilityResult? =
        when {
            resolvedIps == null -> {
                shortCircuit(domain, emptyList(), AttemptStatus.ERROR, DomainVerdict.DNS_FAIL)
            }

            resolvedIps.any { ip -> IpAddressClassifier.classify(ip) == IpAddressType.FAKE_IP } -> {
                shortCircuit(domain, resolvedIps, AttemptStatus.FAKE_IP, DomainVerdict.FAKE_IP)
            }

            else -> {
                null
            }
        }

    private suspend fun runFullScan(
        domain: String,
        resolvedIps: List<String>,
        stubIps: Set<String>,
        randomHostname: Boolean,
    ): DomainReachabilityResult {
        val requestedHosts = mutableListOf<String>()
        val tls13 = runAttempt(domain, ReachabilityProbeKind.TLS13, stubIps, randomHostname, requestedHosts)
        val tls12 = runAttempt(domain, ReachabilityProbeKind.TLS12, stubIps, randomHostname, requestedHosts)
        val http = runAttempt(domain, ReachabilityProbeKind.HTTP, stubIps, randomHostname, requestedHosts)
        return DomainReachabilityResult(
            domain = domain,
            resolvedIps = resolvedIps,
            tls13 = tls13,
            tls12 = tls12,
            http = http,
            verdict = aggregateVerdict(tls13, tls12, http),
            tlsClientState = tlsClientStateProvider(),
            requestedHosts = requestedHosts.takeIf { randomHostname },
        )
    }

    private suspend fun runAttempt(
        domain: String,
        kind: ReachabilityProbeKind,
        stubIps: Set<String>,
        randomHostname: Boolean,
        requestedHosts: MutableList<String>,
    ): AttemptResult =
        try {
            val requestedHost =
                if (randomHostname) {
                    RandomHostHeaderGenerator.next().also(requestedHosts::add)
                } else {
                    null
                }
            attemptRunner(domain, kind, stubIps, requestedHost)
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            classifyException(error, ProbeStage.TCP_CONNECT, bytesRead = 0)
        }

    private fun shortCircuit(
        domain: String,
        resolvedIps: List<String>,
        status: AttemptStatus,
        verdict: DomainVerdict,
    ): DomainReachabilityResult {
        val attempt = AttemptResult(status = status, detail = verdict.name.lowercase())
        return DomainReachabilityResult(
            domain = domain,
            resolvedIps = resolvedIps,
            tls13 = attempt,
            tls12 = attempt,
            http = attempt,
            verdict = verdict,
            tlsClientState = tlsClientStateProvider(),
        )
    }

    private fun aggregateVerdict(
        tls13: AttemptResult,
        tls12: AttemptResult,
        http: AttemptResult,
    ): DomainVerdict {
        val attempts = listOf(tls13, tls12, http)
        val hasTcp16Band = attempts.any { it.status == AttemptStatus.TCP16_BAND_TIMEOUT }
        val hasIspPage = attempts.any { it.status == AttemptStatus.ISP_PAGE }
        val hasBlock =
            attempts.any {
                it.status == AttemptStatus.BLOCKED || it.status == AttemptStatus.REDIR_SUSPICIOUS
            }
        val tls13OnlyWorks = tls13.completed() && tls12.isVersionInterference()
        val tls12OnlyWorks = tls12.completed() && tls13.isVersionInterference()

        return when {
            hasIspPage -> DomainVerdict.ISP_PAGE
            hasTcp16Band -> DomainVerdict.TCP16_BAND
            hasBlock -> DomainVerdict.BLOCKED
            tls13OnlyWorks || tls12OnlyWorks -> DomainVerdict.TLS_VERSION_BLOCK
            attempts.all { it.status == AttemptStatus.ERROR } -> DomainVerdict.UNREACHABLE
            else -> DomainVerdict.OK
        }
    }

    private fun AttemptResult.completed(): Boolean = status == AttemptStatus.OK || status == AttemptStatus.NOT_COVERED

    private fun AttemptResult.isVersionInterference(): Boolean =
        status == AttemptStatus.ERROR && error !in ServerTlsRejections

    companion object {
        private val ServerTlsRejections = setOf(DpiProbeError.TlsBlockVersion, DpiProbeError.TlsAlertHandshake)

        private fun isTcp16BandCut(
            bytesRead: Int,
            knownObjectBytes: Long?,
        ): Boolean {
            if (knownObjectBytes == null || bytesRead !in Tcp16MinBytes..Tcp16MaxBytes) return false
            return knownObjectBytes >= Tcp16ThresholdBytes && bytesRead < knownObjectBytes
        }

        fun classifyException(
            error: Throwable,
            stage: ProbeStage,
            bytesRead: Int,
            knownObjectBytes: Long? = null,
        ): AttemptResult {
            if (error is InterruptedIOException && isTcp16BandCut(bytesRead, knownObjectBytes)) {
                return AttemptResult(
                    status = AttemptStatus.TCP16_BAND_TIMEOUT,
                    detail = "TCP16 band timeout after $bytesRead bytes",
                    bytesRead = bytesRead,
                    stage = stage,
                    error = DpiProbeError.Unknown,
                )
            }
            return AttemptResult(
                status = AttemptStatus.ERROR,
                detail = error.message.orEmpty(),
                bytesRead = bytesRead,
                stage = stage,
                error = DpiErrorClassifier.classify(error, stage),
            )
        }
    }
}

class SystemDomainAddressResolver(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun resolveA(domain: String): List<String> =
        withContext(dispatcher) {
            InetAddress
                .getAllByName(domain)
                .asSequence()
                .filterIsInstance<Inet4Address>()
                .mapNotNull { address -> address.hostAddress }
                .toList()
        }
}

class OkHttpDomainReachabilityAttemptRunner(
    private val timeoutMs: Long = DefaultAttemptTimeoutMs,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val endpointResolver: ReachabilityProbeEndpointResolver = DefaultReachabilityProbeEndpointResolver,
    private val clientBuilder: (OkHttpClient.Builder.() -> Unit) -> OkHttpClient =
        { configure -> OkHttpClient.Builder().apply(configure).build() },
) {
    suspend operator fun invoke(
        domain: String,
        kind: ReachabilityProbeKind,
        stubIps: Set<String>,
        requestedHost: String? = null,
    ): AttemptResult =
        withContext(dispatcher) {
            when (kind) {
                ReachabilityProbeKind.HTTP -> runHttp(domain, stubIps, requestedHost)

                ReachabilityProbeKind.TLS13,
                ReachabilityProbeKind.TLS12,
                -> runTls(domain, kind, stubIps, requestedHost)
            }
        }

    private fun runTls(
        domain: String,
        kind: ReachabilityProbeKind,
        stubIps: Set<String>,
        requestedHost: String?,
    ): AttemptResult {
        val stage = AtomicReference(ProbeStage.TCP_CONNECT)
        val endpoint = endpointResolver.endpointFor(domain, kind).withHostHeader(requestedHost)
        val client = clientFor(kind, stage)
        val request = tlsRequest(endpoint)
        var bytesRead = 0
        var headerBytes = 0
        var knownObjectBytes: Long? = null
        val startedAt = System.nanoTime()
        return try {
            client.newCall(request).execute().use { response ->
                stage.set(ProbeStage.READING_DATA)
                val observed =
                    responseAttempt("https://$domain/", response.code, response.header("Location"), 0, stubIps, null)
                if (observed.blockpageFingerprint !=
                    null
                ) {
                    return@use observed.copy(latencyMs = elapsedMillis(startedAt))
                }
                headerBytes = response.headerBytes()
                knownObjectBytes =
                    response.body
                        .contentLength()
                        .takeIf { it >= 0 }
                        ?.plus(headerBytes)
                val body = response.body.byteStream()
                val prefix = ByteArrayOutputStream()
                val buffer = ByteArray(HttpReadBufferSize)
                var read = body.read(buffer)
                while (read >= 0) {
                    val remaining = (BlockpageEvidence.MaxBodyBytes - prefix.size()).coerceAtLeast(0)
                    prefix.write(buffer, 0, minOf(read, remaining))
                    bytesRead += read
                    read = body.read(buffer)
                }
                val fingerprint = BlockpageEvidence.body(prefix.toByteArray(), response.header("Content-Type"))
                responseAttempt(
                    "https://$domain/",
                    response.code,
                    response.header("Location"),
                    bytesRead,
                    stubIps,
                    fingerprint,
                ).withTcp16Coverage(headerBytes + bytesRead)
                    .copy(latencyMs = elapsedMillis(startedAt))
            }
        } catch (error: IOException) {
            DomainReachabilityScanner
                .classifyException(
                    error = error,
                    stage = stage.get(),
                    bytesRead = headerBytes + bytesRead,
                    knownObjectBytes = knownObjectBytes,
                ).copy(latencyMs = elapsedMillis(startedAt))
        }
    }

    private fun tlsRequest(endpoint: ReachabilityProbeEndpoint): Request =
        Request
            .Builder()
            .url("https://${endpoint.connectHost}:${endpoint.port}/")
            .method("GET", null)
            .header("Host", endpoint.hostHeader)
            .header("Accept-Encoding", "identity")
            .header("Connection", "close")
            .build()

    private fun runHttp(
        domain: String,
        stubIps: Set<String>,
        requestedHost: String?,
    ): AttemptResult {
        var stage = ProbeStage.TCP_CONNECT
        var bytesRead = 0
        val startedAt = System.nanoTime()
        val endpoint = endpointResolver.endpointFor(domain, ReachabilityProbeKind.HTTP).withHostHeader(requestedHost)
        val response = ByteArrayOutputStream()
        return try {
            Socket().use { socket ->
                socket.soTimeout = timeoutMs.toInt()
                socket.connect(InetSocketAddress(endpoint.connectHost, endpoint.port), timeoutMs.toInt())
                stage = ProbeStage.SENDING_DATA
                socket.getOutputStream().write(httpRequest(endpoint.hostHeader))
                socket.getOutputStream().flush()
                stage = ProbeStage.READING_DATA
                bytesRead = readHttpResponse(socket, response)
                parseHttpResponse(
                    domain = domain,
                    response = response,
                    complete = bytesRead < HttpResponseReadLimit,
                    stubIps = stubIps,
                ).copy(latencyMs = elapsedMillis(startedAt), stage = ProbeStage.READING_DATA)
            }
        } catch (error: IOException) {
            recoverHttpFailure(
                domain = domain,
                stubIps = stubIps,
                response = response,
                stage = stage,
                bytesRead = response.size(),
                startedAt = startedAt,
                error = error,
            )
        }
    }

    private fun readHttpResponse(
        socket: Socket,
        response: ByteArrayOutputStream,
    ): Int {
        val buffer = ByteArray(HttpReadBufferSize)
        var bytesRead = 0
        var shouldRead = true
        while (shouldRead) {
            val read = socket.getInputStream().read(buffer, 0, minOf(buffer.size, HttpResponseReadLimit - bytesRead))
            if (read < 0) {
                shouldRead = false
            } else {
                response.write(buffer, 0, read)
                bytesRead += read
                shouldRead = bytesRead < HttpResponseReadLimit
            }
        }
        return bytesRead
    }

    private fun recoverHttpFailure(
        domain: String,
        stubIps: Set<String>,
        response: ByteArrayOutputStream,
        stage: ProbeStage,
        bytesRead: Int,
        startedAt: Long,
        error: IOException,
    ): AttemptResult =
        if (stage == ProbeStage.READING_DATA && response.size() > 0) {
            parseHttpResponse(
                domain = domain,
                response = response,
                complete = false,
                stubIps = stubIps,
            ).copy(latencyMs = elapsedMillis(startedAt), stage = ProbeStage.READING_DATA)
        } else {
            DomainReachabilityScanner
                .classifyException(error, stage, bytesRead)
                .copy(latencyMs = elapsedMillis(startedAt))
        }

    private fun ReachabilityProbeEndpoint.withHostHeader(requestedHost: String?): ReachabilityProbeEndpoint =
        if (requestedHost == null) {
            this
        } else {
            copy(hostHeader = requestedHost)
        }

    private fun httpRequest(domain: String): ByteArray =
        "GET / HTTP/1.0\r\nHost: $domain\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n"
            .toByteArray(StandardCharsets.US_ASCII)

    private fun parseHttpResponse(
        domain: String,
        response: ByteArrayOutputStream,
        complete: Boolean,
        stubIps: Set<String>,
    ): AttemptResult {
        val bytes = response.toByteArray()
        val raw = bytes.toString(StandardCharsets.ISO_8859_1)
        val headersEnd = raw.indexOf(HeaderTerminator)
        val lines = raw.substringBefore(HeaderTerminator).lineSequence()
        val statusLine = lines.firstOrNull().orEmpty()
        val code =
            statusLine
                .takeIf { it.startsWith("HTTP/1.") }
                ?.split(' ')
                ?.getOrNull(1)
                ?.toIntOrNull()
        if (code == null || headersEnd < 0) {
            return AttemptResult(
                AttemptStatus.ERROR,
                detail = statusLine.take(HttpReadBufferSize),
                bytesRead = bytes.size,
            )
        }
        val headers = lines.drop(1).map { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }.toMap()
        val bodyStart = headersEnd + HeaderTerminator.length
        val bodySize = bytes.size - bodyStart
        val length = headers["content-length"]
        val declared = length?.toLongOrNull()
        val completeBody = if (length == null) complete else declared == bodySize.toLong()
        val reachedLimit =
            bytes.size == HttpResponseReadLimit && (length == null || (declared != null && declared >= bodySize))
        val fingerprint =
            if ((completeBody || reachedLimit) && headers["transfer-encoding"] == null) {
                BlockpageEvidence.body(
                    bytes.copyOfRange(
                        bodyStart,
                        bodyStart + minOf(bodySize, BlockpageEvidence.MaxBodyBytes),
                    ),
                    headers["content-type"],
                )
            } else {
                null
            }
        return responseAttempt("http://$domain/", code, headers["location"], bytes.size, stubIps, fingerprint)
    }

    private fun clientFor(
        kind: ReachabilityProbeKind,
        stage: AtomicReference<ProbeStage>,
    ): OkHttpClient =
        clientBuilder {
            eventListenerFactory(ProbeEventListenerFactory(stage))
            addNetworkInterceptor(StageTrackingInterceptor(stage))
            followRedirects(false)
            followSslRedirects(false)
            connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            when (kind) {
                ReachabilityProbeKind.TLS13 -> withPinnedTls(TlsVersion.TLS_1_3)
                ReachabilityProbeKind.TLS12 -> withPinnedTls(TlsVersion.TLS_1_2)
                ReachabilityProbeKind.HTTP -> Unit
            }
        }

    private fun okhttp3.Response.headerBytes(): Int =
        "HTTP/1.1 $code $message\r\n".length +
            headers.sumOf { (name, value) -> name.length + value.length + HeaderLineOverhead } +
            CrLfBytes

    private fun AttemptResult.withTcp16Coverage(responseBytes: Int): AttemptResult =
        if (status == AttemptStatus.OK && responseBytes < Tcp16ThresholdBytes) {
            copy(status = AttemptStatus.NOT_COVERED, detail = "response of $responseBytes bytes")
        } else {
            this
        }

    private fun responseAttempt(
        origin: String,
        code: Int,
        location: String?,
        bytesRead: Int,
        stubIps: Set<String>,
        bodyFingerprint: String?,
    ): AttemptResult {
        val redirect = location?.takeIf { code in HttpRedirectStatusRange }
        val base = origin.toHttpUrlOrNull()
        val url = redirect?.let { base?.resolve(it) }
        val sameDomain = url?.host?.let { it == base?.host || it.endsWith(".${base?.host}") } == true
        val fingerprint = BlockpageEvidence.redirect(url) ?: bodyFingerprint
        val status =
            when {
                fingerprint != null -> {
                    AttemptStatus.ISP_PAGE
                }

                code == HttpStatusUnavailableForLegalReasons -> {
                    AttemptStatus.BLOCKED
                }

                redirect != null -> {
                    if (sameDomain) {
                        AttemptStatus.REDIR_OK
                    } else {
                        AttemptStatus.REDIR_SUSPICIOUS
                    }
                }

                code in HttpOkToClientErrorStatusRange -> {
                    AttemptStatus.OK
                }

                else -> {
                    AttemptStatus.ERROR
                }
            }
        return AttemptResult(
            status = status,
            detail = redirect ?: fingerprint ?: if (status == AttemptStatus.ERROR) "HTTP $code" else "",
            statusCode = code,
            bytesRead = bytesRead,
            stage = ProbeStage.READING_DATA,
            dnsStubCandidate = url?.host in stubIps,
            blockpageFingerprint = fingerprint,
        )
    }
}

fun interface ReachabilityProbeEndpointResolver {
    fun endpointFor(
        domain: String,
        kind: ReachabilityProbeKind,
    ): ReachabilityProbeEndpoint
}

private object DefaultReachabilityProbeEndpointResolver : ReachabilityProbeEndpointResolver {
    override fun endpointFor(
        domain: String,
        kind: ReachabilityProbeKind,
    ): ReachabilityProbeEndpoint =
        ReachabilityProbeEndpoint(
            connectHost = domain,
            port =
                when (kind) {
                    ReachabilityProbeKind.HTTP -> HttpPort

                    ReachabilityProbeKind.TLS13,
                    ReachabilityProbeKind.TLS12,
                    -> HttpsPort
                },
            hostHeader = domain,
        )
}

object TlsVersionPinner {
    fun tlsSpec(version: TlsVersion): ConnectionSpec =
        ConnectionSpec
            .Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(version)
            .build()
}

private fun OkHttpClient.Builder.withPinnedTls(version: TlsVersion): OkHttpClient.Builder =
    connectionSpecs(listOf(TlsVersionPinner.tlsSpec(version)))

private fun elapsedMillis(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

private class ProbeEventListenerFactory(
    private val stage: AtomicReference<ProbeStage>,
) : EventListener.Factory {
    override fun create(call: okhttp3.Call): EventListener = OkHttpProbeEventListener(stage)
}

private class OkHttpProbeEventListener(
    private val stage: AtomicReference<ProbeStage>,
) : EventListener() {
    override fun connectStart(
        call: okhttp3.Call,
        inetSocketAddress: java.net.InetSocketAddress,
        proxy: java.net.Proxy,
    ) {
        stage.set(ProbeStage.TCP_CONNECT)
    }

    override fun secureConnectStart(call: okhttp3.Call) {
        stage.set(ProbeStage.TLS_HANDSHAKE)
    }

    override fun requestHeadersStart(call: okhttp3.Call) {
        stage.set(ProbeStage.SENDING_DATA)
    }

    override fun responseHeadersStart(call: okhttp3.Call) {
        stage.set(ProbeStage.READING_DATA)
    }
}

private class StageTrackingInterceptor(
    private val stage: AtomicReference<ProbeStage>,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        stage.set(ProbeStage.SENDING_DATA)
        val response = chain.proceed(chain.request())
        stage.set(ProbeStage.READING_DATA)
        return response
    }
}

private const val DefaultMaxConcurrent = 8
private const val DefaultAttemptTimeoutMs = 5_000L
private const val HttpPort = 80
private const val HttpsPort = 443
private const val HttpStatusUnavailableForLegalReasons = 451
private const val HttpReadBufferSize = 2_048
private const val HttpResponseReadLimit = 64 * 1_024
private const val Tcp16ThresholdBytes = 16_384
private const val HeaderTerminator = "\r\n\r\n"
private const val CrLfBytes = 2

private const val HeaderLineOverhead = 4
private const val Tcp16MinBytes = Tcp16ThresholdBytes - 2_048
private const val Tcp16MaxBytes = 20_480
private val HttpRedirectStatusRange = 300..399
private val HttpOkToClientErrorStatusRange = 200..499
