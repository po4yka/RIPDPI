package com.poyka.ripdpi.diagnostics.dpi.tcp16

import com.poyka.ripdpi.data.diagnostics.network.DiagnosticsTlsClientState
import com.poyka.ripdpi.diagnostics.dpi.reach.HttpSuccessStatusRange
import com.poyka.ripdpi.diagnostics.dpi.reach.RandomHostHeaderGenerator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import kotlin.math.roundToLong

class Tcp16FatHeaderProbe(
    private val paddingPool: RandomPaddingPool = RandomPaddingPool(),
    private val requestRunner: Tcp16RequestRunner = OkHttpTcp16RequestRunner(),
    tlsClientStateProvider: () -> DiagnosticsTlsClientState? = { null },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val concurrency: Int = DefaultConcurrency,
) : Tcp16Probe {
    private val tlsClientState = tlsClientStateProvider()

    fun withConcurrency(concurrency: Int): Tcp16FatHeaderProbe =
        Tcp16FatHeaderProbe(
            paddingPool = paddingPool,
            requestRunner = requestRunner,
            tlsClientStateProvider = { tlsClientState },
            dispatcher = dispatcher,
            concurrency = concurrency,
        )

    suspend fun run(
        targets: List<Tcp16Target>,
        responseTimeHints: Map<String, Long> = emptyMap(),
        randomHostname: Boolean = false,
    ): List<Tcp16ProbeResult> =
        coroutineScope {
            val semaphore = Semaphore(concurrency)
            targets
                .map { target ->
                    async {
                        semaphore.withPermit {
                            runTarget(target, responseTimeHints[target.id], randomHostname = randomHostname)
                        }
                    }
                }.awaitAll()
        }

    suspend fun runTarget(target: Tcp16Target): Tcp16ProbeResult = runTarget(target, responseTimeHintMs = null)

    override suspend fun runTarget(
        target: Tcp16Target,
        responseTimeHintMs: Long?,
    ): Tcp16ProbeResult = runTarget(target, responseTimeHintMs, randomHostname = false)

    suspend fun runTarget(
        target: Tcp16Target,
        responseTimeHintMs: Long?,
        randomHostname: Boolean = false,
    ): Tcp16ProbeResult =
        withContext(dispatcher) {
            val invalidReason = target.invalidReason()
            if (invalidReason != null) {
                return@withContext target.result(
                    alive = false,
                    end = Tcp16TrainEnd(Tcp16Verdict.INVALID_TARGET, invalidReason),
                )
            }
            if (target.transport == null || !requestRunner.supports(target)) {
                return@withContext target.result(
                    alive = false,
                    end = Tcp16TrainEnd(Tcp16Verdict.UNSUPPORTED, "TCP16 transport is unavailable for this endpoint"),
                )
            }
            val tracker = Tcp16ConnectionTracker()
            try {
                runRequestTrain(target, responseTimeHintMs, randomHostname, tracker)
            } finally {
                tracker.close()
            }
        }

    private suspend fun runRequestTrain(
        target: Tcp16Target,
        responseTimeHintMs: Long?,
        randomHostname: Boolean,
        tracker: Tcp16ConnectionTracker,
    ): Tcp16ProbeResult {
        val samples = mutableListOf<Long>()
        val requestedHosts = mutableListOf<String>()
        val requestedHost = if (randomHostname) RandomHostHeaderGenerator.next() else target.sni ?: target.ip
        val url = target.url(requestedHost)
        val authority = target.httpAuthority ?: url.toUri().rawAuthority
        val tlsServerName = url.host.takeIf { url.isHttps && it.isTcp16ServerName() }
        var completedPaddingBytes = 0
        var httpStatus: Int? = null
        var end = Tcp16TrainEnd(Tcp16Verdict.OK)
        var requestIndex = 0
        while (requestIndex < RequestCount && end.verdict == Tcp16Verdict.OK) {
            currentCoroutineContext().ensureActive()
            requestedHosts += requestedHost
            val padding = if (requestIndex == 0) null else paddingPool.slice(PaddingBytes).trim()
            val request =
                Tcp16FatHeaderRequest(
                    requestIndex = requestIndex,
                    padding = padding,
                    timeoutMs = timeoutFor(responseTimeHintMs ?: samples.averageMillis()),
                    url = url,
                    httpAuthority = authority,
                )
            tracker.beginRequest()
            val response =
                try {
                    requestRunner.execute(target, request, tracker)
                } catch (error: IOException) {
                    currentCoroutineContext().ensureActive()
                    end = tracker.failure(error, completedPaddingBytes, padding?.length ?: 0)
                    break
                }
            currentCoroutineContext().ensureActive()
            httpStatus = response.statusCode
            end = response.trainEnd(tracker.connectionCount, requestIndex)
            if (response.statusCode in HttpSuccessStatusRange && tracker.connectionCount <= 1) {
                samples += response.elapsedMs
                completedPaddingBytes += padding?.length ?: 0
            }
            requestIndex++
        }
        return target.result(
            alive = tracker.connectionCount > 0 || httpStatus != null,
            end = end,
            completedPaddingBytes = completedPaddingBytes,
            meanResponseMs = samples.averageMillis(),
            httpStatus = httpStatus,
            connectionCount = tracker.connectionCount,
            requestedHosts = requestedHosts.takeIf { randomHostname },
            tlsServerName = tlsServerName,
            httpAuthority = authority,
        )
    }

    private fun Tcp16FatHeaderResponse.trainEnd(
        connectionCount: Int,
        requestIndex: Int,
    ): Tcp16TrainEnd =
        when {
            connectionCount > 1 -> Tcp16TrainEnd(Tcp16Verdict.INVALID_RECONNECTED)
            statusCode !in HttpSuccessStatusRange -> Tcp16TrainEnd(Tcp16Verdict.HTTP_REJECTED, "HTTP $statusCode")
            connectionClose && requestIndex < RequestCount - 1 -> Tcp16TrainEnd(Tcp16Verdict.SERVER_CLOSED)
            else -> Tcp16TrainEnd(Tcp16Verdict.OK)
        }

    private fun timeoutFor(responseTimeMs: Long?): Long {
        val bounded = (responseTimeMs ?: DefaultTimeoutBaseMs).coerceIn(MinimumResponseHintMs, MaxTimeoutMs)
        return (bounded * TimeoutMultiplier + TimeoutSafetyMarginMs).coerceIn(MinTimeoutMs, MaxTimeoutMs)
    }

    private fun Tcp16ConnectionTracker.failure(
        error: IOException,
        completedPaddingBytes: Int,
        inFlightPaddingBytes: Int,
    ): Tcp16TrainEnd {
        val bytesAtStall =
            completedPaddingBytes + if (stage == Tcp16Stage.READ_RESPONSE) inFlightPaddingBytes else 0
        val silent = error.isReadSilence()
        val silenceAfterThreshold =
            silent && stage in SilenceStages && bytesAtStall >= FatThresholdCoveredBytes
        val verdict =
            when {
                error is Tcp16RouteUnavailable -> {
                    Tcp16Verdict.UNSUPPORTED
                }

                connectionCount > 1 -> {
                    Tcp16Verdict.INVALID_RECONNECTED
                }

                silenceAfterThreshold -> {
                    Tcp16Verdict.PADDED_TRAIN_INTERRUPTED
                }

                silent -> {
                    Tcp16Verdict.TIMED_OUT
                }

                stage == Tcp16Stage.CONNECT && connectStarts > 0 -> {
                    Tcp16Verdict.DEAD
                }

                stage == Tcp16Stage.READ_RESPONSE && completedPaddingBytes >= LateStageCutoffBytes &&
                    error.isPeerClose() -> {
                    Tcp16Verdict.PADDED_TRAIN_INTERRUPTED
                }

                else -> {
                    Tcp16Verdict.ERROR
                }
            }
        val endMode = Tcp16StallEndMode.SILENCE.takeIf { silent }
        return Tcp16TrainEnd(verdict, error.tcp16ErrorLabel(), stage, bytesAtStall.takeIf { silent }, endMode)
    }

    private fun Tcp16Target.result(
        alive: Boolean,
        end: Tcp16TrainEnd,
        completedPaddingBytes: Int = 0,
        meanResponseMs: Long? = null,
        httpStatus: Int? = null,
        connectionCount: Int = 0,
        requestedHosts: List<String>? = null,
        tlsServerName: String? = null,
        httpAuthority: String? = null,
    ): Tcp16ProbeResult =
        Tcp16ProbeResult(
            targetId = id,
            asn = asn,
            provider = provider,
            ip = ip,
            port = port,
            alive = alive,
            verdict = end.verdict,
            completedPaddingBytes = completedPaddingBytes,
            meanResponseMs = meanResponseMs,
            errorDetail = end.detail,
            httpStatus = httpStatus,
            failedStage = end.stage,
            connectionCount = connectionCount,
            tlsClientState =
                tlsClientState.takeIf {
                    transport == Tcp16Transport.HTTPS && (connectionCount > 0 || httpStatus != null)
                },
            requestedHosts = requestedHosts,
            transport = transport,
            tlsServerName = tlsServerName,
            httpAuthority = httpAuthority,
            bytesAtStall = end.bytesAtStall,
            stallEndMode = end.stallEndMode,
        )

    companion object {
        private const val RequestCount = 16
        private const val PaddingBytes = 4 * 1024
        private const val LateStageCutoffBytes = 8 * 1_024
        private const val FatThresholdCoveredBytes = 16_384 - 2_048
        private const val DefaultConcurrency = 15
        private const val MinimumResponseHintMs = 25L
        private const val DefaultTimeoutBaseMs = 500L
        private const val TimeoutMultiplier = 4L
        private const val TimeoutSafetyMarginMs = 1_000L
        private const val MinTimeoutMs = 1_500L
        private const val MaxTimeoutMs = 10_000L
    }
}

