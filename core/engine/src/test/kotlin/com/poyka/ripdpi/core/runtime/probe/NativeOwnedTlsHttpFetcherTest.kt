package com.poyka.ripdpi.core.runtime.probe

import com.poyka.ripdpi.core.NativeOwnedTlsHttpFetcherBindings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.util.Base64

class NativeOwnedTlsHttpFetcherTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `execute decodes native response body`() =
        runTest {
            val expected = "catalog".toByteArray()
            val fetcher =
                DefaultNativeOwnedTlsHttpFetcher(
                    bindings =
                        FakeNativeOwnedTlsHttpFetcherBindings(
                            payload =
                                json.encodeToString(
                                    FakeNativeResponse(
                                        statusCode = 200,
                                        bodyBase64 = Base64.getEncoder().encodeToString(expected),
                                        finalUrl = "https://cdn.example.test/catalog.json",
                                        contentType = "text/plain; charset=windows-1251",
                                        tlsProfileId = "chrome_stable",
                                        tlsProfileCatalogVersion = "v1",
                                        tlsJa3ParityTarget = "chrome-stable",
                                        tlsJa4ParityTarget = "chrome-stable",
                                        tlsBrowserFamily = "chrome",
                                        tlsBrowserTrack = "android-stable",
                                        tlsTemplateAlpn = "h2_http11",
                                        tlsTemplateExtensionOrderFamily = "chromium_permuted",
                                        tlsTemplateGreaseStyle = "chromium_single_grease",
                                        tlsTemplateSupportedGroupsProfile = "x25519_p256_p384",
                                        tlsTemplateKeyShareProfile = "x25519_primary",
                                        tlsTemplateRecordChoreography = "single_record",
                                        tlsTemplateEchCapable = false,
                                        tlsTemplateEchBootstrapPolicy = "none",
                                        tlsTemplateEchBootstrapResolverId = null,
                                        tlsTemplateEchOuterExtensionPolicy = "not_applicable",
                                        clientHelloSizeHint = 512,
                                        clientHelloInvariantStatus = "satisfied",
                                    ),
                                ),
                        ),
                )

            val result =
                fetcher.execute(
                    NativeOwnedTlsHttpRequest(
                        url = "https://raw.githubusercontent.com/example/catalog.json",
                        tlsProfileId = "chrome_stable",
                    ),
                )

            assertEquals(200, result.statusCode)
            assertEquals("text/plain; charset=windows-1251", result.contentType)
            assertEquals("https://cdn.example.test/catalog.json", result.finalUrl)
            assertArrayEquals(expected, result.body)
            assertEquals("chrome_stable", result.tlsProfileId)
            assertEquals("v1", result.tlsProfileCatalogVersion)
            assertEquals("chrome-stable", result.tlsJa3ParityTarget)
            assertEquals("chrome-stable", result.tlsJa4ParityTarget)
            assertEquals("chrome", result.tlsBrowserFamily)
            assertEquals("android-stable", result.tlsBrowserTrack)
            assertEquals("h2_http11", result.tlsTemplateAlpn)
            assertEquals("chromium_permuted", result.tlsTemplateExtensionOrderFamily)
            assertEquals("chromium_single_grease", result.tlsTemplateGreaseStyle)
            assertEquals("x25519_p256_p384", result.tlsTemplateSupportedGroupsProfile)
            assertEquals("x25519_primary", result.tlsTemplateKeyShareProfile)
            assertEquals("single_record", result.tlsTemplateRecordChoreography)
            assertEquals(false, result.tlsTemplateEchCapable)
            assertEquals("none", result.tlsTemplateEchBootstrapPolicy)
            assertNull(result.tlsTemplateEchBootstrapResolverId)
            assertEquals("not_applicable", result.tlsTemplateEchOuterExtensionPolicy)
            assertEquals(512, result.clientHelloSizeHint)
            assertEquals("satisfied", result.clientHelloInvariantStatus)
        }

    @Test(expected = IOException::class)
    fun `execute surfaces native bridge errors`() =
        runTest {
            val fetcher =
                DefaultNativeOwnedTlsHttpFetcher(
                    bindings =
                        FakeNativeOwnedTlsHttpFetcherBindings(
                            payload = json.encodeToString(FakeNativeResponse(error = "TLS handshake failed")),
                        ),
                )

            fetcher.execute(
                NativeOwnedTlsHttpRequest(
                    url = "https://raw.githubusercontent.com/example/catalog.json",
                    tlsProfileId = "chrome_stable",
                ),
            )
        }

    @Test
    fun `execute tolerates missing mimicry metadata`() =
        runTest {
            val fetcher =
                DefaultNativeOwnedTlsHttpFetcher(
                    bindings =
                        FakeNativeOwnedTlsHttpFetcherBindings(
                            payload =
                                json.encodeToString(
                                    FakeNativeResponse(
                                        statusCode = 204,
                                        bodyBase64 = Base64.getEncoder().encodeToString(ByteArray(0)),
                                    ),
                                ),
                        ),
                )

            val result =
                fetcher.execute(
                    NativeOwnedTlsHttpRequest(
                        url = "https://raw.githubusercontent.com/example/catalog.json",
                        tlsProfileId = "chrome_stable",
                    ),
                )

            assertEquals(204, result.statusCode)
            assertNull(result.contentType)
            assertNull(result.tlsProfileId)
            assertNull(result.tlsProfileCatalogVersion)
            assertNull(result.tlsJa3ParityTarget)
            assertNull(result.tlsJa4ParityTarget)
            assertNull(result.tlsBrowserFamily)
            assertNull(result.tlsBrowserTrack)
            assertNull(result.tlsTemplateAlpn)
            assertNull(result.tlsTemplateExtensionOrderFamily)
            assertNull(result.tlsTemplateGreaseStyle)
            assertNull(result.tlsTemplateSupportedGroupsProfile)
            assertNull(result.tlsTemplateKeyShareProfile)
            assertNull(result.tlsTemplateRecordChoreography)
            assertNull(result.tlsTemplateEchCapable)
            assertNull(result.tlsTemplateEchBootstrapPolicy)
            assertNull(result.tlsTemplateEchBootstrapResolverId)
            assertNull(result.tlsTemplateEchOuterExtensionPolicy)
            assertNull(result.clientHelloSizeHint)
            assertNull(result.clientHelloInvariantStatus)
        }

    private class FakeNativeOwnedTlsHttpFetcherBindings(
        private val payload: String,
    ) : NativeOwnedTlsHttpFetcherBindings {
        override fun createRequest(): Long = 1L

        override fun execute(
            requestHandle: Long,
            requestJson: String,
        ): String = payload

        override fun cancelRequest(requestHandle: Long) = Unit

        override fun releaseRequest(requestHandle: Long) = Unit
    }

    @Serializable
    private data class FakeNativeResponse(
        val statusCode: Int? = null,
        val bodyBase64: String? = null,
        val finalUrl: String? = null,
        val contentType: String? = null,
        val tlsProfileId: String? = null,
        val tlsProfileCatalogVersion: String? = null,
        val tlsJa3ParityTarget: String? = null,
        val tlsJa4ParityTarget: String? = null,
        val tlsBrowserFamily: String? = null,
        val tlsBrowserTrack: String? = null,
        val tlsTemplateAlpn: String? = null,
        val tlsTemplateExtensionOrderFamily: String? = null,
        val tlsTemplateGreaseStyle: String? = null,
        val tlsTemplateSupportedGroupsProfile: String? = null,
        val tlsTemplateKeyShareProfile: String? = null,
        val tlsTemplateRecordChoreography: String? = null,
        val tlsTemplateEchCapable: Boolean? = null,
        val tlsTemplateEchBootstrapPolicy: String? = null,
        val tlsTemplateEchBootstrapResolverId: String? = null,
        val tlsTemplateEchOuterExtensionPolicy: String? = null,
        val clientHelloSizeHint: Int? = null,
        val clientHelloInvariantStatus: String? = null,
        val error: String? = null,
    )
}
