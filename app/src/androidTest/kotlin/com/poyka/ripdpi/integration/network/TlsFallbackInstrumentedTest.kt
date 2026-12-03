package com.poyka.ripdpi.integration.network

import com.poyka.ripdpi.service.check.tlsfallback.TlsAttemptOutcome
import com.poyka.ripdpi.service.check.tlsfallback.TlsFallbackRunner
import com.poyka.ripdpi.service.check.tlsfallback.measureLoopbackTls
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import javax.inject.Inject
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

@HiltAndroidTest
class TlsFallbackInstrumentedTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @Inject
    lateinit var runner: TlsFallbackRunner

    @Test
    fun verifiedAndroidHandshakeCanFinishBothRounds() =
        runBlocking {
            val name = "fallback.test"
            val certificate =
                HeldCertificate
                    .Builder()
                    .commonName(name)
                    .addSubjectAlternativeName(name)
                    .build()
            val client = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
            val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
            val loopback = InetAddress.getByName("127.0.0.1")
            val listener =
                serverTls.sslContext().serverSocketFactory.createServerSocket(
                    0,
                    3,
                    loopback,
                ) as SSLServerSocket
            listener.use { server ->
                server.soTimeout = 5_000
                val peer =
                    async(Dispatchers.IO) {
                        repeat(2) {
                            (server.accept() as SSLSocket).use { socket ->
                                socket.soTimeout = 3_000
                                socket.startHandshake()
                            }
                        }
                    }
                val report = measureLoopbackTls(server.localPort, name, client::sslContext)
                peer.await()
                for (round in listOf(report.baseline, report.delayed)) {
                    val winner = round.attempts[requireNotNull(round.winner)]
                    assertEquals(TlsAttemptOutcome.Success, winner.outcome)
                    org.junit.Assert.assertTrue(winner.sentBytes > 0 && winner.receivedBytes > 0)
                }
            }
        }

    @Test
    fun peerAlertsEndBothRoundsAndAccountForTlsRecords() =
        runBlocking {
            hilt.inject()
            val loopback = InetAddress.getByName("127.0.0.1")
            val alert = byteArrayOf(21, 3, 3, 0, 2, 2, 40)
            ServerSocket(0, 3, loopback).use { server ->
                server.soTimeout = 5_000
                val peer =
                    async(Dispatchers.IO) {
                        List(2) {
                            server.accept().use { socket ->
                                socket.soTimeout = 3_000
                                val stream = DataInputStream(socket.getInputStream())
                                assertEquals(22, stream.readUnsignedByte())
                                stream.readUnsignedShort()
                                val length = stream.readUnsignedShort()
                                stream.readFully(ByteArray(length))
                                socket.getOutputStream().write(alert)
                                length + 5L
                            }
                        }
                    }
                val report = runner.measure("127.0.0.1", server.localPort, "fallback.test")
                val sizes = peer.await()
                for ((index, round) in listOf(report.baseline, report.delayed).withIndex()) {
                    assertNull(round.elapsedToSuccessMs)
                    val attempt = round.attempts.single()
                    assertEquals(TlsAttemptOutcome.PeerAlert, attempt.outcome)
                    assertEquals(sizes[index], attempt.sentBytes)
                    assertEquals(alert.size.toLong(), attempt.receivedBytes)
                }
            }
        }
}
