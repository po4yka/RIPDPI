package com.poyka.ripdpi.services.nodecheck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Bytes of the bulk body in each direction. The contract requires at least this many, so a cut after the first TLS record fails. */
internal const val NodeProbeBulkBytes = 65_536
private const val BulkPayloadPrefix = "vpn-deploy-payload-v1:"

/** The canonical body of the node's `/__throttle_probe` origin: SHA-256 counter blocks, cut to [size]. */
internal fun nodeProbePayload(size: Int): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    val out = ByteArrayOutputStream(size + 32)
    var counter = 0L
    while (out.size() < size) {
        digest.update(BulkPayloadPrefix.toByteArray(Charsets.US_ASCII))
        digest.update(
            java.nio.ByteBuffer
                .allocate(8)
                .putLong(counter++)
                .array(),
        )
        out.write(digest.digest())
    }
    return out.toByteArray().copyOf(size)
}

/**
 * Runs the three admission stages against one node listener on a single connection: TCP connect, TLS handshake,
 * then [NodeProbeBulkBytes] each way over HTTP on that TLS session. The listener is an operator-owned node whose
 * certificate cannot name an IP literal, so the handshake does not validate it; the body is public and carries
 * no secret.
 */
class NodeAddressProbe(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 10_000,
    private val icmpTimeoutMs: Int = 2_000,
    private val bulkDeadlineMs: Long = 20_000,
) {
    suspend fun run(
        address: String,
        port: Int,
    ): NodeProbeOutcome =
        withContext(Dispatchers.IO) {
            val icmp = icmpHint(address)
            val plain = Socket()
            try {
                plain.connect(InetSocketAddress(address, port), connectTimeoutMs)
            } catch (_: java.io.IOException) {
                plain.close()
                return@withContext failed(NodeProbeStatus.Fail, NodeProbeStatus.NotRun, NodeProbeStatus.NotRun, icmp)
            }
            plain.use {
                plain.soTimeout = readTimeoutMs
                val tls =
                    handshake(plain, address, port)
                        ?: return@withContext failed(
                            NodeProbeStatus.Pass,
                            NodeProbeStatus.Fail,
                            NodeProbeStatus.NotRun,
                            icmp,
                        )
                tls.use {
                    val expired = AtomicBoolean(false)
                    // A blocked write has no timeout of its own: closing the socket at the deadline ends it.
                    val watchdog =
                        launch {
                            delay(bulkDeadlineMs)
                            expired.set(true)
                            tls.close()
                        }
                    val transfer = bulk(tls, address, expired)
                    watchdog.cancel()
                    val status = if (transfer.exact) NodeProbeStatus.Pass else NodeProbeStatus.Fail
                    NodeProbeOutcome(NodeProbeStatus.Pass, NodeProbeStatus.Pass, status, icmp, transfer)
                }
            }
        }

    private fun failed(
        tcp: NodeProbeStatus,
        tls: NodeProbeStatus,
        bulk: NodeProbeStatus,
        icmp: NodeIcmpHint,
    ) = NodeProbeOutcome(tcp, tls, bulk, icmp, null)

    private fun icmpHint(address: String): NodeIcmpHint =
        runCatching { InetAddress.getByName(address).isReachable(icmpTimeoutMs) }
            .map { if (it) NodeIcmpHint.Reply else NodeIcmpHint.NoReply }
            .getOrDefault(NodeIcmpHint.NoReply)

    private fun handshake(
        plain: Socket,
        address: String,
        port: Int,
    ): SSLSocket? {
        val socket = trustAnyServer.socketFactory.createSocket(plain, address, port, true) as SSLSocket
        return try {
            socket.startHandshake()
            socket
        } catch (_: java.io.IOException) {
            socket.close()
            null
        }
    }

    private fun bulk(
        socket: SSLSocket,
        address: String,
        expired: AtomicBoolean,
    ): BulkTransfer {
        val body = nodeProbePayload(NodeProbeBulkBytes)
        val host = if (':' in address) "[$address]" else address
        val head =
            "POST /__throttle_probe?bytes=$NodeProbeBulkBytes HTTP/1.1\r\nHost: $host\r\n" +
                "Content-Type: application/octet-stream\r\nContent-Length: $NodeProbeBulkBytes\r\nConnection: close\r\n\r\n"
        var sent = 0
        var received = 0
        return try {
            val out = socket.outputStream
            out.write(head.toByteArray(Charsets.US_ASCII))
            out.write(body)
            out.flush()
            sent = body.size
            val input = socket.inputStream
            val status = readLine(input)
            var length = -1
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    length =
                        line.substringAfter(':').trim().toIntOrNull() ?: -1
                }
            }
            val echoed = ByteArray(NodeProbeBulkBytes)
            val matches = status.startsWith("HTTP/1.1 200") && length == NodeProbeBulkBytes
            while (received < echoed.size) {
                val n = input.read(echoed, received, echoed.size - received)
                if (n < 0) throw EOFException()
                received += n
            }
            BulkTransfer(sent, received, BulkEnd.Complete, exact = matches && echoed.contentEquals(body))
        } catch (_: SocketTimeoutException) {
            BulkTransfer(sent, received, BulkEnd.Silence)
        } catch (_: EOFException) {
            BulkTransfer(sent, received, BulkEnd.Fin)
        } catch (_: java.io.IOException) {
            BulkTransfer(sent, received, if (expired.get()) BulkEnd.Silence else BulkEnd.Rst)
        }
    }

    private fun readLine(input: InputStream): String {
        val line = StringBuilder()
        while (line.length < MaxHeaderLine) {
            val byte = input.read()
            if (byte < 0) throw EOFException()
            if (byte == '\n'.code) return line.toString().trimEnd('\r')
            line.append(byte.toChar())
        }
        throw EOFException()
    }

    private companion object {
        const val MaxHeaderLine = 8_192

        val trustAnyServer: SSLContext =
            SSLContext.getInstance("TLS").apply {
                init(
                    null,
                    arrayOf(
                        object : X509TrustManager {
                            override fun checkClientTrusted(
                                chain: Array<out X509Certificate>?,
                                authType: String?,
                            ) = Unit

                            override fun checkServerTrusted(
                                chain: Array<out X509Certificate>?,
                                authType: String?,
                            ) = Unit

                            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                        },
                    ),
                    SecureRandom(),
                )
            }
    }
}
