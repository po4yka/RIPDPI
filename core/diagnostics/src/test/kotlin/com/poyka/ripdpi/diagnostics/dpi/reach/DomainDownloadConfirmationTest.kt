package com.poyka.ripdpi.diagnostics.dpi.reach

import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ConfirmationRunner
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16RepeatVerdict
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Stage
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferAttempt
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferDirection
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import okhttp3.Dns
import okhttp3.Protocol
import okhttp3.TlsVersion
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DomainDownloadConfirmationTest {
    private val confirmation =
        Tcp16ConfirmationRunner(
            scopeFactory = { { true } },
            controlDownload = {
                Tcp16TransferAttempt(
                    Tcp16TransferDirection.DOWNLOAD,
                    Tcp16Stage.READ_RESPONSE,
                    Tcp16TransferOutcome.COMPLETE,
                    rxBytes = Tcp16ConfirmationRunner.ControlBodyBytes,
                    peerIp = "203.0.113.1",
                )
            },
        )

    @Test
    fun retryOriginalTlsDownloadAfterBodyStallsInBand() =
        runTest {
            val lookups = AtomicInteger()
            val dns =
                object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        if (hostname != "download.test" ||
                            lookups.incrementAndGet() > 1
                        ) {
                            throw UnknownHostException(hostname)
                        }
                        return listOf(InetAddress.getLoopbackAddress())
                    }
                }
            withHttpsServer(confirmation, dns = dns, tlsHost = "download.test") { server, runner ->
                server.protocols = listOf(Protocol.HTTP_1_1)
                server.enqueue(stall())
                server.enqueue(response().build())
                val result = runner("media.example", ReachabilityProbeKind.TLS13, emptySet())

                assertEquals(AttemptStatus.TCP16_BAND_TIMEOUT, result.status)
                assertEquals(2, server.requestCount)
                val repeat = requireNotNull(result.confirmation)
                val retry = requireNotNull(repeat.retry)
                assertEquals(Tcp16RepeatVerdict.ISOLATED, repeat.verdict)
                assertEquals(result.transfer, repeat.original)
                assertEquals(0L, repeat.original.txBytes)
                assertEquals(18_432L, repeat.original.rxBytes)
                assertTrue(requireNotNull(repeat.original.txElapsedMs) >= 0)
                assertTrue(requireNotNull(repeat.original.rxElapsedMs) > 0)
                assertEquals(65_536L, retry.rxBytes)
                assertEquals(repeat.original.peerIp, retry.peerIp)
                val first = server.takeRequest()
                val second = server.takeRequest()
                assertNotEquals(first.connectionIndex, second.connectionIndex)
                assertEquals("media.example", first.url.host)
                assertEquals(first.url, second.url)
                assertEquals(first.version, second.version)
                assertEquals(listOf("download.test"), first.handshakeServerNames)
                assertEquals(first.handshakeServerNames, second.handshakeServerNames)
                assertEquals(1, lookups.get())
                assertEquals(TlsVersion.TLS_1_3, second.handshake?.tlsVersion)
            }
        }

    @Test
    fun repeatStallOnlyCountsForSameResponse() =
        runTest {
            withHttpsServer(confirmation) { server, runner ->
                server.enqueue(stall())
                server.enqueue(stall())
                val reproduced = runner("media.example", ReachabilityProbeKind.TLS12, emptySet())
                assertEquals(Tcp16RepeatVerdict.REPRODUCED, reproduced.confirmation?.verdict)
                assertEquals(TlsVersion.TLS_1_2, server.takeRequest().handshake?.tlsVersion)
                assertEquals(TlsVersion.TLS_1_2, server.takeRequest().handshake?.tlsVersion)

                server.enqueue(stall())
                server.enqueue(response(changedByte = 12_000).build())
                val changed = runner("media.example", ReachabilityProbeKind.TLS12, emptySet())
                assertEquals(Tcp16RepeatVerdict.INCONCLUSIVE, changed.confirmation?.verdict)
                assertEquals(65_536L, changed.confirmation?.retry?.rxBytes)
                assertEquals(Tcp16TransferOutcome.COMPLETE, changed.confirmation?.retry?.outcome)
                assertEquals(4, server.requestCount)
            }
        }

    @Test
    fun unrelatedStatusAndShortCompleteObjectsDoNotConfirm() =
        runTest {
            withHttpsServer(confirmation) { server, runner ->
                server.enqueue(stall())
                server.enqueue(response().code(404).build())
                val error = runner("media.example", ReachabilityProbeKind.TLS13, emptySet())
                assertEquals(Tcp16RepeatVerdict.INCONCLUSIVE, error.confirmation?.verdict)
                assertEquals(Tcp16TransferOutcome.COMPLETE, error.confirmation?.retry?.outcome)
                server.enqueue(response(size = 18_432).build())
                val short = runner("media.example", ReachabilityProbeKind.TLS13, emptySet())
                assertEquals(AttemptStatus.OK, short.status)
                assertNull(short.confirmation)
                assertEquals(18_432L, short.transfer?.rxBytes)
                assertEquals(3, server.requestCount)
            }
        }

    @Test
    fun oversizedRetryRetainsBytesAndStaysInconclusive() =
        runTest {
            withHttpsServer(confirmation) { server, runner ->
                server.enqueue(response(size = 524_288).throttleBody(18_432, 2, TimeUnit.SECONDS).build())
                server.enqueue(response(size = 524_288).build())
                val attempt = runner("media.example", ReachabilityProbeKind.TLS13, emptySet())
                assertEquals(Tcp16RepeatVerdict.INCONCLUSIVE, attempt.confirmation?.verdict)
                assertEquals(262_144L, attempt.confirmation?.retry?.rxBytes)
                assertEquals(Tcp16TransferOutcome.FAILED, attempt.confirmation?.retry?.outcome)
                assertEquals(2, server.requestCount)
            }
        }

    @Test
    fun cancellationInterruptsThePinnedRetryBeforeControl() =
        runBlocking {
            val noControl = Tcp16ConfirmationRunner({ { true } }, { error("Control ran after cancellation") })
            withHttpsServer(noControl) { server, runner ->
                server.enqueue(stall())
                server.enqueue(stall())
                val job = launch { runner("media.example", ReachabilityProbeKind.TLS13, emptySet()) }
                withContext(Dispatchers.IO) {
                    repeat(2) { requireNotNull(server.takeRequest(4, TimeUnit.SECONDS)) }
                }
                withTimeout(1_000) { job.cancelAndJoin() }
                assertTrue(job.isCancelled)
                assertEquals(2, server.requestCount)
            }
        }

    private fun response(
        size: Int = 65_536,
        changedByte: Int? = null,
    ): MockResponse.Builder {
        val bytes = ByteArray(size)
        if (changedByte != null) bytes[changedByte] = 1
        return MockResponse.Builder().body(Buffer().write(bytes))
    }

    private fun stall() = response().throttleBody(18_432, 2, TimeUnit.SECONDS).build()
}
