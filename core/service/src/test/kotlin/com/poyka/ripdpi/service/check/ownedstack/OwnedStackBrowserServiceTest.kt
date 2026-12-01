package com.poyka.ripdpi.service.check.ownedstack

import com.poyka.ripdpi.core.runtime.probe.NativeOwnedTlsHttpFetcher
import com.poyka.ripdpi.core.runtime.probe.NativeOwnedTlsHttpRequest
import com.poyka.ripdpi.core.runtime.probe.NativeOwnedTlsHttpResult
import com.poyka.ripdpi.core.testing.FaultOutcome
import com.poyka.ripdpi.core.testing.FaultQueue
import com.poyka.ripdpi.core.testing.FaultSpec
import com.poyka.ripdpi.core.testing.faultThrowable
import com.poyka.ripdpi.data.network.DirectDnsClassification
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityObservation
import com.poyka.ripdpi.service.platform.io.OwnedTlsClientFactory
import com.poyka.ripdpi.service.platform.io.OwnedTlsFingerprintSelection
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestServerCapabilityStore
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.URI
import java.net.URISyntaxException
import java.security.cert.CertificateException
import javax.inject.Provider
import javax.net.ssl.SSLHandshakeException

class OwnedStackBrowserServiceTest {
    @Test
    fun `url validation throws only the exception types the browser ViewModel catches`() {
        // OwnedStackBrowserViewModel maps exactly these two types to a localized error.
        listOf("", "   ", "http://example.com", "ftp://example.com", "https:///path").forEach { input ->
            assertThrows(IllegalArgumentException::class.java) { normalizeOwnedStackBrowserUrl(input) }
        }
        listOf("foo bar", "https://exa mple.com").forEach { input ->
            assertThrows(URISyntaxException::class.java) { normalizeOwnedStackBrowserUrl(input) }
        }
        assertEquals("https://example.com", normalizeOwnedStackBrowserUrl(" example.com "))
    }

    @Test
    fun `secure client uses platform path when confirmed ECH-capable authority is cached`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val capabilityStore =
                TestServerCapabilityStore().also { store ->
                    store.rememberDirectPathObservation(
                        fingerprint = fingerprint,
                        authority = "example.org:443",
                        observation =
                            ServerCapabilityObservation(
                                dnsClassification = DirectDnsClassification.ECH_CAPABLE,
                            ),
                        recordedAt = System.currentTimeMillis(),
                    )
                }
            val platformExecutor =
                FakeOwnedStackPlatformBrowserExecutor {
                    OwnedStackPlatformResponse(
                        finalUrl = "https://example.org/final",
                        statusCode = 200,
                        body = "platform ok".toByteArray(),
                        contentType = "text/plain",
                    )
                }
            val client =
                DefaultSecureHttpClient(
                    supportProvider =
                        FixedOwnedStackBrowserSupportProvider(
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = true,
                            ),
                        ),
                    platformExecutorProvider = providerOf(platformExecutor),
                    nativeOwnedTlsHttpFetcher = FakeNativeOwnedTlsHttpFetcher(),
                    tlsClientFactory = FakeOwnedTlsClientFactory(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    serverCapabilityStore = capabilityStore,
                )

            val response =
                client.execute(
                    SecureHttpRequest(
                        url = "example.org/final",
                        echMode = SecureHttpEchMode.REQUIRE_CONFIRMED,
                    ),
                )

