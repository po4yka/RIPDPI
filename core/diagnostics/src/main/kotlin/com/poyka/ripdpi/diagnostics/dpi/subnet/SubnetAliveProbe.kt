package com.poyka.ripdpi.diagnostics.dpi.subnet

import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

fun interface SubnetAliveProbe {
    suspend fun probe(
        ip: String,
        timeoutMs: Long,
    ): SubnetAliveProbeResult
}

enum class SubnetAliveProbeResult {
    HttpsSuccess,
    HttpsOtherResponse,
    TlsFailure,
    TcpConnected,
    Unreachable,
    ;

    val receivedHttpsResponse: Boolean get() = this == HttpsSuccess || this == HttpsOtherResponse
}

class OkHttpSubnetAliveProbe(
    httpClient: OkHttpClient = OkHttpClient(),
) : SubnetAliveProbe {
    private val directClient =
        httpClient
            .newBuilder()
            .proxy(Proxy.NO_PROXY)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .cache(null)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()

    override suspend fun probe(
        ip: String,
        timeoutMs: Long,
    ): SubnetAliveProbeResult {
        val evidence = SubnetConnectionListener()
        val client =
            directClient
                .newBuilder()
                .eventListener(evidence)
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        val request =
            Request
                .Builder()
                .url("https://$ip/")
                .head()
                .build()
        return try {
            client.newCall(request).executeAsync().use { response ->
                if (response.isSuccessful) {
                    SubnetAliveProbeResult.HttpsSuccess
                } else {
                    SubnetAliveProbeResult.HttpsOtherResponse
                }
            }
        } catch (error: IOException) {
            evidence.failure(error)
        }
    }
}

private class SubnetConnectionListener : EventListener() {
    @Volatile
    private var reached = SubnetAliveProbeResult.Unreachable

    override fun secureConnectStart(call: Call) {
        reached = SubnetAliveProbeResult.TlsFailure
    }

    override fun secureConnectEnd(
        call: Call,
        handshake: Handshake?,
    ) {
        reached = SubnetAliveProbeResult.TcpConnected
    }

    override fun connectionAcquired(
        call: Call,
        connection: Connection,
    ) {
        reached = SubnetAliveProbeResult.TcpConnected
    }

    fun failure(error: IOException): SubnetAliveProbeResult =
        if (reached == SubnetAliveProbeResult.TcpConnected && error is SSLException) {
            SubnetAliveProbeResult.TlsFailure
        } else {
            reached
        }
}
