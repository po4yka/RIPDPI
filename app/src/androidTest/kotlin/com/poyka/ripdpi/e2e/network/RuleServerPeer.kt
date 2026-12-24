package com.poyka.ripdpi.e2e.network

import com.poyka.ripdpi.integration.FixtureAead
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

private const val PeerTimeoutMillis = 10_000
private const val SaltBytes = 32

internal class RuleServerPeer(
    private val reply: String,
    requestedPort: Int = 0,
) : Closeable {
    private val server = ServerSocket(requestedPort, 8, InetAddress.getByName("127.0.0.1"))
    val port: Int = server.localPort
    val requests = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                try {
                    server.accept().use(::serve)
                } catch (_: IOException) {
                    continue
                }
            }
        }
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = PeerTimeoutMillis
        val input = DataInputStream(socket.getInputStream())
        val decoder = FixtureAead(ByteArray(SaltBytes).also(input::readFully))
        val request = ByteArrayOutputStream()
        while (!request.toString("ISO-8859-1").endsWith("\r\n\r\n")) {
            request.write(decoder.readFrame(input))
        }
        requests += request.toString("ISO-8859-1")
        val salt = ByteArray(SaltBytes).also(SecureRandom()::nextBytes)
        socket.getOutputStream().write(salt + FixtureAead(salt).writeFrame(reply.toByteArray()))
        socket.getOutputStream().flush()
    }

    override fun close() = server.close()
}
