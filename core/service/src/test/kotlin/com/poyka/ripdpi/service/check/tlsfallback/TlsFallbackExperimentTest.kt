package com.poyka.ripdpi.service.check.tlsfallback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

class TlsFallbackExperimentTest {
    @Test
    fun fastEndpointUsesOneConnectionInEachRound() =
        runBlocking {
            Endpoint(Behavior.Handshake, Behavior.Handshake).use { endpoint ->
                val report = endpoint.measure()
                for (round in listOf(report.baseline, report.delayed)) {
                    assertEquals(0, round.winner)
                    assertNotNull(round.elapsedToSuccessMs)
                    val attempt = round.attempts.single()
                    assertEquals(TlsAttemptOutcome.Success, attempt.outcome)
                    assertTrue(attempt.sentBytes > 0 && attempt.receivedBytes > 0)
                }
                assertEquals(2, endpoint.connections.get())
            }
        }

    @Test
    fun delayedBackupWinsAndPrimaryTrafficIsCountedBeforeClosure() =
        runBlocking {
            Endpoint(Behavior.SleepThenHandshake, Behavior.Silent, Behavior.Handshake).use { endpoint ->
                val report = endpoint.measure()
                assertEquals(0, report.baseline.winner)
                assertEquals(1, report.delayed.winner)
                assertTrue(report.baseline.elapsedToSuccessMs!! > report.delayed.elapsedToSuccessMs!!)
                assertTrue(report.delayed.elapsedToSuccessMs >= BackupDelayMs)
                assertEquals(listOf(TlsAttemptOutcome.Cancelled, TlsAttemptOutcome.Success), report.delayed.outcomes)
                assertTrue(endpoint.silentClosed.await(1, TimeUnit.SECONDS))
                assertEquals(
                    endpoint.helloBytes.single().toLong(),
                    report.delayed.attempts
                        .first()
                        .sentBytes,
                )
                assertEquals(
                    0L,
                    report.delayed.attempts
                        .first()
                        .receivedBytes,
                )
                assertEquals(3, endpoint.connections.get())
            }
        }

    @Test
    fun primaryCanStillWinAfterTheBackupGetsAnAlert() =
        runBlocking {
            Endpoint(Behavior.Handshake, Behavior.SleepThenHandshake, Behavior.Alert).use { endpoint ->
                val report = endpoint.measure()
                assertEquals(0, report.delayed.winner)
                assertEquals(listOf(TlsAttemptOutcome.Success, TlsAttemptOutcome.PeerAlert), report.delayed.outcomes)
                assertEquals(
                    FatalAlert.size.toLong(),
                    report.delayed.attempts
                        .last()
                        .receivedBytes,
                )
            }
        }

    @Test
    fun silentEndpointReachesBothDeadlinesAndClosesEverySocket() =
        runBlocking {
            Endpoint(Behavior.Silent, Behavior.Silent, Behavior.Silent).use { endpoint ->
                val report = endpoint.measure(timeoutMs = 550)
                assertNull(report.baseline.elapsedToSuccessMs)
                assertNull(report.delayed.elapsedToSuccessMs)
                assertNull(report.delayed.winner)
                assertEquals(listOf(TlsAttemptOutcome.Timeout), report.baseline.outcomes)
                assertEquals(List(2) { TlsAttemptOutcome.Timeout }, report.delayed.outcomes)
                assertTrue(endpoint.silentClosed.await(1, TimeUnit.SECONDS))
                assertEquals(3, endpoint.connections.get())
            }
        }

    @Test
    fun fatalAlertCountsOnlyPeerBytesAndSuppressesTheBackup() =
        runBlocking {
            Endpoint(Behavior.Alert, Behavior.Alert).use { endpoint ->
                val report = endpoint.measure()
                for ((index, round) in listOf(report.baseline, report.delayed).withIndex()) {
                    assertNull(round.elapsedToSuccessMs)
                    assertNull(round.winner)
                    val attempt = round.attempts.single()
                    assertEquals(TlsAttemptOutcome.PeerAlert, attempt.outcome)
                    assertEquals(endpoint.helloBytes[index].toLong(), attempt.sentBytes)
                    assertEquals(FatalAlert.size.toLong(), attempt.receivedBytes)
                }
            }
        }

    @Test
    fun trustedCertificateForAnotherNameFailsBothRounds() =
        runBlocking {
            Endpoint(Behavior.Handshake, Behavior.Handshake).use { endpoint ->
                val report = endpoint.measure(name = "wrong.example.test")
                assertEquals(listOf(TlsAttemptOutcome.CertificateError), report.baseline.outcomes)
                assertEquals(listOf(TlsAttemptOutcome.CertificateError), report.delayed.outcomes)
            }
        }