            assertEquals(OwnedStackBrowserBackend.HTTP_ENGINE, response.backend)
            assertEquals(SecureHttpEchMode.REQUIRE_CONFIRMED, response.executionTrace.effectiveEchMode)
            assertTrue(response.executionTrace.confirmedEchCapableAuthority)
            assertEquals(1, platformExecutor.requests.size)
            assertTrue(platformExecutor.requests.single().quicEnabled)
        }

    @Test
    fun `secure client retries with H2-only platform stack after QUIC-capable failure`() =
        runTest {
            val platformExecutor =
                FakeOwnedStackPlatformBrowserExecutor(failures = listOf(ConnectException("quic path failed"))) {
                    OwnedStackPlatformResponse(
                        finalUrl = "https://example.org/h2",
                        statusCode = 200,
                        body = "h2 ok".toByteArray(),
                        contentType = "text/plain",
                    )
                }.apply {
                    faults.enqueue(
                        FaultSpec(
                            target = OwnedStackPlatformFaultTarget.EXECUTE,
                            outcome = FaultOutcome.EXCEPTION,
                        ),
                    )
                }
            val client =
                DefaultSecureHttpClient(
                    supportProvider =
                        FixedOwnedStackBrowserSupportProvider(
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = false,
                            ),
                        ),
                    platformExecutorProvider = providerOf(platformExecutor),
                    nativeOwnedTlsHttpFetcher = FakeNativeOwnedTlsHttpFetcher(),
                    tlsClientFactory = FakeOwnedTlsClientFactory(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    serverCapabilityStore = TestServerCapabilityStore(),
                )

            val response = client.execute(SecureHttpRequest(url = "example.org/h2"))

            assertEquals(OwnedStackBrowserBackend.HTTP_ENGINE, response.backend)
            assertTrue(response.executionTrace.platformAttempted)
            assertTrue(response.executionTrace.h2RetryTriggered)
            assertEquals(SecureHttpQuicPolicy.H2_ONLY, response.executionTrace.finalQuicPolicy)
            assertEquals(listOf(true, false), platformExecutor.requests.map(OwnedStackPlatformRequest::quicEnabled))
        }

    @Test
    fun `secure client propagates nested platform certificate rejection without retry or fallback`() =
        runTest {
            val failure =
                IOException(
                    "platform request failed",
                    SSLHandshakeException("certificate validation failed").apply {
                        initCause(CertificateException("certificate transparency validation failed"))
                    },
                )
            val platformExecutor =
                FakeOwnedStackPlatformBrowserExecutor(failures = listOf(failure)).apply {
                    faults.enqueue(
                        FaultSpec(
                            target = OwnedStackPlatformFaultTarget.EXECUTE,
                            outcome = FaultOutcome.EXCEPTION,
                        ),
                    )
                }
            val nativeFetcher = FakeNativeOwnedTlsHttpFetcher()
            val client =
                DefaultSecureHttpClient(
                    supportProvider =
                        FixedOwnedStackBrowserSupportProvider(
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = true,
                            ),
                        ),
                    platformExecutorProvider = providerOf(platformExecutor),
                    nativeOwnedTlsHttpFetcher = nativeFetcher,
                    tlsClientFactory = FakeOwnedTlsClientFactory(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    serverCapabilityStore = TestServerCapabilityStore(),
                )

            val result = runCatching { client.execute(SecureHttpRequest(url = "example.org")) }

            assertSame(failure, result.exceptionOrNull())
            assertEquals(1, platformExecutor.requests.size)
            assertTrue(nativeFetcher.requests.isEmpty())
        }

    @Test
    fun `secure client propagates H2 certificate rejection after QUIC transport failure without native fallback`() =
        runTest {
            val failure =
                IOException(
                    "H2 platform request failed",
                    SSLHandshakeException("certificate validation failed").apply {
                        initCause(CertificateException("certificate transparency validation failed"))
                    },
                )
            val platformExecutor =
                FakeOwnedStackPlatformBrowserExecutor(
                    failures = listOf(ConnectException("quic path failed"), failure),
                ).apply {
                    repeat(2) {
                        faults.enqueue(
                            FaultSpec(
                                target = OwnedStackPlatformFaultTarget.EXECUTE,
                                outcome = FaultOutcome.EXCEPTION,
                            ),
                        )
                    }
                }
            val nativeFetcher = FakeNativeOwnedTlsHttpFetcher()
            val client =
                DefaultSecureHttpClient(
                    supportProvider =
                        FixedOwnedStackBrowserSupportProvider(
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = true,
                            ),
                        ),
                    platformExecutorProvider = providerOf(platformExecutor),
                    nativeOwnedTlsHttpFetcher = nativeFetcher,
                    tlsClientFactory = FakeOwnedTlsClientFactory(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    serverCapabilityStore = TestServerCapabilityStore(),
                )

            val result = runCatching { client.execute(SecureHttpRequest(url = "example.org")) }

            assertSame(failure, result.exceptionOrNull())
            assertEquals(listOf(true, false), platformExecutor.requests.map(OwnedStackPlatformRequest::quicEnabled))
            assertTrue(nativeFetcher.requests.isEmpty())
        }

    @Test
    fun `secure client propagates opaque platform failure without retry or native fallback`() =
        runTest {
            val failure = IOException("platform request failed without a typed cause")
            val platformExecutor =
                FakeOwnedStackPlatformBrowserExecutor(failures = listOf(failure)).apply {
                    faults.enqueue(
                        FaultSpec(
                            target = OwnedStackPlatformFaultTarget.EXECUTE,
                            outcome = FaultOutcome.EXCEPTION,
                        ),
                    )
                }
            val nativeFetcher = FakeNativeOwnedTlsHttpFetcher()
            val client =
                DefaultSecureHttpClient(
                    supportProvider =
                        FixedOwnedStackBrowserSupportProvider(
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = true,
                            ),
                        ),
                    platformExecutorProvider = providerOf(platformExecutor),
                    nativeOwnedTlsHttpFetcher = nativeFetcher,
                    tlsClientFactory = FakeOwnedTlsClientFactory(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    serverCapabilityStore = TestServerCapabilityStore(),
                )

            val result = runCatching { client.execute(SecureHttpRequest(url = "example.org")) }

            assertSame(failure, result.exceptionOrNull())
            assertEquals(1, platformExecutor.requests.size)
            assertTrue(nativeFetcher.requests.isEmpty())
        }

    @Test
    fun `secure client falls back to native after typed transport failures on both platform attempts`() =
        runTest {
            val platformExecutor =
                FakeOwnedStackPlatformBrowserExecutor(
                    failures = listOf(ConnectException("quic path failed"), ConnectException("H2 path failed")),
                ).apply {
                    repeat(2) {
                        faults.enqueue(
                            FaultSpec(
                                target = OwnedStackPlatformFaultTarget.EXECUTE,
                                outcome = FaultOutcome.EXCEPTION,
                            ),
                        )
                    }
                }
            val nativeFetcher = FakeNativeOwnedTlsHttpFetcher()
            val client =
                DefaultSecureHttpClient(
                    supportProvider =
                        FixedOwnedStackBrowserSupportProvider(
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = true,
                            ),
                        ),
                    platformExecutorProvider = providerOf(platformExecutor),
                    nativeOwnedTlsHttpFetcher = nativeFetcher,
                    tlsClientFactory = FakeOwnedTlsClientFactory(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    serverCapabilityStore = TestServerCapabilityStore(),
                )

            val response = client.execute(SecureHttpRequest(url = "example.org"))

            assertEquals(OwnedStackBrowserBackend.NATIVE_OWNED_TLS, response.backend)
            assertEquals(OwnedStackNativeFallbackReason.PLATFORM_FAILURE, response.executionTrace.nativeFallbackReason)
            assertEquals(listOf(true, false), platformExecutor.requests.map(OwnedStackPlatformRequest::quicEnabled))
            assertEquals(1, nativeFetcher.requests.size)
        }

    @Test
    fun `secure client falls back to native when confirmed ECH is required but not cached`() =
        runTest {
            val nativeFetcher =
                FakeNativeOwnedTlsHttpFetcher(
                    result =
                        NativeOwnedTlsHttpResult(
                            statusCode = 200,
                            body = "fallback ok".toByteArray(),
                            finalUrl = "https://blocked.example/",
                        ),
                )
            val client =
                DefaultSecureHttpClient(
                    supportProvider =
                        FixedOwnedStackBrowserSupportProvider(
                            OwnedStackBrowserSupport(
                                platformHttpEngineAvailable = true,
                                android17EchEligible = true,
                            ),
                        ),
                    platformExecutorProvider = providerOf(FakeOwnedStackPlatformBrowserExecutor()),
                    nativeOwnedTlsHttpFetcher = nativeFetcher,
                    tlsClientFactory = FakeOwnedTlsClientFactory(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    serverCapabilityStore = TestServerCapabilityStore(),
                )

            val response =
                client.execute(
                    SecureHttpRequest(
                        url = "blocked.example",
                        echMode = SecureHttpEchMode.REQUIRE_CONFIRMED,
                    ),
                )

            assertEquals(OwnedStackBrowserBackend.NATIVE_OWNED_TLS, response.backend)
            assertEquals(
                OwnedStackNativeFallbackReason.ECH_CONFIRMATION_MISSING,
                response.executionTrace.nativeFallbackReason,
            )
            assertFalse(response.executionTrace.platformAttempted)
            assertEquals("https://blocked.example", nativeFetcher.requests.single().url)
        }

    @Test
    fun `browser service delegates through secure client and decodes response body`() =
        runTest {
            val browserService =
                DefaultOwnedStackBrowserService(
                    secureHttpClient =
                        FakeSecureHttpClient(
                            response =
                                SecureHttpResponse(
                                    requestedUrl = "https://example.org/",
                                    finalUrl = "https://example.org/final",
                                    statusCode = 200,
                                    body = "<html><body>Hello</body></html>".toByteArray(),
                                    contentType = "text/html; charset=UTF-8",
                                    backend = OwnedStackBrowserBackend.HTTP_ENGINE,
                                    android17EchEligible = true,
                                    executionTrace =
                                        OwnedStackExecutionTrace(
                                            platformAttempted = true,
                                            effectiveEchMode = SecureHttpEchMode.OPPORTUNISTIC,
                                        ),
                                ),
                        ),
                )

            val page = browserService.fetch("example.org")

            assertEquals(OwnedStackBrowserBackend.HTTP_ENGINE, page.backend)
            assertEquals("https://example.org/final", page.finalUrl)
            assertEquals("<html><body>Hello</body></html>", page.bodyText)
            assertTrue(page.executionTrace.platformAttempted)
        }

    @Test
    fun `native fallback preserves media type and decodes text with the declared charset`() =
        runTest {
            val cases =
                listOf(
                    Triple(
                        "text/plain; charset=windows-1251",
                        byteArrayOf(
                            0xCF.toByte(),
                            0xF0.toByte(),
                            0xE8.toByte(),
                            0xE2.toByte(),
                            0xE5.toByte(),
                            0xF2.toByte(),
                        ),
                        "Привет",
                    ),
                    Triple("text/plain; charset=UTF-8", "Привет".toByteArray(), "Привет"),
                    Triple("application/octet-stream", byteArrayOf(0, 1, 2), "Binary response (3 bytes)."),
                )
            for ((contentType, body, expected) in cases) {
                val client =
                    DefaultSecureHttpClient(
                        supportProvider = FixedOwnedStackBrowserSupportProvider(OwnedStackBrowserSupport(false, false)),
                        platformExecutorProvider = providerOf(FakeOwnedStackPlatformBrowserExecutor()),
                        nativeOwnedTlsHttpFetcher =
                            FakeNativeOwnedTlsHttpFetcher(
                                NativeOwnedTlsHttpResult(
                                    statusCode = 200,
                                    body = body,
                                    finalUrl = "https://example.org/",
                                    contentType = contentType,
                                ),
                            ),
                        tlsClientFactory = FakeOwnedTlsClientFactory(),
                        networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                        serverCapabilityStore = TestServerCapabilityStore(),
                    )
                val page = DefaultOwnedStackBrowserService(client).fetch("example.org/")
                assertEquals(expected, page.bodyText)
                assertEquals(contentType, page.contentType)
                assertEquals(OwnedStackBrowserBackend.NATIVE_OWNED_TLS, page.backend)
            }
        }

    @Test
    fun `launch helper normalizes authority to https url`() {
        assertEquals("https://example.org:443/", ownedStackBrowserLaunchUrl("example.org:443"))
    }

    @Test
    fun `normalizeUrl rejects non https schemes`() {
        val browserService =
            DefaultOwnedStackBrowserService(
                secureHttpClient = FakeSecureHttpClient(),
            )

        val error =
            runCatching { browserService.normalizeUrl("http://example.org") }
                .exceptionOrNull()

        requireNotNull(error)
        assertTrue(error.message?.contains("HTTPS") == true)
    }
}

