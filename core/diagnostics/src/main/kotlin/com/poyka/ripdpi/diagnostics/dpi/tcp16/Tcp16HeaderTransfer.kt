package com.poyka.ripdpi.diagnostics.dpi.tcp16

import okhttp3.Headers
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okio.utf8Size
import java.util.concurrent.TimeUnit

internal class Tcp16HeaderTransfer {
    private var sent = 0L
    private var received = 0L
    private var sendNanos = 0L
    private var receiveNanos = 0L
    private var sendingSince: Long? = null
    private var readingSince: Long? = null
    private var attemptedSend = false
    private var attemptedRead = false

    fun startSending() {
        attemptedSend = true
        sendingSince = System.nanoTime()
    }

    fun sent(request: Request) {
        val now = System.nanoTime()
        sendingSince?.let { sendNanos += now - it }
        sendingSince = null
        val requestLine = "${request.method} ${request.url.encodedPath} HTTP/1.1\r\n"
        sent += requestLine.utf8Size() + request.headers.http1Bytes()
        attemptedRead = true
        readingSince = now
    }

    fun received(response: Response) {
        val statusLine =
            buildString {
                append(if (response.protocol == Protocol.HTTP_1_0) "HTTP/1.0 " else "HTTP/1.1 ")
                append(response.code)
                if (response.message.isNotEmpty()) append(' ').append(response.message)
                append("\r\n")
            }
        received += statusLine.utf8Size() + response.headers.http1Bytes()
        finish()
    }

    fun finish() {
        val now = System.nanoTime()
        sendingSince?.let { sendNanos += now - it }
        readingSince?.let { receiveNanos += now - it }
        sendingSince = null
        readingSince = null
    }

    fun observation(
        stage: Tcp16Stage,
        outcome: Tcp16TransferOutcome,
        peerIp: String?,
        http1: Boolean,
    ): Tcp16TransferAttempt =
        Tcp16TransferAttempt(
            direction = Tcp16TransferDirection.REQUEST_TRAIN,
            stage = stage,
            outcome = outcome,
            txBytes = sent.takeIf { http1 && attemptedSend },
            rxBytes = received.takeIf { http1 && attemptedRead },
            txElapsedMs = TimeUnit.NANOSECONDS.toMillis(sendNanos).takeIf { http1 && attemptedSend },
            rxElapsedMs = TimeUnit.NANOSECONDS.toMillis(receiveNanos).takeIf { http1 && attemptedRead },
            peerIp = peerIp,
            byteBasis = Tcp16ByteBasis.HTTP1_HEADERS,
        )
}

private fun Headers.http1Bytes(): Long =
    CrLfBytes + sumOf { (name, value) -> name.utf8Size() + SeparatorBytes + value.utf8Size() + CrLfBytes }

private const val CrLfBytes = 2
private const val SeparatorBytes = 2
