package com.poyka.ripdpi.service.check.tlsfallback

import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.security.cert.CertificateException
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult.HandshakeStatus
import javax.net.ssl.SSLEngineResult.Status
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

internal class TlsHandshakeAttempt(
    private val engine: SSLEngine,
    private val selector: Selector,
    private val peer: InetSocketAddress,
    private val prepareSocket: (Socket) -> Unit,
) : AutoCloseable {
    var outcome: TlsAttemptOutcome? = null
        private set

    var waitingForSocket = false
        private set

    var completedAt = 0L
        private set

    private val emptyPayload = ByteBuffer.allocate(0)
    private var sent = 0L
    private var received = 0L
    private val input = ByteBuffer.allocate(engine.session.packetBufferSize)
    private val output = ByteBuffer.allocate(engine.session.packetBufferSize).apply { flip() }
    private val application = ByteBuffer.allocate(engine.session.applicationBufferSize)

    private val channel = SocketChannel.open()
    private var started = false

    fun advance(deadline: Long): TlsAttemptOutcome? {
        if (outcome == null) {
            if (!started) prepareSocket(channel.socket())
            try {
                if (!started) connect()
                waitingForSocket = !channel.isConnected && !channel.finishConnect()
                if (!waitingForSocket && flush(channel)) advanceEngine(channel, deadline)
            } catch (failure: IOException) {
                outcome = failure.asOutcome()
            }
            if (outcome != null) close()
        }
        return outcome
    }

    fun result(unfinished: TlsAttemptOutcome) = TlsAttemptResult(outcome ?: unfinished, sent, received)

    override fun close() {
        channel.close()
    }

    private fun connect() {
        started = true
        channel.configureBlocking(false)
        channel.register(selector, SelectionKey.OP_CONNECT)
        channel.connect(peer)
        engine.beginHandshake()
    }

    private fun advanceEngine(
        socket: SocketChannel,
        deadline: Long,
    ) {
        when (engine.handshakeStatus) {
            HandshakeStatus.NEED_WRAP -> wrap()
            HandshakeStatus.NEED_TASK -> engine.delegatedTask?.run() ?: throw SSLException("Missing TLS task")
            HandshakeStatus.FINISHED, HandshakeStatus.NOT_HANDSHAKING -> complete(deadline)
            else -> unwrap(socket)
        }
    }

    private fun flush(socket: SocketChannel): Boolean {
        while (output.hasRemaining()) {
            val count = socket.write(output)
            if (count == 0) {
                await(socket, SelectionKey.OP_WRITE)
                return false
            }
            sent += count
        }
        return true
    }

    private fun wrap() {
        output.clear()
        val status = engine.wrap(emptyPayload, output).status
        output.flip()
        if (status != Status.OK) throw SSLException("Cannot wrap TLS handshake: $status")
    }

    private fun unwrap(socket: SocketChannel) {
        input.flip()
        application.clear()
        val result = engine.unwrap(input, application)
        input.compact()
        when (result.status) {
            Status.OK -> {
                if (result.bytesConsumed() == 0 && result.handshakeStatus == HandshakeStatus.NEED_UNWRAP) read(socket)
            }

            Status.BUFFER_UNDERFLOW -> {
                read(socket)
            }

            else -> {
                throw SSLException("Cannot unwrap TLS handshake: ${result.status}")
            }
        }
    }

    private fun read(socket: SocketChannel) {
        if (!input.hasRemaining()) throw SSLException("TLS record exceeds packet buffer")
        val count = socket.read(input)
        if (count < 0) throw EOFException()
        received += count
        if (count == 0) await(socket, SelectionKey.OP_READ)
    }

    private fun await(
        socket: SocketChannel,
        interests: Int,
    ) {
        socket.keyFor(selector).interestOps(interests)
        waitingForSocket = true
    }

    private fun complete(deadline: Long) {
        completedAt = System.nanoTime()
        outcome = if (completedAt < deadline) TlsAttemptOutcome.Success else TlsAttemptOutcome.Timeout
    }
}

private const val MaxCauseDepth = 10

private fun IOException.asOutcome(): TlsAttemptOutcome {
    val causes = generateSequence<Throwable>(this) { it.cause }.take(MaxCauseDepth).toList()
    return when {
        causes.any {
            it is CertificateException || it is SSLPeerUnverifiedException
        } -> TlsAttemptOutcome.CertificateError

        causes.filterIsInstance<SSLException>().any { it.isPeerAlert() } -> TlsAttemptOutcome.PeerAlert

        else -> TlsAttemptOutcome.Failed
    }
}

private fun SSLException.isPeerAlert(): Boolean {
    val detail = message.orEmpty().lowercase()
    return "received fatal alert" in detail || ("ssl" in detail && "_alert_" in detail)
}
