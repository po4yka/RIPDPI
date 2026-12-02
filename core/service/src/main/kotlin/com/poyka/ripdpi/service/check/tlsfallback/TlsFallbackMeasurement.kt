package com.poyka.ripdpi.service.check.tlsfallback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.Selector
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine

enum class TlsAttemptOutcome { Success, Timeout, PeerAlert, CertificateError, Failed, Cancelled }

data class TlsAttemptResult(
    val outcome: TlsAttemptOutcome,
    val sentBytes: Long,
    val receivedBytes: Long,
)

data class TlsRoundResult(
    val elapsedToSuccessMs: Long?,
    val attempts: List<TlsAttemptResult>,
    val winner: Int?,
)

data class TlsFallbackReport(
    val baseline: TlsRoundResult,
    val delayed: TlsRoundResult,
)

const val TlsFallbackDelayMs = 250L
private const val RoundTimeoutMs = 3_000L

internal suspend fun measureTlsFallback(
    address: InetAddress,
    port: Int,
    serverName: String,
    prepareSocket: (Socket) -> Unit,
): TlsFallbackReport = TlsFallbackExperiment().measure(address, port, serverName, prepareSocket)

internal class TlsFallbackExperiment(
    private val newContext: () -> SSLContext = { SSLContext.getInstance("TLS").apply { init(null, null, null) } },
    private val backupDelayMs: Long = TlsFallbackDelayMs,
    private val timeoutMs: Long = RoundTimeoutMs,
) {
    suspend fun measure(
        address: InetAddress,
        port: Int,
        serverName: String,
        prepareSocket: (Socket) -> Unit,
    ): TlsFallbackReport =
        runInterruptible(Dispatchers.IO) {
            val peer = InetSocketAddress(address, port)

            fun engine(): SSLEngine =
                newContext().createSSLEngine(serverName, port).apply {
                    useClientMode = true
                    sslParameters =
                        sslParameters.apply {
                            endpointIdentificationAlgorithm = "HTTPS"
                            serverNames = listOf(SNIHostName(serverName))
                        }
                }
            val baseline = round(peer, listOf(engine()), prepareSocket)
            val delayed = round(peer, listOf(engine(), engine()), prepareSocket)
            TlsFallbackReport(baseline, delayed)
        }

    private fun round(
        peer: InetSocketAddress,
        engines: List<SSLEngine>,
        prepareSocket: (Socket) -> Unit,
    ): TlsRoundResult = TlsRound(peer, engines, prepareSocket).use { it.measure(backupDelayMs, timeoutMs) }
}

private class TlsRound(
    private val peer: InetSocketAddress,
    private val engines: List<SSLEngine>,
    private val prepareSocket: (Socket) -> Unit,
) : AutoCloseable {
    private val selector = Selector.open()
    private val attempts = mutableListOf<TlsHandshakeAttempt>()

    fun measure(
        delayMs: Long,
        timeoutMs: Long,
    ): TlsRoundResult {
        checkTlsInterruption()
        val start = System.nanoTime()
        val deadline = start + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        val backupAt = start + TimeUnit.MILLISECONDS.toNanos(delayMs)
        startAttempt(deadline)
        while (System.nanoTime() < deadline) {
            checkTlsInterruption()
            val successful = attempts.any { it.advance(deadline) == TlsAttemptOutcome.Success }
            if (successful || attempts.none { it.outcome == null }) break
            val now = System.nanoTime()
            val backupPending = attempts.size < engines.size
            if (backupPending && now >= backupAt && now < deadline) {
                startAttempt(deadline)
            } else if (attempts.all { it.outcome != null || it.waitingForSocket }) {
                awaitSocketOrTimer(selector, if (backupPending) minOf(backupAt, deadline) else deadline)
            }
        }
        val winner = attempts.indexOfFirst { it.outcome == TlsAttemptOutcome.Success }.takeIf { it >= 0 }
        val elapsed = winner?.let { TimeUnit.NANOSECONDS.toMillis(attempts[it].completedAt - start) }
        val unfinished = if (winner != null) TlsAttemptOutcome.Cancelled else TlsAttemptOutcome.Timeout
        return TlsRoundResult(elapsed, attempts.map { it.result(unfinished) }, winner)
    }

    private fun startAttempt(deadline: Long) {
        val attempt = TlsHandshakeAttempt(engines[attempts.size], selector, peer, prepareSocket)
        attempts += attempt
        attempt.advance(deadline)
    }

    override fun close() {
        try {
            attempts.forEach(TlsHandshakeAttempt::close)
        } finally {
            selector.close()
        }
    }
}

private fun awaitSocketOrTimer(
    selector: Selector,
    wakeAt: Long,
) {
    val left = wakeAt - System.nanoTime()
    if (left > 0) {
        selector.select(TimeUnit.NANOSECONDS.toMillis(left).coerceAtLeast(1))
        selector.selectedKeys().clear()
    }
}

internal fun checkTlsInterruption() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
}