interface Tcp16Probe {
    suspend fun runTarget(
        target: Tcp16Target,
        responseTimeHintMs: Long?,
    ): Tcp16ProbeResult
}

private data class Tcp16TrainEnd(
    val verdict: Tcp16Verdict,
    val detail: String? = null,
    val stage: Tcp16Stage? = null,
    val bytesAtStall: Int? = null,
    val stallEndMode: Tcp16StallEndMode? = null,
)

private fun List<Long>.averageMillis(): Long? =
    if (isEmpty()) {
        null
    } else {
        average().roundToLong()
    }

private fun IOException.isPeerClose(): Boolean =
    generateSequence<Throwable>(this) { it.cause }
        .take(MaxFailureCauseDepth)
        .any { it is EOFException || it is SocketException }

private val SilenceStages = setOf(Tcp16Stage.WRITE_REQUEST, Tcp16Stage.READ_RESPONSE)

private fun IOException.isReadSilence(): Boolean =
    generateSequence<Throwable>(this) { it.cause }
        .take(MaxFailureCauseDepth)
        .any { it is SocketTimeoutException || (it is InterruptedIOException && it.message == "timeout") }

private const val MaxFailureCauseDepth = 4

private fun IOException.tcp16ErrorLabel(): String =
    when (this) {
        is SocketTimeoutException -> "timeout"
        is SSLHandshakeException -> "tls handshake failed"
        is SocketException -> message ?: "socket error"
        is EOFException -> "unexpected eof"
        else -> message ?: "i/o error"
    }
