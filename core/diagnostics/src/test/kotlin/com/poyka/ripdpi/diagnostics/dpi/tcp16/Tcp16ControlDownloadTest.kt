package com.poyka.ripdpi.diagnostics.dpi.tcp16

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy

class Tcp16ControlDownloadTest {
    @Test
    fun onlyCompleteKnownSizeHttpsResponsePasses() =
        runTest {
            val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
            val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
            val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
            val client =
                OkHttpClient
                    .Builder()
                    .sslSocketFactory(
                        clientTls.sslSocketFactory(),
                        clientTls.trustManager,
                    ).build()
            MockWebServer().use { server ->
                server.useHttps(serverTls.sslSocketFactory())
                server.start()
                val http1 = client.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()
                val download = Tcp16ControlDownload(http1, server.url("/object"))
                val size = 32_768
                for (length in listOf(size - 1, size + 1, size)) {
                    server.enqueue(MockResponse.Builder().chunkedBody("x".repeat(length), 4096).build())
                    val sample = download.measure()
                    assertEquals(
                        if (length ==
                            size
                        ) {
                            Tcp16TransferOutcome.COMPLETE
                        } else {
                            Tcp16TransferOutcome.FAILED
                        },
                        sample.outcome,
                    )
                    assertEquals(length.toLong(), sample.rxBytes)
                    assertEquals(0L, sample.txBytes)
                    assertNotNull(sample.txElapsedMs)
                    assertNotNull(sample.rxElapsedMs)
                    assertNotNull(sample.peerIp)
                }
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .addHeader("Location", "/elsewhere")
                        .build(),
                )
                assertEquals(Tcp16TransferOutcome.FAILED, download.measure().outcome)
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(503)
                        .addHeader("Retry-After", "0")
                        .build(),
                )
                assertEquals(Tcp16TransferOutcome.FAILED, download.measure().outcome)
                val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("localhost", server.port))
                val proxied = client.newBuilder().proxy(proxy).build()
                val skipped = Tcp16ControlDownload(proxied, server.url("/object")).measure()
                assertEquals(Tcp16TransferOutcome.FAILED, skipped.outcome)
                assertNull(skipped.peerIp)
                server.enqueue(MockResponse.Builder().body("z".repeat(size)).build())
                val fixedLength = Tcp16ControlDownload(client, server.url("/object")).measure()
                assertEquals(Tcp16TransferOutcome.COMPLETE, fixedLength.outcome)
                assertEquals(size.toLong(), fixedLength.rxBytes)
                server.enqueue(
                    MockResponse
                        .Builder()
                        .body("z".repeat(size))
                        .addHeader("Content-Encoding", "gzip")
                        .addHeader("Content-Encoding", "identity")
                        .build(),
                )
                assertEquals(Tcp16TransferOutcome.FAILED, download.measure().outcome)
                assertEquals(7, server.requestCount)
            }
        }
}