private class FixedOwnedStackBrowserSupportProvider(
    private val support: OwnedStackBrowserSupport,
) : OwnedStackBrowserSupportProvider {
    override fun current(): OwnedStackBrowserSupport = support
}

private class FakeOwnedStackPlatformBrowserExecutor(
    private val failures: List<Throwable> = emptyList(),
    private val block: suspend (OwnedStackPlatformRequest) -> OwnedStackPlatformResponse =
        {
            OwnedStackPlatformResponse(
                finalUrl = "https://example.org/",
                statusCode = 200,
                body = ByteArray(0),
                contentType = "text/plain",
            )
        },
) : OwnedStackPlatformBrowserExecutor {
    val faults = FaultQueue<OwnedStackPlatformFaultTarget>()
    val requests = mutableListOf<OwnedStackPlatformRequest>()

    override suspend fun execute(request: OwnedStackPlatformRequest): OwnedStackPlatformResponse {
        requests += request
        faults.next(OwnedStackPlatformFaultTarget.EXECUTE)?.let { fault ->
            throw failures.getOrNull(requests.lastIndex) ?: faultThrowable(fault.outcome, fault.message)
        }
        return block(request)
    }
}

private enum class OwnedStackPlatformFaultTarget {
    EXECUTE,
}

private class FakeSecureHttpClient(
    private val support: OwnedStackBrowserSupport = OwnedStackBrowserSupport(true, true),
    private val response: SecureHttpResponse =
        SecureHttpResponse(
            requestedUrl = "https://example.org/",
            finalUrl = "https://example.org/",
            statusCode = 200,
            body = ByteArray(0),
            contentType = "text/plain",
            backend = OwnedStackBrowserBackend.HTTP_ENGINE,
            android17EchEligible = true,
        ),
) : SecureHttpClient {
    override fun currentSupport(): OwnedStackBrowserSupport = support

    override fun normalizeUrl(rawUrl: String): String =
        rawUrl.trim().let { candidate ->
            require(candidate.isNotBlank()) { "Enter a URL to open in the RIPDPI browser." }
            val withScheme =
                if ("://" in candidate) {
                    candidate
                } else {
                    "https://$candidate"
                }
            val parsed = URI(withScheme)
            require(parsed.scheme.equals("https", ignoreCase = true)) {
                "Only HTTPS URLs are supported in the RIPDPI browser."
            }
            require(!parsed.host.isNullOrBlank()) { "Enter a valid HTTPS host." }
            parsed.toString()
        }

    override suspend fun execute(request: SecureHttpRequest): SecureHttpResponse = response
}