    @Test
    fun backupPreparationErrorAbortsTheExperimentAndClosesBothChannels() {
        Endpoint(Behavior.Handshake, Behavior.Silent).use { endpoint ->
            val sockets = mutableListOf<Socket>()
            val changed = IOException("network changed")
            val error =
                assertThrows(IOException::class.java) {
                    runBlocking {
                        endpoint.measure { socket ->
                            sockets += socket
                            if (sockets.size == 3) throw changed
                        }
                    }
                }
            assertSame(changed, generateSequence<Throwable>(error) { it.cause }.last())
            assertEquals(2, endpoint.connections.get())
            assertTrue(endpoint.silentClosed.await(1, TimeUnit.SECONDS))
            assertTrue(sockets.all(Socket::isClosed))
        }
    }

    @Test
    fun callerCancellationClosesThePendingConnection() =
        runBlocking {
            Endpoint(Behavior.Silent).use { endpoint ->
                val probe = launch(Dispatchers.Default) { endpoint.measure() }
                assertTrue(endpoint.helloRead.await(2, TimeUnit.SECONDS))
                probe.cancelAndJoin()
                assertTrue(endpoint.silentClosed.await(1, TimeUnit.SECONDS))
                assertEquals(1, endpoint.connections.get())
            }
        }

    private val TlsRoundResult.outcomes get() = attempts.map(TlsAttemptResult::outcome)

    private enum class Behavior { Handshake, SleepThenHandshake, Silent, Alert }

    private class Endpoint(
        vararg behavior: Behavior,
    ) : AutoCloseable {
        private val listener = ServerSocket(0, 8, Loopback)
        val connections = AtomicInteger()
        val helloBytes = CopyOnWriteArrayList<Int>()
        val helloRead = CountDownLatch(1)
        val silentClosed = CountDownLatch(behavior.count { it == Behavior.Silent })
        private val clients = CopyOnWriteArrayList<Socket>()
        private val acceptor =
            thread(isDaemon = true) {
                try {
                    while (!listener.isClosed) {
                        val socket = listener.accept()
                        clients += socket
                        val next = behavior.getOrNull(connections.getAndIncrement())
                        thread(isDaemon = true) { serve(socket, next) }
                    }
                } catch (_: IOException) {
                    check(listener.isClosed)
                }
            }

        suspend fun measure(
            name: String = Name,
            timeoutMs: Long = 3_000L,
            prepareSocket: (Socket) -> Unit = { check(!it.isConnected) },
        ): TlsFallbackReport =
            TlsFallbackExperiment(Trust::sslContext, BackupDelayMs, timeoutMs)
                .measure(Loopback, listener.localPort, name, prepareSocket)

        override fun close() {
            listener.close()
            acceptor.join()
            clients.forEach(Socket::close)
        }

        private fun serve(
            socket: Socket,
            next: Behavior?,
        ) {
            socket.use {
                when (next) {
                    Behavior.Handshake, Behavior.SleepThenHandshake -> handshake(socket, next)
                    Behavior.Silent, Behavior.Alert -> receiveHello(socket, next)
                    null -> Unit
                }
            }
        }

        private fun handshake(
            socket: Socket,
            next: Behavior,
        ) {
            if (next == Behavior.SleepThenHandshake) Thread.sleep(900)
            val tls = ServerTls.sslSocketFactory().createSocket(socket, Name, listener.localPort, false)
            (tls as SSLSocket).use { peer ->
                peer.useClientMode = false
                runCatching { peer.startHandshake() }
            }
        }

        private fun receiveHello(
            socket: Socket,
            next: Behavior,
        ) {
            val input = DataInputStream(socket.getInputStream())
            val header = ByteArray(5).also(input::readFully)
            val length = ((header[3].toInt() and 255) shl 8) or (header[4].toInt() and 255)
            input.readFully(ByteArray(length))
            helloBytes += header.size + length
            helloRead.countDown()
            if (next == Behavior.Alert) socket.getOutputStream().write(FatalAlert)
            if (next == Behavior.Silent && input.read() == -1) silentClosed.countDown()
        }
    }

    private companion object {
        const val Name = "fallback.example.test"
        const val BackupDelayMs = 250L
        val Loopback: InetAddress = InetAddress.getLoopbackAddress()
        val FatalAlert = byteArrayOf(21, 3, 3, 0, 2, 2, 112)
        val Certificate: HeldCertificate = HeldCertificate.Builder().addSubjectAlternativeName(Name).build()
        val Trust: HandshakeCertificates =
            HandshakeCertificates
                .Builder()
                .addTrustedCertificate(
                    Certificate.certificate,
                ).build()
        val ServerTls: HandshakeCertificates = HandshakeCertificates.Builder().heldCertificate(Certificate).build()
    }
}
