package com.poyka.ripdpi.diagnostics.dpi

import com.poyka.ripdpi.core.detection.dpi.DpiProbeError
import com.poyka.ripdpi.core.detection.dpi.ProbeStage
import com.poyka.ripdpi.data.diagnostics.DiagnosticsTlsClientState
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DomainReachabilityScannerTest {
    @Test
    fun http451ReturnsBlocked() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        when (it) {
                            ReachabilityProbeKind.HTTP -> AttemptResult(AttemptStatus.BLOCKED, statusCode = 451)
                            else -> AttemptResult(AttemptStatus.OK, statusCode = 200)
                        }
                    },
                ).scan(listOf("blocked.example"), stubIps = emptySet()).single()

            assertEquals(AttemptStatus.BLOCKED, result.http.status)
            assertEquals(DomainVerdict.BLOCKED, result.verdict)
        }

    @Test
    fun redirectToSameDomainReturnsRedirOk() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        AttemptResult(
                            status = AttemptStatus.REDIR_OK,
                            statusCode = 301,
                            detail = "https://example.com/foo",
                        )
                    },
                ).scan(listOf("example.com"), stubIps = emptySet()).single()

            assertEquals(AttemptStatus.REDIR_OK, result.http.status)
            assertEquals(DomainVerdict.OK, result.verdict)
        }

    @Test
    fun redirectToForeignDomainReturnsRedirSuspicious() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        AttemptResult(
                            status = AttemptStatus.REDIR_SUSPICIOUS,
                            statusCode = 301,
                            detail = "https://block.gov/foo",
                        )
                    },
                ).scan(listOf("example.com"), stubIps = emptySet()).single()

            assertEquals(AttemptStatus.REDIR_SUSPICIOUS, result.http.status)
            assertEquals(DomainVerdict.BLOCKED, result.verdict)
        }

    @Test
    fun redirectToStubIpReturnsIspPage() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        AttemptResult(
                            status = AttemptStatus.REDIR_SUSPICIOUS,
                            statusCode = 302,
                            detail = "http://100.64.0.5/block",
                        )
                    },
                ).scan(listOf("example.com"), stubIps = setOf("100.64.0.5")).single()

            assertEquals(AttemptStatus.ISP_PAGE, result.http.status)
            assertEquals(DomainVerdict.ISP_PAGE, result.verdict)
        }

    @Test
    fun stubIpInRedirectQueryDoesNotIdentifyTheDestination() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        AttemptResult(
                            status = AttemptStatus.REDIR_SUSPICIOUS,
                            statusCode = 302,
                            detail = "https://example.net/redirect?target=100.64.0.5",
                        )
                    },
                ).scan(listOf("example.com"), stubIps = setOf("100.64.0.5")).single()

            assertEquals(AttemptStatus.REDIR_SUSPICIOUS, result.http.status)
            assertEquals(DomainVerdict.BLOCKED, result.verdict)
        }

    @Test
    fun sharedAddressAloneDoesNotCountAsIspPage() =
        runTest {
            var attempts = 0
            val result =
                scanner(
                    resolver = { listOf("100.64.0.5") },
                    attempts = {
                        attempts += 1
                        AttemptResult(AttemptStatus.OK)
                    },
                ).scan(listOf("example.com"), stubIps = setOf("100.64.0.5")).single()

            assertEquals(DomainVerdict.OK, result.verdict)
            assertEquals(3, attempts)
            assertEquals(AttemptStatus.OK, result.tls13.status)
        }

    @Test
    fun fakeIpShortCircuitsToFakeIp() =
        runTest {
            val result =
                scanner(resolver = { listOf("198.18.0.1") })
                    .scan(listOf("example.com"), stubIps = emptySet())
                    .single()

            assertEquals(DomainVerdict.FAKE_IP, result.verdict)
            assertEquals(AttemptStatus.FAKE_IP, result.tls13.status)
        }

    @Test
    fun tcp16BandTimeoutClassified() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        AttemptResult(
                            status = AttemptStatus.TCP16_BAND_TIMEOUT,
                            bytesRead = 17_000,
                            error = DpiProbeError.Unknown,
                        )
                    },
                ).scan(listOf("example.com"), stubIps = emptySet()).single()

            assertEquals(DomainVerdict.TCP16_BAND, result.verdict)
        }

    @Test
    fun tls12OnlyBlockDetectedWhenTls13Succeeds() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        when (it) {
                            ReachabilityProbeKind.TLS13 -> {
                                AttemptResult(AttemptStatus.OK, statusCode = 200)
                            }

                            ReachabilityProbeKind.TLS12 -> {
                                AttemptResult(
                                    AttemptStatus.ERROR,
                                    error = DpiProbeError.TlsRst,
                                )
                            }

                            ReachabilityProbeKind.HTTP -> {
                                AttemptResult(AttemptStatus.OK, statusCode = 200)
                            }
                        }
                    },
                ).scan(listOf("example.com"), stubIps = emptySet()).single()

            assertEquals(DomainVerdict.TLS_VERSION_BLOCK, result.verdict)
        }

    @Test
    fun tls13OnlyOriginThatAlertsProtocolVersionIsNotVersionBlock() =
        runTest {
            val result =
                scanner(
                    attempts = {
                        when (it) {
                            ReachabilityProbeKind.TLS12 -> {
                                AttemptResult(AttemptStatus.ERROR, error = DpiProbeError.TlsBlockVersion)
                            }

                            else -> {
                                AttemptResult(AttemptStatus.OK, statusCode = 200)
                            }
                        }
                    },
                ).scan(listOf("tls13-only.example"), stubIps = emptySet()).single()

            assertEquals(DomainVerdict.OK, result.verdict)
        }

    @Test
    fun defaultAttemptMapsSocketTimeoutInTcp16Band() {
        val result =
            DomainReachabilityScanner.classifyException(
                SocketTimeoutException("read timed out"),
                ProbeStage.READING_DATA,
                bytesRead = 16_384,
            )

        assertEquals(AttemptStatus.TCP16_BAND_TIMEOUT, result.status)
        assertEquals(DpiProbeError.Unknown, result.error)
        assertTrue(result.detail.contains("TCP16"))
    }

    @Test
    fun tcp16BandStartsOneTlsRecordBelowTheThreshold() {
        fun status(bytesRead: Int) =
            DomainReachabilityScanner
                .classifyException(SocketTimeoutException("read timed out"), ProbeStage.READING_DATA, bytesRead)
                .status

        assertEquals(AttemptStatus.ERROR, status(14_335))
        assertEquals(AttemptStatus.TCP16_BAND_TIMEOUT, status(14_336))
        assertEquals(AttemptStatus.TCP16_BAND_TIMEOUT, status(20_480))
        assertEquals(AttemptStatus.ERROR, status(20_481))
    }

    @Test
    fun defaultAttemptUsesDpiClassifierWithStage() {
        val result =
            DomainReachabilityScanner.classifyException(
                SocketTimeoutException("connect timed out"),
                ProbeStage.TCP_CONNECT,
                bytesRead = 0,
            )

        assertEquals(AttemptStatus.ERROR, result.status)
        assertEquals(DpiProbeError.SynDrop, result.error)
        assertEquals(ProbeStage.TCP_CONNECT, result.stage)
    }

    @Test
    fun httpAttemptUsesMockWebServer451ReturnsBlocked() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(451)
                        .body("blocked")
                        .build(),
                )
                server.start()

                val result = mockHttpRunner(server)("example.com", ReachabilityProbeKind.HTTP, emptySet())

                assertEquals(AttemptStatus.BLOCKED, result.status)
                assertEquals(451, result.statusCode)
                assertEquals(ProbeStage.READING_DATA, result.stage)
                assertEquals("HEAD", server.takeRequest(1, TimeUnit.SECONDS)?.method)
            }
        }

    @Test
    fun httpAttemptUsesMockWebServerRedirectClassification() =
        runTest {
            MockWebServer().use { server ->
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(301)
                        .addHeader("Location", "https://example.com/path")
                        .build(),
                )
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .addHeader("Location", "https://block.gov/path")
                        .build(),
                )
                server.start()
                val runner = mockHttpRunner(server)

                val sameDomain = runner("example.com", ReachabilityProbeKind.HTTP, emptySet())
                val foreignDomain = runner("example.com", ReachabilityProbeKind.HTTP, emptySet())

                assertEquals(AttemptStatus.REDIR_OK, sameDomain.status)
                assertEquals(AttemptStatus.REDIR_SUSPICIOUS, foreignDomain.status)
            }
        }

    @Test
    fun httpStreamThatStallsInsideTheTcp16BandIsReportedAsTcp16() =
        runTest {
            java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
                val serverThread =
                    Thread {
                        server.accept().use { client ->
                            client.getInputStream().read(ByteArray(512))
                            client.getOutputStream().write("HTTP/1.1 200 OK\r\n".toByteArray())
                            client.getOutputStream().write(ByteArray(18_000) { 'a'.code.toByte() })
                            client.getOutputStream().flush()
                            Thread.sleep(2_000)
                        }
                    }.apply { start() }
                val runner =
                    OkHttpDomainReachabilityAttemptRunner(
                        timeoutMs = 300,
                        endpointResolver =
                            ReachabilityProbeEndpointResolver { domain, _ ->
                                ReachabilityProbeEndpoint(
                                    connectHost = "127.0.0.1",
                                    port = server.localPort,
                                    hostHeader = domain,
                                )
                            },
                    )

                val result = runner("stall.example", ReachabilityProbeKind.HTTP, emptySet())

                assertEquals(AttemptStatus.TCP16_BAND_TIMEOUT, result.status)
                serverThread.join()
            }
        }

    @Test
    fun tlsAttemptUsesInjectedClientBuilder() =
        runTest {
            val builderCalls = AtomicInteger()
            val runner =
                OkHttpDomainReachabilityAttemptRunner(
                    timeoutMs = 100,
                    endpointResolver =
                        ReachabilityProbeEndpointResolver { domain, _ ->
                            ReachabilityProbeEndpoint(
                                connectHost = "127.0.0.1",
                                port = 9,
                                hostHeader = domain,
                            )
                        },
                    clientBuilder = { configure ->
                        builderCalls.incrementAndGet()
                        OkHttpClient.Builder().apply(configure).build()
                    },
                )

            val result = runner("example.com", ReachabilityProbeKind.TLS13, emptySet())

            assertEquals(AttemptStatus.ERROR, result.status)
            assertEquals(1, builderCalls.get())
        }

    @Test
    fun scanResultsCarryDiagnosticsTlsClientState() =
        runTest {
            val tlsState =
                DiagnosticsTlsClientState(
                    profileId = "chrome_stable",
                    nativeOwnedTlsAvailable = false,
                    fallbackActive = true,
                    fallbackReason = "android_okhttp_fingerprint_template",
                )

            val result =
                DomainReachabilityScanner(
                    resolver = { listOf("93.184.216.34") },
                    attemptRunner = { _, _, _, _ -> AttemptResult(AttemptStatus.OK) },
                    tlsClientStateProvider = { tlsState },
                ).scan(listOf("example.com"), stubIps = emptySet()).single()

            assertEquals(tlsState, result.tlsClientState)
        }

    @Test
    fun randomHostnameUsesFreshHostPerAttemptAndRecordsHosts() =
        runTest {
            val requestedHosts = mutableListOf<String?>()

            val result =
                DomainReachabilityScanner(
                    resolver = { listOf("93.184.216.34") },
                    attemptRunner = { _, _, _, requestedHost ->
                        requestedHosts += requestedHost
                        AttemptResult(AttemptStatus.OK, statusCode = 200)
                    },
                ).scan(listOf("example.com"), stubIps = emptySet(), randomHostname = true).single()

            val concreteHosts = requestedHosts.filterNotNull()
            assertEquals(3, concreteHosts.size)
            assertEquals(3, concreteHosts.toSet().size)
            assertEquals(concreteHosts, result.requestedHosts)
        }

    @Test
    fun withMaxConcurrentPreservesDiagnosticsTlsClientStateProvider() =
        runTest {
            val tlsState =
                DiagnosticsTlsClientState(
                    profileId = "chrome_stable",
                    nativeOwnedTlsAvailable = false,
                    fallbackActive = true,
                    fallbackReason = "android_okhttp_fingerprint_template",
                )

            val result =
                DomainReachabilityScanner(
                    resolver = { listOf("93.184.216.34") },
                    attemptRunner = { _, _, _, _ -> AttemptResult(AttemptStatus.OK) },
                    tlsClientStateProvider = { tlsState },
                ).withMaxConcurrent(2)
                    .scan(listOf("example.com"), stubIps = emptySet())
                    .single()

            assertEquals(tlsState, result.tlsClientState)
        }

    private fun scanner(
        resolver: suspend (String) -> List<String> = { listOf("93.184.216.34") },
        attempts: suspend (
            ReachabilityProbeKind,
        ) -> AttemptResult = { AttemptResult(AttemptStatus.OK, statusCode = 200) },
    ): DomainReachabilityScanner =
        DomainReachabilityScanner(
            resolver = resolver,
            attemptRunner =
                { _, kind, _, _ -> attempts(kind) },
        )

    private fun mockHttpRunner(server: MockWebServer): OkHttpDomainReachabilityAttemptRunner =
        OkHttpDomainReachabilityAttemptRunner(
            timeoutMs = 1_000,
            endpointResolver =
                ReachabilityProbeEndpointResolver { domain, _ ->
                    ReachabilityProbeEndpoint(
                        connectHost = "127.0.0.1",
                        port = server.port,
                        hostHeader = domain,
                    )
                },
        )
}
