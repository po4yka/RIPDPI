package com.poyka.ripdpi.service.check.nodecheck

import kotlinx.coroutines.runBlocking
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

class NodeAddressProbeTest {
    private enum class Mode { Echo, WrongEcho, ShortEcho, Silence, DropAfterRequest, DropBeforeTls }

    private val certificate =
        HeldCertificate
            .Builder()
            .commonName("node.example.test")
            .addSubjectAlternativeName("node.example.test")
            .build()
    private val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    private val trusting = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()

    @Volatile private var requestedServerName: String? = null
    private val servers = mutableListOf<ServerSocket>()

    @Volatile private var requestHead = ""

    @Volatile private var requestBody = ByteArray(0)

    @After
    fun close() = servers.forEach { it.close() }

    private fun node(mode: Mode): Int {
        val server =
            (
                tls.sslContext().serverSocketFactory.createServerSocket(
                    0,
                    1,
                    InetAddress.getByName("127.0.0.1"),
                ) as SSLServerSocket
            ).also(servers::add)
        thread(isDaemon = true) {
            runCatching {
                if (mode == Mode.DropBeforeTls) {
                    ServerSocket(0).close()
                    server.accept().let { (it as Socket).close() }
                    return@thread
                }
                val accepted = server.accept() as SSLSocket
                accepted.startHandshake()
                requestedServerName =
                    (accepted.session as? javax.net.ssl.ExtendedSSLSession)
                        ?.requestedServerNames
                        ?.filterIsInstance<javax.net.ssl.SNIHostName>()
                        ?.firstOrNull()
                        ?.asciiName
                serve(accepted, mode)
            }
        }
        return server.localPort
    }

    private fun serve(
        socket: SSLSocket,
        mode: Mode,
    ) {
        socket.use {
            val input = DataInputStream(socket.inputStream)
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
            requestHead = head.toString()
            val length = Regex("Content-Length: (\\d+)").find(requestHead)!!.groupValues[1].toInt()
            requestBody = ByteArray(length).also(input::readFully)
            val payload = nodeProbePayload(NodeProbeBulkBytes)
            val reply =
                when (mode) {
                    Mode.Echo -> payload
                    Mode.WrongEcho -> payload.copyOf().also { it[40_000] = (it[40_000] + 1).toByte() }
                    Mode.ShortEcho -> payload.copyOf(16_384)
                    else -> null
                }
            when {
                mode == Mode.Silence -> {
                    Thread.sleep(2_000)
                }

                reply != null -> {
                    socket.outputStream.write(
                        "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray(),
                    )
                    socket.outputStream.write(reply)
                    socket.outputStream.flush()
                }
            }
        }
    }

    private fun probe(
        port: Int,
        serverName: String = "node.example.test",
        trust: HandshakeCertificates = trusting,
    ) = runBlocking {
        NodeAddressProbe(
            connectTimeoutMs = 1_000,
            readTimeoutMs = 500,
            icmpTimeoutMs = 100,
            tlsContext = trust.sslContext(),
        ).run("127.0.0.1", port, serverName)
    }

    @Test
    fun `an exact echo on the same tls connection passes every stage`() {
        val outcome = probe(node(Mode.Echo))

        assertEquals(
            listOf(NodeProbeStatus.Pass, NodeProbeStatus.Pass, NodeProbeStatus.Pass),
            listOf(outcome.tcp, outcome.tls, outcome.bulk),
        )
        assertEquals(BulkTransfer(65_536, 65_536, BulkEnd.Complete, exact = true), outcome.transfer)
        assertEquals(true, requestHead.startsWith("POST /__throttle_probe?bytes=65536 HTTP/1.1\r\n"))
        assertEquals(true, "Host: node.example.test\r\n" in requestHead)
        assertEquals("node.example.test", requestedServerName)
        assertEquals(true, "Content-Length: 65536\r\n" in requestHead)
        assertArrayEquals(nodeProbePayload(NodeProbeBulkBytes), requestBody)
    }

    @Test
    fun `the canonical payload equals the deploy payload function output`() {
        assertEquals(
            "1bb4fa938857bfbac078268561283ae8ea1e6ee189b018356764fd9390991bfcc5135d0ffdc96a2c",
            nodeProbePayload(40).joinToString("") { "%02x".format(it) },
        )
        assertEquals(
            "ed487b9ebb4e4ee04d86b44bc4eff46f6689bae9b8c7d8c598c57b8110a7e993",
            MessageDigest.getInstance("SHA-256").digest(nodeProbePayload(NodeProbeBulkBytes)).joinToString("") {
                "%02x".format(it)
            },
        )
    }

    @Test
    fun `a changed echo byte fails bulk after a complete transfer`() {
        val outcome = probe(node(Mode.WrongEcho))

        assertEquals(NodeProbeStatus.Fail, outcome.bulk)
        assertEquals(BulkTransfer(65_536, 65_536, BulkEnd.Complete, exact = false), outcome.transfer)
    }

    @Test
    fun `a cut after the first records fails bulk with a fin`() {
        val outcome = probe(node(Mode.ShortEcho))

        assertEquals(NodeProbeStatus.Fail, outcome.bulk)
        assertEquals(BulkEnd.Fin, outcome.transfer?.end)
        assertEquals(16_384, outcome.transfer?.receivedBytes)
    }

    @Test
    fun `a node that never answers the upload fails bulk by silence`() {
        val outcome = probe(node(Mode.Silence))

        assertEquals(NodeProbeStatus.Fail, outcome.bulk)
        assertEquals(BulkEnd.Silence, outcome.transfer?.end)
        assertEquals(65_536, outcome.transfer?.sentBytes)
    }

    @Test
    fun `a node that closes after the request fails bulk`() {
        val outcome = probe(node(Mode.DropAfterRequest))

        assertEquals(NodeProbeStatus.Fail, outcome.bulk)
        assertNotNull(outcome.transfer)
    }

    @Test
    fun `a listener that never completes tls fails tls and does not run bulk`() {
        val outcome = probe(node(Mode.DropBeforeTls))

        assertEquals(
            listOf(NodeProbeStatus.Pass, NodeProbeStatus.Fail, NodeProbeStatus.NotRun),
            listOf(outcome.tcp, outcome.tls, outcome.bulk),
        )
    }

    @Test
    fun `a certificate for another name fails tls and does not run bulk`() {
        val outcome = probe(node(Mode.Echo), serverName = "other.example.test")

        assertEquals(
            listOf(NodeProbeStatus.Pass, NodeProbeStatus.Fail, NodeProbeStatus.NotRun),
            listOf(outcome.tcp, outcome.tls, outcome.bulk),
        )
    }

    @Test
    fun `an untrusted certificate fails tls and does not run bulk`() {
        val platformTrust = HandshakeCertificates.Builder().addPlatformTrustedCertificates().build()

        val outcome = probe(node(Mode.Echo), trust = platformTrust)

        assertEquals(
            listOf(NodeProbeStatus.Pass, NodeProbeStatus.Fail, NodeProbeStatus.NotRun),
            listOf(outcome.tcp, outcome.tls, outcome.bulk),
        )
    }

    @Test
    fun `a closed port fails tcp and runs neither tls nor bulk`() {
        val port = ServerSocket(0).use { it.localPort }

        val outcome = probe(port)

        assertEquals(
            listOf(NodeProbeStatus.Fail, NodeProbeStatus.NotRun, NodeProbeStatus.NotRun),
            listOf(outcome.tcp, outcome.tls, outcome.bulk),
        )
    }
}
