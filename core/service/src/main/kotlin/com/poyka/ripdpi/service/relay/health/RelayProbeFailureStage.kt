package com.poyka.ripdpi.service.relay.health

import com.poyka.ripdpi.core.runtime.LocalSocksConnectRejectedException
import com.poyka.ripdpi.data.diagnostics.FieldFailureStage
import com.poyka.ripdpi.data.diagnostics.FieldStall
import com.poyka.ripdpi.data.diagnostics.FieldStallBytesBucket
import com.poyka.ripdpi.data.diagnostics.FieldStallDirection
import com.poyka.ripdpi.data.diagnostics.FieldStallEndMode
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private const val SocksReplyNetworkUnreachable = 3
private const val SocksReplyHostUnreachable = 4
private const val SocksReplyConnectionRefused = 5
private const val SocksReplyTtlExpired = 6
private const val MaxCauseDepth = 10

/**
 * The `client-field-report` stage of an HTTP probe that failed through a candidate relay listener, from the
 * exception types and the RFC 1928 CONNECT reply only; message text is never read. An unmapped failure is
 * [FieldFailureStage.Unknown].
 */
internal fun relayProbeFailureStage(error: IOException): FieldFailureStage {
    val chain = generateSequence<Throwable>(error) { it.cause }.take(MaxCauseDepth).toList()
    val socksReply = chain.firstNotNullOfOrNull { (it as? LocalSocksConnectRejectedException)?.reply }
    return when {
        socksReply != null -> socksReplyStage(socksReply)
        chain.any { it is UnknownHostException } -> FieldFailureStage.Dns
        chain.any { it is SSLException } -> FieldFailureStage.TlsHandshake
        chain.any { it is SocketTimeoutException } -> FieldFailureStage.IdleTimeout
        chain.any { it is ConnectException || it is NoRouteToHostException } -> FieldFailureStage.TcpConnect
        else -> FieldFailureStage.Unknown
    }
}

internal fun relayBodyStall(
    error: IOException?,
    receivedBytes: Long,
    expectedBytes: Int,
): FieldStall? {
    val chain = generateSequence<Throwable>(error) { it.cause }.take(MaxCauseDepth).toList()
    val endMode =
        when {
            receivedBytes <= 0 || receivedBytes >= expectedBytes -> null
            error == null -> FieldStallEndMode.Fin
            chain.any { it is InterruptedIOException } -> FieldStallEndMode.Silence
            chain.any { it is ProtocolException || it is EOFException } -> FieldStallEndMode.Fin
            else -> null
        }
    return endMode?.let { FieldStall(FieldStallDirection.Download, it, FieldStallBytesBucket.fromBytes(receivedBytes)) }
}

private fun socksReplyStage(reply: Int): FieldFailureStage =
    when (reply) {
        SocksReplyNetworkUnreachable, SocksReplyHostUnreachable, SocksReplyConnectionRefused -> {
            FieldFailureStage.TcpConnect
        }

        SocksReplyTtlExpired -> {
            FieldFailureStage.IdleTimeout
        }

        else -> {
            FieldFailureStage.Unknown
        }
    }
