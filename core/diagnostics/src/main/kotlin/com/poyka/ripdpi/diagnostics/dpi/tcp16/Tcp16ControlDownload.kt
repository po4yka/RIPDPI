package com.poyka.ripdpi.diagnostics.dpi.tcp16

import com.poyka.ripdpi.diagnostics.dpi.http.HttpFullResponse
import com.poyka.ripdpi.diagnostics.dpi.http.readTransferResponse
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ProtocolException
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal class Tcp16ControlDownload(
    private val baseClient: OkHttpClient,
    url: HttpUrl = defaultControlUrl,
) {
    private val client =
        baseClient
            .newBuilder()
            .proxy(Proxy.NO_PROXY)
            .cache(null)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .callTimeout(5, TimeUnit.SECONDS)
            .build()

    private val request =
        Request
            .Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .build()

    init {
        require(url.isHttps)
    }

    suspend fun measure(): Tcp16TransferAttempt {
        val observation = ControlObservation()
        if (!baseClient.hasDirectRoute(request.url)) return observation.result(null, Tcp16TransferOutcome.FAILED)
        val call =
            client
                .newBuilder()
                .eventListener(observation)
                .addNetworkInterceptor { chain ->
                    if (observation.sent) throw ProtocolException("Unexpected control follow-up")
                    chain.proceed(chain.request())
                }.build()
                .newCall(request)
        var received: Long? = null
        var outcome = Tcp16TransferOutcome.FAILED
        val expected = Tcp16ConfirmationRunner.ControlBodyBytes
        try {
            call.readTransferResponse { response ->
                val declared = response.body.contentLength()
                val acceptedLength = declared == -1L || declared == expected
                val identity = response.headers("Content-Encoding").all { it.equals("identity", ignoreCase = true) }
                if (response.code == HttpFullResponse && acceptedLength && identity) {
                    val stream = response.body.byteStream()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var count = 0L
                    received = count
                    while (count <= expected) {
                        val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), expected + 1 - count).toInt())
                        if (read < 0) {
                            if (count == expected) outcome = Tcp16TransferOutcome.COMPLETE
                            break
                        }
                        count += read
                        received = count
                    }
                }
            }
        } catch (_: IOException) {
            outcome = Tcp16TransferOutcome.FAILED
        }
        return observation.result(received, outcome)
    }
}

private class ControlObservation : EventListener() {
    private var peer: String? = null
    private var stage = Tcp16Stage.CONNECT
    private var writeStart: Long? = null
    private var writeEnd: Long? = null

    val sent get() = writeEnd != null

    override fun secureConnectStart(call: Call) {
        stage = Tcp16Stage.TLS_HANDSHAKE
    }

    override fun connectionAcquired(
        call: Call,
        connection: Connection,
    ) {
        peer = connection.socket().inetAddress.hostAddress
    }

    override fun requestHeadersStart(call: Call) {
        stage = Tcp16Stage.WRITE_REQUEST
        writeStart = System.nanoTime()
    }

    override fun requestHeadersEnd(
        call: Call,
        request: Request,
    ) {
        stage = Tcp16Stage.READ_RESPONSE
        writeEnd = System.nanoTime()
    }

    fun result(
        received: Long?,
        outcome: Tcp16TransferOutcome,
    ): Tcp16TransferAttempt {
        val end = System.nanoTime()
        return Tcp16TransferAttempt(
            direction = Tcp16TransferDirection.DOWNLOAD,
            stage = stage,
            outcome = outcome,
            txBytes = writeEnd?.let { 0L },
            rxBytes = received,
            txElapsedMs = writeStart?.let { TimeUnit.NANOSECONDS.toMillis((writeEnd ?: end) - it) },
            rxElapsedMs = writeEnd?.let { TimeUnit.NANOSECONDS.toMillis(end - it) },
            peerIp = peer,
        )
    }
}

private val defaultControlUrl =
    "https://${Tcp16ConfirmationRunner.ControlHost}/__down?bytes=${Tcp16ConfirmationRunner.ControlBodyBytes}"
        .toHttpUrl()
