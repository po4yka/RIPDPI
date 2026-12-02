package com.poyka.ripdpi.diagnostics.dpi.tcp16

import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Tcp16TrainConfirmationTest {
    @Test
    fun diagnosticTrainRepeatsInterruptedTransferOnceOnFreshTlsConnection() =
        runTest {
            val certificate = HeldCertificate.Builder().commonName("name.test").build()
            val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
            val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
            MockWebServer().use { server ->
                server.useHttps(serverTls.sslSocketFactory())
                server.startTrain(6)
                val probe =
                    Tcp16FatHeaderProbe(
                        requestRunner =
                            OkHttpTcp16RequestRunner.withClientBuilder { configure ->
                                OkHttpClient
                                    .Builder()
                                    .sslSocketFactory(
                                        clientTls.sslSocketFactory(),
                                        clientTls.trustManager,
                                    ).apply(configure)
                                    .build()
                            },
                        confirmationRunner = healthyControl(),
                    )
                val target =
                    target(
                        server,
                    ).copy(transport = Tcp16Transport.HTTPS, httpAuthority = "authority.test:${server.port}")
                val result = probe.run(listOf(target), mapOf(target.id to 25L), randomHostname = true).single()

                assertEquals(Tcp16Verdict.PADDED_TRAIN_INTERRUPTED, result.verdict)
                assertEquals(6 + 16, server.requestCount)
                val requests = List(server.requestCount) { requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }
                val first = requests.take(6)
                val repeat = requests.drop(6)
                assertEquals(2, requests.map { it.connectionIndex }.distinct().size)
                assertEquals(1, repeat.map { it.connectionIndex }.distinct().size)
                assertEquals(first.map { it.headers["X-Pad"] }, repeat.take(6).map { it.headers["X-Pad"] })
                assertEquals(listOf(target.httpAuthority), requests.map { it.headers["Host"] }.distinct())
                assertEquals(listOf(listOf(result.tlsServerName)), requests.map { it.handshakeServerNames }.distinct())
                assertEquals(1, requests.map { requireNotNull(it.handshake).tlsVersion }.distinct().size)

                val original = requireNotNull(result.transfer)
                val confirmation = requireNotNull(result.confirmation)
                assertEquals(Tcp16RepeatVerdict.ISOLATED, confirmation.verdict)
                assertEquals(original, confirmation.original)
                assertEquals(Tcp16TransferDirection.REQUEST_TRAIN, original.direction)
                assertEquals(Tcp16ByteBasis.HTTP1_HEADERS, original.byteBasis)
                assertEquals(first.sumOf { it.headerSize() }, original.txBytes)
                assertEquals(5L * ResponseBlock.length, original.rxBytes)
                assertNotNull(original.txElapsedMs)
                assertTrue(requireNotNull(original.rxElapsedMs) >= 50L)
                assertEquals(repeat.sumOf { it.headerSize() }, confirmation.retry?.txBytes)
                assertEquals(16L * ResponseBlock.length, confirmation.retry?.rxBytes)
            }
        }

    @Test
    fun retryMustStopAtSameRequestToReproduceTrainInterruption() =
        runTest {
            for ((stop, verdict) in listOf(
                12 to Tcp16RepeatVerdict.REPRODUCED,
                13 to Tcp16RepeatVerdict.INCONCLUSIVE,
            )) {
                MockWebServer().use { server ->
                    server.startTrain(6, stop)
                    val result =
                        Tcp16FatHeaderProbe(
                            confirmationRunner = healthyControl(),
                        ).run(listOf(target(server))).single()
                    assertEquals(Tcp16TransferOutcome.STALLED, result.confirmation?.retry?.outcome)
                    assertEquals(stop, server.requestCount)
                    assertEquals(verdict, result.confirmation?.verdict)
                    assertEquals(Tcp16Stage.READ_RESPONSE, result.confirmation?.retry?.stage)
                }
            }
        }

    @Test
    fun standaloneCandidateChecksAndEarlyFailuresDoNotTriggerRepeat() =
        runTest {
            MockWebServer().use { server ->
                server.startTrain(6, 7)
                val probe = Tcp16FatHeaderProbe(confirmationRunner = healthyControl())
                val candidate = probe.runTarget(target(server))
                assertEquals(Tcp16Verdict.PADDED_TRAIN_INTERRUPTED, candidate.verdict)
                assertNull(candidate.confirmation)
                val early = probe.run(listOf(target(server))).single()
                assertEquals(7, server.requestCount)
                assertEquals(Tcp16TransferOutcome.FAILED, early.transfer?.outcome)
                assertEquals(0L, early.transfer?.rxBytes)
                assertNull(early.confirmation)
            }
        }

    private fun healthyControl() =
        Tcp16ConfirmationRunner({ { true } }) {
            Tcp16TransferAttempt(
                Tcp16TransferDirection.DOWNLOAD,
                Tcp16Stage.READ_RESPONSE,
                Tcp16TransferOutcome.COMPLETE,
                rxBytes = Tcp16ConfirmationRunner.ControlBodyBytes,
                peerIp = "192.0.2.1",
            )
        }

    private fun MockWebServer.startTrain(vararg stops: Int) {
        val count = AtomicInteger()
        dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (count.incrementAndGet() in stops) {
                        MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                    } else {
                        MockResponse
                            .Builder()
                            .status("HTTP/1.1 200 OK")
                            .clearHeaders()
                            .addHeader("Content-Length", "0")
                            .headersDelay(10, TimeUnit.MILLISECONDS)
                            .build()
                    }
            }
        start(InetAddress.getByName("127.0.0.1"), 0)
    }

    private fun target(server: MockWebServer) =
        Tcp16Target("mock", "AS1", "loopback", "127.0.0.1", server.port, "name.test", Tcp16Transport.HTTP)

    private fun RecordedRequest.headerSize(): Long =
        buildString {
            append("HEAD / HTTP/1.1\r\n")
            for ((name, value) in headers) append("$name: $value\r\n")
            append("\r\n")
        }.toByteArray().size.toLong()

    private companion object {
        const val ResponseBlock = "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n"
    }
}
