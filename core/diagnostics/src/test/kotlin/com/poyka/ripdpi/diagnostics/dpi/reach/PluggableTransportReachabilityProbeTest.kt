package com.poyka.ripdpi.diagnostics.dpi.reach

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class PluggableTransportReachabilityProbeTest {
    @Test
    fun everyLegRunsOnTheIoDispatcher() =
        runTest {
            val ioThreads = Executors.newSingleThreadExecutor { task -> Thread(task, PtIoThreadName) }
            try {
                val threads = Collections.synchronizedList(mutableListOf<String>())
                val leg =
                    PtSubprobe {
                        threads += Thread.currentThread().name.substringBefore(" @")
                        PtProbeTrace("bridge", PtProbeStatus.CONNECTED, 1)
                    }

                PluggableTransportReachabilityProbe(leg, leg, leg, leg, ioThreads.asCoroutineDispatcher()).run()

                assertEquals(List(4) { PtIoThreadName }, threads.toList())
            } finally {
                ioThreads.shutdown()
            }
        }

    @Test
    fun unexpectedLegFailureKeepsOtherEndpointResults() =
        runTest {
            val broker = PtProbeTrace("broker", PtProbeStatus.HTTP_RESPONSE, 10, 404)
            val stun = PtProbeTrace("stun", PtProbeStatus.BINDING_RESPONSE, 10)
            val front = PtProbeTrace("front", PtProbeStatus.HTTP_RESPONSE, 10, 503)
            val result =
                PluggableTransportReachabilityProbe(
                    obfs4Probe = PtSubprobe { throw IOException("connect") },
                    snowflakeBrokerProbe = PtSubprobe { broker },
                    snowflakeStunProbe = PtSubprobe { stun },
                    meekProbe = PtSubprobe { front },
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                ).run()

            assertEquals(PtProbeStatus.NETWORK_ERROR, result.obfs4Tcp.status)
            assertEquals(broker, result.snowflakeBroker)
            assertEquals(stun, result.snowflakeStun)
            assertEquals(front, result.meekHead)
        }

    @Test
    fun ptSubprobesRunInParallel() =
        runTest {
            val leg =
                PtSubprobe {
                    delay(50)
                    PtProbeTrace("bridge", PtProbeStatus.CONNECTED, 50)
                }
            PluggableTransportReachabilityProbe(leg, leg, leg, leg, StandardTestDispatcher(testScheduler)).run()

            assertEquals(50L, currentTime)
        }

    @Test
    fun obfs4ConnectsAndClosesWithoutSendingTransportBytes() =
        runBlocking {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
                server.soTimeout = 2_000
                val peer =
                    async(Dispatchers.IO) {
                        server.accept().use {
                            it.soTimeout = 2_000
                            it.getInputStream().read()
                        }
                    }
                val endpoint = PtEndpoint(server.inetAddress.hostAddress!!, server.localPort)
                val trace = Obfs4ReachabilityProbe(bridges = listOf(endpoint)).run(timeoutMs = 1_000)

                assertEquals(PtProbeStatus.CONNECTED, trace.status)
                assertEquals(endpoint.toString(), trace.target)
                assertEquals(-1, peer.await())
            }
        }

    @Test
    fun placeholderOnlyObfs4BridgesAreReportedAsNotConfigured() =
        runTest {
            val trace =
                Obfs4ReachabilityProbe(
                    bridges = listOf(PtEndpoint("192.0.2.10", 443), PtEndpoint("203.0.113.5", 443)),
                    socketFactory = { error("Documentation endpoint must never open a socket") },
                ).run(timeoutMs = 1_000)

            assertEquals(PtProbeStatus.NOT_CONFIGURED, trace.status)
        }

    @Test
    fun blackholedObfs4BridgesShareOneTimeoutBudget() =
        runTest {
            val connectTimeouts = mutableListOf<Int>()
            val probe =
                Obfs4ReachabilityProbe(
                    bridges = (1..4).map { index -> PtEndpoint("10.0.0.$index", 443) },
                    socketFactory = {
                        object : Socket() {
                            override fun connect(
                                endpoint: SocketAddress?,
                                timeout: Int,
                            ) {
                                connectTimeouts += timeout
                                Thread.sleep(timeout.toLong())
                                throw SocketTimeoutException("connect timed out")
                            }
                        }
                    },
                )

            val trace = probe.run(timeoutMs = 300)

            assertEquals(PtProbeStatus.TIMEOUT, trace.status)
            assertTrue("connect timeouts $connectTimeouts", connectTimeouts.sum() <= 300)
        }

    @Test
    fun snowflakeBrokerReportsHttpErrorsAsEndpointResponses() =
        runTest {
            MockWebServer().use { server ->
                server.start()
                val broker = SnowflakeBrokerReachabilityProbe(brokerUrl = server.url("/").toString())

                for (code in listOf(404, 503)) {
                    server.enqueue(MockResponse(code = code))
                    val trace = broker.run(1_000)

                    assertEquals(PtProbeStatus.HTTP_RESPONSE, trace.status)
                    assertEquals(code, trace.httpStatusCode)
                    assertEquals("POST", server.takeRequest().method)
                }
            }
        }

    @Test
    fun meekHeadRecordsRedirectWithoutFollowingIt() =
        runTest {
            MockWebServer().use { front ->
                MockWebServer().use { other ->
                    front.start()
                    other.start()
                    front.enqueue(
                        MockResponse
                            .Builder()
                            .code(302)
                            .addHeader("Location", other.url("/other").toString())
                            .build(),
                    )
                    other.enqueue(MockResponse(code = 204))
                    val url = front.url("/front").toString()
                    val trace = MeekReachabilityProbe(fronts = listOf(url)).run(1_000)

                    assertEquals(PtProbeStatus.HTTP_RESPONSE, trace.status)
                    assertEquals(302, trace.httpStatusCode)
                    assertEquals(url, trace.target)
                    assertEquals("HEAD", front.takeRequest().method)
                    assertEquals(0, other.requestCount)
                }
            }
        }

    @Test
    fun emptyMeekTargetsAreNotConfigured() =
        runTest {
            val trace = MeekReachabilityProbe(fronts = emptyList()).run(1_000)

            assertEquals(PtProbeStatus.NOT_CONFIGURED, trace.status)
        }

    @Test
    fun cancellingHeadClosesTheActiveHttpCall() =
        runBlocking {
            val address = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
            ServerSocket(0, 1, address).use { server ->
                server.soTimeout = 5_000
                val requestReceived = CompletableDeferred<Unit>()
                val peer =
                    async(Dispatchers.IO) {
                        server.accept().use { socket ->
                            socket.soTimeout = 5_000
                            val request = socket.getInputStream().bufferedReader()
                            assertEquals("HEAD /front HTTP/1.1", request.readLine())
                            while (request.readLine()?.isNotEmpty() == true) {
                                // Drain the request before waiting for the client's close.
                            }
                            requestReceived.complete(Unit)
                            request.read()
                        }
                    }
                val probe = MeekReachabilityProbe(fronts = listOf("http://127.0.0.1:${server.localPort}/front"))
                val job = launch { probe.run(8_000) }
                withTimeout(5_000) { requestReceived.await() }

                job.cancelAndJoin()

                assertEquals(-1, peer.await())
            }
        }

    @Test
    fun frontBeyondTargetLimitDoesNotOpenNetworkConnection() =
        runTest {
            MockWebServer().use { server ->
                server.start()
                val targets = List(8) { "invalid target $it" } + server.url("/not-probed").toString()
                val trace = MeekReachabilityProbe(fronts = targets).run(1_000)

                assertEquals(PtProbeStatus.INVALID_TARGET, trace.status)
                assertEquals(0, server.requestCount)
            }
        }
}

private const val PtIoThreadName = "pt-probe-io"