private class FakeNativeOwnedTlsHttpFetcher(
    private val result: NativeOwnedTlsHttpResult =
        NativeOwnedTlsHttpResult(
            statusCode = 200,
            body = ByteArray(0),
            finalUrl = "https://example.org/",
        ),
) : NativeOwnedTlsHttpFetcher {
    val requests = mutableListOf<NativeOwnedTlsHttpRequest>()

    override suspend fun execute(request: NativeOwnedTlsHttpRequest): NativeOwnedTlsHttpResult {
        requests += request
        return result
    }
}

private class FakeOwnedTlsClientFactory(
    private val selection: OwnedTlsFingerprintSelection =
        OwnedTlsFingerprintSelection(
            profileId = "firefox_ech_stable",
            tlsTemplateEchCapable = true,
        ),
) : OwnedTlsClientFactory {
    override fun currentProfile(): String = selection.profileId

    override fun selectionForAuthority(authority: String?): OwnedTlsFingerprintSelection = selection

    override fun create(
        forcedTlsVersions: List<okhttp3.TlsVersion>?,
        configure: OkHttpClient.Builder.() -> Unit,
    ): OkHttpClient = OkHttpClient.Builder().apply(configure).build()

    override fun createForAuthority(
        authority: String?,
        forcedTlsVersions: List<okhttp3.TlsVersion>?,
        configure: OkHttpClient.Builder.() -> Unit,
    ): OkHttpClient = OkHttpClient.Builder().apply(configure).build()
}

private fun <T> providerOf(value: T): Provider<T> = Provider { value }
