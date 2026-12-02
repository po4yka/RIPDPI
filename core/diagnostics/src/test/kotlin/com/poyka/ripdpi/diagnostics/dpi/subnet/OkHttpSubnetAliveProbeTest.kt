package com.poyka.ripdpi.diagnostics.dpi.subnet

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

class OkHttpSubnetAliveProbeTest {
    @Test
    fun successfulAndRejectedResponsesComeFromTheSampledAddress() =
        runBlocking {
            withHttpsServer { server, trusted ->
                val address = "127.0.0.1:${server.port}"
                server.enqueue(MockResponse.Builder().code(204).build())
                server.enqueue(MockResponse.Builder().code(403).build())
                server.enqueue(
                    MockResponse
                        .Builder()
                        .code(302)
                        .addHeader("Location", "https://127.0.0.1:1/unrelated")
                        .build(),
                )
                assertEquals(SubnetAliveProbeResult.HttpsSuccess, trusted.probe(address, 3_000))
                assertEquals(SubnetAliveProbeResult.HttpsOtherResponse, trusted.probe(address, 3_000))
                assertEquals(SubnetAliveProbeResult.HttpsOtherResponse, trusted.probe(address, 3_000))
                assertEquals(3, server.requestCount)
            }
        }

    @Test
    fun untrustedCertificateAndMissingHttpResponseHaveDifferentOutcomes() =
        runBlocking {
            withHttpsServer { server, trusted ->
                val address = "127.0.0.1:${server.port}"
                assertEquals(SubnetAliveProbeResult.TlsFailure, OkHttpSubnetAliveProbe().probe(address, 3_000))
                server.enqueue(MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).build())
                assertEquals(SubnetAliveProbeResult.TcpConnected, trusted.probe(address, 1_000))
            }
        }

    @Test
    fun connectionRefusalDoesNotCountAsTcpReachability() =
        runBlocking {
            val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            assertEquals(SubnetAliveProbeResult.Unreachable, OkHttpSubnetAliveProbe().probe("127.0.0.1:$port", 1_000))
        }

    private suspend fun withHttpsServer(block: suspend (MockWebServer, OkHttpSubnetAliveProbe) -> Unit) {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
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
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            block(server, OkHttpSubnetAliveProbe(client))
        }
    }
}
