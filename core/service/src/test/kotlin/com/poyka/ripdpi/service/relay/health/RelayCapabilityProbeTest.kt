package com.poyka.ripdpi.service.relay.health

import com.poyka.ripdpi.data.DiagnosticsProxyCredentials
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class RelayCapabilityProbeTest {
    @Test
    fun `probe endpoint accepts one listener form and hides the unix path`() {
        val unix =
            RelayProbeEndpoint("", 0, DiagnosticsProxyCredentials("user", "pass"), unixPath = "/data/px-0123")

        assertEquals("/data/px-0123", unix.localSocksRoute().unixPath)
        assertEquals("pass", unix.localCredentials()?.password)
        assertFalse(unix.toString().contains("px-0123"))
        assertEquals("127.0.0.1", RelayProbeEndpoint("127.0.0.1", 1080).localSocksRoute().host)
        assertThrows(IllegalArgumentException::class.java) {
            RelayProbeEndpoint("127.0.0.1", 1080, unixPath = "/data/px-0123")
        }
        val credentials = DiagnosticsProxyCredentials("user", "pass")
        listOf<() -> RelayProbeEndpoint>(
            { RelayProbeEndpoint("", 0, null, unixPath = "/data/px-0123") },
            { RelayProbeEndpoint("", 0, credentials, unixPath = "px-0123") },
            { RelayProbeEndpoint("", 0, credentials, unixPath = "/" + "a".repeat(107)) },
        ).forEach { assertThrows(IllegalArgumentException::class.java) { it() } }
    }

    @Test
    fun `post-association IO is not reported as association-open failure`() {
        assertEquals(RelayProbeFailure.UdpAssociateOpen, classifyUdpAssociationIoFailure(false))
        assertEquals(RelayProbeFailure.UdpIo, classifyUdpAssociationIoFailure(true))
    }

    @Test
    fun `wildcard socks udp bind address uses established control socket address`() {
        val controlAddress = InetAddress.getByName("127.0.0.42")

        assertEquals(
            controlAddress,
            effectiveUdpRelayAddress(
                relayAddress = InetAddress.getByName("0.0.0.0"),
                controlRemoteAddress = controlAddress,
            ),
        )
        assertEquals(
            InetAddress.getByName("203.0.113.7"),
            effectiveUdpRelayAddress(
                relayAddress = InetAddress.getByName("203.0.113.7"),
                controlRemoteAddress = controlAddress,
            ),
        )
    }

    @Test
    fun `udp requirement rejects relay whose tcp probe succeeds but udp probe fails`() =
        runBlocking {
            val probe =
                RelayCapabilityProbe(
                    tcpProbe = RelayTcpProbe { _, _ -> RelayTcpProbeResult(succeeded = true, statusCode = 204) },
                    udpProbe =
                        RelayUdpAssociateProbe { _, _ ->
                            RelayUdpProbeResult.failure(RelayProbeFailure.UdpReadTimeout)
                        },
                )

            val result =
                probe.probe(
                    endpoint = RelayProbeEndpoint("127.0.0.1", 1080),
                    url = "https://probe.example/generate_204",
                    requirements =
                        EgressRequirements(
                            tcpConnect = true,
                            udpAssociate = true,
                            udpAssociateTarget = FixtureUdpTarget,
                        ),
                )

            assertFalse(result.succeeded)
            assertEquals(RelayProbeFailure.UdpReadTimeout.wireValue, result.failure)
        }

    @Test
    fun `udp requirement fails closed without an explicit udp target`() =
        runBlocking {
            var udpProbeCalls = 0
            val probe =
                RelayCapabilityProbe(
                    tcpProbe = RelayTcpProbe { _, _ -> RelayTcpProbeResult(succeeded = true, statusCode = 204) },
                    udpProbe =
                        RelayUdpAssociateProbe { _, _ ->
                            udpProbeCalls++
                            RelayUdpProbeResult.success()
                        },
                )

            val result =
                probe.probe(
                    endpoint = RelayProbeEndpoint("127.0.0.1", 1080),
                    url = "https://probe.example/generate_204",
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = true),
                )

            assertFalse(result.succeeded)
            assertEquals(RelayProbeFailure.UdpProbeTargetMissing.wireValue, result.failure)
            assertEquals(0, udpProbeCalls)
        }

    @Test
    fun `tcp only requirement does not spend a udp probe`() =
        runBlocking {
            var udpProbeCalls = 0
            val probe =
                RelayCapabilityProbe(
                    tcpProbe = RelayTcpProbe { _, _ -> RelayTcpProbeResult(succeeded = true, statusCode = 204) },
                    udpProbe =
                        RelayUdpAssociateProbe { _, _ ->
                            udpProbeCalls++
                            RelayUdpProbeResult.failure(RelayProbeFailure.UdpReadTimeout)
                        },
                )

            val result =
                probe.probe(
                    endpoint = RelayProbeEndpoint("127.0.0.1", 1080),
                    url = "https://probe.example/generate_204",
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                )

            assertTrue(result.succeeded)
            assertNull(result.failure)
            assertEquals(0, udpProbeCalls)
        }

    @Test
    fun `socks udp probe accepts a matching dns response`() {
        SocksUdpFixture(Behavior.Respond, probeTimeoutMillis = LivenessTimeoutMillis).use { fixture ->
            val result = fixture.probeUdp()

            assertTrue(result.succeeded)
            assertNull(result.failure)
        }
    }

    @Test
    fun `socks udp probe presents the registered listener credentials`() {
        val credentials =
            com.poyka.ripdpi.core.LocalSocksCredentials
                .generate()
        SocksUdpFixture(Behavior.Respond, credentials, probeTimeoutMillis = LivenessTimeoutMillis).use { fixture ->
            assertFalse("an unauthenticated probe must not open the association", fixture.probeUdp().succeeded)

            com.poyka.ripdpi.core.runtime.LocalSocksCredentialRegistry
                .register("127.0.0.1", fixture.port, credentials)
            try {
                val result = fixture.probeUdp()

                assertTrue(result.succeeded)
                assertNull(result.failure)
            } finally {
                com.poyka.ripdpi.core.runtime.LocalSocksCredentialRegistry
                    .unregister("127.0.0.1", fixture.port, credentials)
            }
        }
    }

    @Test
    fun `socks udp probe adds question entropy beyond transaction id`() {
        SocksUdpFixture(Behavior.Respond, probeTimeoutMillis = LivenessTimeoutMillis).use { fixture ->
            repeat(2) {
                val result = fixture.probeUdp()
                assertTrue(result.succeeded)
            }

            val questions = fixture.dnsQuestions()
            assertEquals(2, questions.size)
            assertFalse(questions.first().contentEquals(questions.last()))
        }
    }

    @Test
    fun `socks udp probe ignores contaminants until delayed matching response`() {
        SocksUdpFixture(
            behavior = Behavior.ContaminantsThenRespond,
            probeTimeoutMillis = LivenessTimeoutMillis,
        ).use { fixture ->
            val result = fixture.probeUdp()

            assertTrue(fixture.legitimateResponseSent())
            assertTrue(result.succeeded)
            assertNull(result.failure)
        }
    }

    @Test
    fun `socks udp probe rejects matching payload from wrong relay`() {
        SocksUdpFixture(Behavior.WrongRelayOnly).use { fixture ->
            val result = fixture.probeUdp()

            assertFalse(result.succeeded)
            assertEquals(RelayProbeFailure.DnsResponse, result.failure)
        }
    }

    @Test
    fun `socks udp probe rejects same transaction id with wrong question`() {
        SocksUdpFixture(Behavior.SameIdWrongQuestionOnly).use { fixture ->
            val result = fixture.probeUdp()

            assertFalse(result.succeeded)
            assertEquals(RelayProbeFailure.DnsResponse, result.failure)
        }
    }

    @Test
    fun `continuous contaminants do not extend socks udp probe deadline`() {
        SocksUdpFixture(
            behavior = Behavior.ContinuousContaminants,
            probeTimeoutMillis = MismatchTimeoutMillis,
        ).use { fixture ->
            // The fixture sends contaminants until it is closed, so the call can only return when
            // the probe enforces its absolute deadline. The get() bound only detects a hang.
            val result =
                CompletableFuture
                    .supplyAsync { fixture.probeUdp() }
                    .get(HangDetectionMillis, TimeUnit.MILLISECONDS)

            assertFalse(result.succeeded)
            assertEquals(RelayProbeFailure.DnsResponse, result.failure)
        }
    }

    @Test
    fun `socks udp probe classifies a missing dns response as read timeout`() {
        SocksUdpFixture(Behavior.Blackhole).use { fixture ->
            val result = fixture.probeUdp()

            assertFalse(result.succeeded)
            assertTrue(result.associationOpened)
            assertEquals(RelayProbeFailure.UdpReadTimeout, result.failure)
        }
    }

    @Test
    fun `socks udp probe rejects a failed udp association`() {
        SocksUdpFixture(Behavior.RejectAssociation).use { fixture ->
            val result = fixture.probeUdp()

            assertFalse(result.succeeded)
            assertEquals(RelayProbeFailure.UdpAssociateOpen, result.failure)
        }
    }

    @Test
    fun `socks udp probe rejects a non-response dns payload`() {
        SocksUdpFixture(Behavior.MalformedDns).use { fixture ->
            val result = fixture.probeUdp()

            assertFalse(result.succeeded)
            assertEquals(RelayProbeFailure.DnsResponse, result.failure)
        }
    }

    @Test
    fun `payload classifier reports size correlated loss without mtu blackhole`() {
        val classification =
            classifyRelayUdpPayloadFamily(
                preControlAcknowledged = true,
                attempts =
                    listOf(
                        RelayUdpPayloadProbeAttempt(payloadSizeBytes = 256, acknowledged = true),
                        RelayUdpPayloadProbeAttempt(payloadSizeBytes = 512, acknowledged = true),
                        RelayUdpPayloadProbeAttempt(payloadSizeBytes = 960, acknowledged = false),
                        RelayUdpPayloadProbeAttempt(payloadSizeBytes = 960, acknowledged = false),
                    ),
                postControlAcknowledged = true,
            )

        assertEquals(512, classification.maxAcknowledgedPayloadBytes)
        assertEquals(960, classification.firstRepeatedFailedPayloadBytes)
        assertEquals(
            RelayUdpPayloadHealthVerdict.InconclusiveSizeCorrelatedLoss,
            classification.verdict,
        )
        assertFalse(classification.verdict.wireValue.contains("MTU_BLACKHOLE", ignoreCase = true))
    }

    @Test
    fun `payload classifier fails closed when controls fail`() {
        val classification =
            classifyRelayUdpPayloadFamily(
                preControlAcknowledged = false,
                attempts = emptyList(),
                postControlAcknowledged = null,
            )

        assertEquals(RelayUdpPayloadControlOutcome.Failed, classification.controlBefore)
        assertEquals(RelayUdpPayloadControlOutcome.NotAttempted, classification.controlAfter)
        assertEquals(RelayUdpPayloadHealthVerdict.InconclusiveControlFailed, classification.verdict)
        assertEquals(1, classification.attemptCount)
    }

    @Test
    fun `socks payload ladder records ipv4 ipv6 repeated failure and recovered control`() {
        SocksUdpFixture(
            behavior = Behavior.PayloadLadder,
            payloadAckMaxBytes = 1_232,
        ).use { fixture ->
            val result =
                runBlocking {
                    fixture.payloadProbe.probe(
                        endpoint = RelayProbeEndpoint("127.0.0.1", fixture.port),
                        families = setOf(RelayUdpPayloadFamily.Ipv4, RelayUdpPayloadFamily.Ipv6),
                        targets = payloadTargets(),
                    )
                }

            assertEquals(
                RelayUdpPayloadHealthVerdict.InconclusiveSizeCorrelatedLoss.wireValue,
                result.overallVerdict,
            )
            assertTrue(result.passed)
            assertEquals(listOf("ipv4", "ipv6"), result.families.map { it.family })
            result.families.forEach { family ->
                assertEquals(RelayUdpPayloadControlOutcome.Acknowledged.wireValue, family.controlBefore)
                assertEquals(RelayUdpPayloadControlOutcome.Acknowledged.wireValue, family.controlAfter)
                assertEquals(1_232, family.maxAcknowledgedPayloadBytes)
                assertEquals(1_400, family.firstRepeatedFailedPayloadBytes)
                assertEquals(8, family.attemptCount)
                assertEquals(
                    RelayUdpPayloadHealthVerdict.InconclusiveSizeCorrelatedLoss.wireValue,
                    family.verdict,
                )
                assertEquals(RelayUdpPayloadPathSignal.NotObservable.wireValue, family.ptbObservation)
                assertEquals(RelayUdpPayloadPathSignal.NotObservable.wireValue, family.fragmentationReassembly)
            }
            assertEquals(listOf(1, 1, 1, 1, 1, 1, 1, 1, 4, 4, 4, 4, 4, 4, 4, 4), fixture.addressTypes())
            assertEquals(
                listOf(
                    64,
                    256,
                    512,
                    960,
                    1_232,
                    1_400,
                    1_400,
                    64,
                    64,
                    256,
                    512,
                    960,
                    1_232,
                    1_400,
                    1_400,
                    64,
                ),
                fixture.payloadSizes(),
            )
        }
    }

    @Test
    fun `socks payload ladder stops when pre control is not acknowledged`() {
        SocksUdpFixture(
            behavior = Behavior.PayloadLadder,
            failPreControl = true,
        ).use { fixture ->
            val result =
                runBlocking {
                    fixture.payloadProbe.probe(
                        endpoint = RelayProbeEndpoint("127.0.0.1", fixture.port),
                        families = setOf(RelayUdpPayloadFamily.Ipv4),
                        targets = payloadTargets(),
                    )
                }

            val family = result.families.single()
            assertEquals(RelayUdpPayloadControlOutcome.Failed.wireValue, family.controlBefore)
            assertEquals(RelayUdpPayloadControlOutcome.NotAttempted.wireValue, family.controlAfter)
            assertEquals(RelayUdpPayloadHealthVerdict.InconclusiveControlFailed.wireValue, family.verdict)
            assertEquals(1, family.attemptCount)
            assertEquals(listOf(64), fixture.payloadSizes())
        }
    }

    @Test
    fun `socks payload ladder uses unique transaction ids across wraparound`() {
        SocksUdpFixture(Behavior.PayloadLadder).use { fixture ->
            runBlocking {
                fixture
                    .payloadProbeWithInitialTransactionId(InitialWraparoundTransactionId)
                    .probe(
                        endpoint = RelayProbeEndpoint("127.0.0.1", fixture.port),
                        families = setOf(RelayUdpPayloadFamily.Ipv4),
                        targets = payloadTargets(),
                    )
            }

            val transactionIds = fixture.transactionIds()
            assertEquals(transactionIds.size, transactionIds.distinct().size)
            assertEquals(
                listOf(InitialWraparoundTransactionId, MaximumTransactionId, 0, 1),
                transactionIds.take(4),
            )
        }
    }
}

class RelayUdpPayloadFailureBoundaryTest {
    @Test
    fun `payload probe converts expected IO and protocol failures to evidence`() {
        listOf(
            IOException("expected IO failure"),
            ProtocolException("expected protocol failure"),
            SocketTimeoutException("expected timeout"),
        ).forEach(::assertConvertedToControlFailure)
    }

    @Test
    fun `payload probe propagates cancellation interruption errors and programming bugs`() {
        listOf(
            kotlinx.coroutines.CancellationException("cancelled"),
            InterruptedException("interrupted"),
            InterruptedIOException("interrupted IO"),
            AssertionError("broken invariant"),
            IllegalStateException("programming bug"),
        ).forEach(::assertPropagated)
    }

    private fun assertConvertedToControlFailure(failure: Throwable) {
        SocksUdpFixture(Behavior.PayloadLadder).use { fixture ->
            val result =
                runBlocking {
                    fixture
                        .payloadProbeWithQueryFactory { _, _ -> throw failure }
                        .probe(
                            endpoint = RelayProbeEndpoint("127.0.0.1", fixture.port),
                            families = setOf(RelayUdpPayloadFamily.Ipv4),
                            targets = payloadTargets(),
                        )
                }

            val family = result.families.single()
            assertEquals(RelayUdpPayloadControlOutcome.Failed.wireValue, family.controlBefore)
            assertEquals(RelayUdpPayloadHealthVerdict.InconclusiveControlFailed.wireValue, family.verdict)
        }
    }

    private fun assertPropagated(failure: Throwable) {
        SocksUdpFixture(Behavior.PayloadLadder).use { fixture ->
            val thrown =
                try {
                    runBlocking {
                        fixture
                            .payloadProbeWithQueryFactory { _, _ -> throw failure }
                            .probe(
                                endpoint = RelayProbeEndpoint("127.0.0.1", fixture.port),
                                families = setOf(RelayUdpPayloadFamily.Ipv4),
                                targets = payloadTargets(),
                            )
                    }
                    null
                } catch (caught: Throwable) {
                    caught
                }

            checkNotNull(thrown)
            if (failure is InterruptedException) {
                assertTrue(thrown is kotlinx.coroutines.CancellationException)
            } else {
                assertEquals(failure.javaClass, thrown.javaClass)
                assertEquals(failure.message, thrown.message)
            }
        }
    }
}

private enum class Behavior {
    Respond,
    Blackhole,
    MalformedDns,
    RejectAssociation,
    PayloadLadder,
    ContaminantsThenRespond,
    WrongRelayOnly,
    SameIdWrongQuestionOnly,
    ContinuousContaminants,
}

private class SocksUdpFixture(
    private val behavior: Behavior,
    private val credentials: com.poyka.ripdpi.core.LocalSocksCredentials? = null,
    private val payloadAckMaxBytes: Int = Int.MAX_VALUE,
    private val failPreControl: Boolean = false,
    probeTimeoutMillis: Int = MismatchTimeoutMillis,
) : AutoCloseable {
    private val tcp = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
    private val ready = CountDownLatch(1)
    private val requests = Collections.synchronizedList(mutableListOf<UdpFixtureRequest>())
    private val handlers = CopyOnWriteArrayList<Thread>()
    private val sentLegitimateResponse = AtomicBoolean(false)
    private val closing = AtomicBoolean(false)
    private val udpSockets = CopyOnWriteArrayList<DatagramSocket>()
    private val worker = thread(name = "socks-udp-probe-fixture") { serve() }

    val port: Int = tcp.localPort
    val udpTarget: InetSocketAddress = InetSocketAddress("203.0.113.53", 53)
    val probe =
        Socks5DnsUdpAssociateProbe(
            timeoutMillis = probeTimeoutMillis,
        )
    val payloadProbe =
        Socks5DnsUdpPayloadHealthProbe(
            timeoutMillis = PayloadProbeTimeoutMillis,
            payloadSizesBytes = listOf(256, 512, 960, 1_232, 1_400),
        )

    init {
        check(ready.await(1, TimeUnit.SECONDS)) { "SOCKS UDP fixture did not start" }
    }

    private fun serve() {
        ready.countDown()
        runCatching {
            while (!tcp.isClosed) {
                val client = tcp.accept()
                handlers +=
                    thread(name = "socks-udp-probe-fixture-client", isDaemon = true) {
                        client.use(::handleClient)
                    }
            }
        }
    }

    private fun handleClient(client: Socket) {
        runCatching {
            client.soTimeout = FixtureIdleMillis
            val input = DataInputStream(client.getInputStream())
            val output = DataOutputStream(client.getOutputStream())
            input.use {
                if (credentials == null) {
                    assertEquals(listOf(5, 1, 0), input.readNBytes(3).map(Byte::toInt))
                    output.write(byteArrayOf(5, 0))
                } else {
                    assertEquals(listOf(5, 1, 2), input.readNBytes(3).map(Byte::toInt))
                    output.write(byteArrayOf(5, 2))
                    output.flush()
                    assertEquals(1, input.readUnsignedByte())
                    val username = String(input.readNBytes(input.readUnsignedByte()))
                    val password = String(input.readNBytes(input.readUnsignedByte()))
                    val accepted = username == credentials.username && password == credentials.password
                    output.write(byteArrayOf(1, if (accepted) 0 else 1))
                    output.flush()
                    if (!accepted) return@runCatching
                }
                output.flush()
                assertEquals(5, input.readUnsignedByte())
                assertEquals(3, input.readUnsignedByte())
                assertEquals(0, input.readUnsignedByte())
                skipAddress(input)

                if (behavior == Behavior.RejectAssociation) {
                    output.write(byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1, 0, 1))
                    output.flush()
                    return@runCatching
                }

                DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { udp ->
                    udpSockets += udp
                    udp.soTimeout = FixtureIdleMillis
                    val address = udp.localAddress.address
                    output.write(byteArrayOf(5, 0, 0, 1))
                    output.write(address)
                    output.writeShort(udp.localPort)
                    output.flush()

                    var requestIndex = 0
                    while (true) {
                        val request = DatagramPacket(ByteArray(4_096), 4_096)
                        try {
                            udp.receive(request)
                        } catch (_: SocketTimeoutException) {
                            break
                        }
                        val frame = request.data.copyOf(request.length)
                        val dnsOffset = socksPayloadOffset(frame, request.length)
                        val payloadSize = request.length - dnsOffset
                        requests +=
                            UdpFixtureRequest(
                                addressType = frame[3].toInt(),
                                payloadSize = payloadSize,
                                transactionId = frame.readUnsignedShort(dnsOffset),
                                dnsQuestion = frame.dnsQuestion(dnsOffset),
                            )
                        respondToRequest(udp, request, frame, dnsOffset, requestIndex, payloadSize)
                        requestIndex += 1
                    }
                }
            }
        }
    }

    override fun close() {
        closing.set(true)
        tcp.close()
        udpSockets.forEach(DatagramSocket::close)
        handlers.forEach { it.join(1_000) }
        worker.join(1_000)
    }

    fun payloadSizes(): List<Int> = requests.map(UdpFixtureRequest::payloadSize)

    fun addressTypes(): List<Int> = requests.map(UdpFixtureRequest::addressType)

    fun transactionIds(): List<Int> = requests.map(UdpFixtureRequest::transactionId)

    fun dnsQuestions(): List<ByteArray> = requests.map(UdpFixtureRequest::dnsQuestion)

    fun legitimateResponseSent(): Boolean = sentLegitimateResponse.get()

    fun probeUdp(): RelayUdpProbeResult =
        runBlocking {
            probe.probe(RelayProbeEndpoint("127.0.0.1", port), udpTarget)
        }

    fun payloadProbeWithQueryFactory(queryFactory: (Int, Int) -> ByteArray): RelayUdpPayloadHealthProbe =
        Socks5DnsUdpPayloadHealthProbe(
            timeoutMillis = PayloadProbeTimeoutMillis,
            payloadSizesBytes = listOf(256, 512, 960, 1_232, 1_400),
            queryFactory = queryFactory,
        )

    fun payloadProbeWithInitialTransactionId(initialTransactionId: Int): RelayUdpPayloadHealthProbe =
        Socks5DnsUdpPayloadHealthProbe(
            timeoutMillis = PayloadProbeTimeoutMillis,
            payloadSizesBytes = listOf(256, 512, 960, 1_232, 1_400),
            initialTransactionId = initialTransactionId,
        )

    private fun shouldRespond(
        requestIndex: Int,
        payloadSize: Int,
    ): Boolean =
        if (behavior == Behavior.PayloadLadder) {
            !(failPreControl && requestIndex == 0) && payloadSize <= payloadAckMaxBytes
        } else {
            behavior == Behavior.Respond || behavior == Behavior.MalformedDns
        }

    private fun respondToRequest(
        udp: DatagramSocket,
        request: DatagramPacket,
        frame: ByteArray,
        dnsOffset: Int,
        requestIndex: Int,
        payloadSize: Int,
    ) {
        when (behavior) {
            Behavior.ContaminantsThenRespond -> {
                sendContaminantsThenResponse(udp, request, frame, dnsOffset)
            }

            Behavior.WrongRelayOnly -> {
                DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { wrongRelay ->
                    wrongRelay.sendResponse(frame.asDnsResponse(dnsOffset), request)
                }
            }

            Behavior.SameIdWrongQuestionOnly -> {
                udp.sendResponse(frame.asDnsResponse(dnsOffset).withWrongDnsQuestion(dnsOffset), request)
            }

            Behavior.ContinuousContaminants -> {
                sendContinuousContaminants(udp, request, frame, dnsOffset)
            }

            else -> {
                if (shouldRespond(requestIndex, payloadSize)) {
                    val response =
                        if (behavior == Behavior.MalformedDns) {
                            frame
                        } else {
                            frame.asDnsResponse(dnsOffset)
                        }
                    udp.sendResponse(response, request)
                }
            }
        }
    }

    private fun sendContaminantsThenResponse(
        udp: DatagramSocket,
        request: DatagramPacket,
        frame: ByteArray,
        dnsOffset: Int,
    ) {
        val response = frame.asDnsResponse(dnsOffset)
        DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { wrongRelay ->
            wrongRelay.sendResponse(response, request)
        }
        udp.sendResponse(response.withWrongEmbeddedTarget(), request)
        udp.sendResponse(response.withWrongTransactionId(dnsOffset), request)
        udp.sendResponse(response.withWrongDnsQuestion(dnsOffset), request)
        Thread.sleep(DelayedLegitimateResponseMillis)
        sentLegitimateResponse.set(true)
        udp.sendResponse(response, request)
    }

    private fun sendContinuousContaminants(
        udp: DatagramSocket,
        request: DatagramPacket,
        frame: ByteArray,
        dnsOffset: Int,
    ) {
        val response = frame.asDnsResponse(dnsOffset).withWrongEmbeddedTarget()
        while (!closing.get()) {
            udp.sendResponse(response, request)
            Thread.sleep(1)
        }
    }
}

private fun DatagramSocket.sendResponse(
    frame: ByteArray,
    request: DatagramPacket,
) {
    send(DatagramPacket(frame, frame.size, request.socketAddress))
}

private fun ByteArray.asDnsResponse(dnsOffset: Int): ByteArray =
    copyOf().also { response ->
        response[dnsOffset + DnsFlagsHighByteOffset] =
            (response[dnsOffset + DnsFlagsHighByteOffset].toInt() or DnsResponseFlagHighByte).toByte()
    }

private fun ByteArray.withWrongEmbeddedTarget(): ByteArray =
    copyOf().also { response ->
        check(response[SocksAddressTypeOffset] == SocksIpv4AddressType)
        response[SocksAddressOffset] = (response[SocksAddressOffset].toInt() xor 1).toByte()
    }

private fun ByteArray.withWrongTransactionId(dnsOffset: Int): ByteArray =
    copyOf().also { response ->
        response[dnsOffset + DnsTransactionHighByteOffset] =
            (response[dnsOffset + DnsTransactionHighByteOffset].toInt() xor 1).toByte()
    }

private fun ByteArray.withWrongDnsQuestion(dnsOffset: Int): ByteArray =
    copyOf().also { response ->
        response[dnsOffset + DnsHeaderBytes + DnsLabelLengthBytes] =
            (response[dnsOffset + DnsHeaderBytes + DnsLabelLengthBytes].toInt() xor 1).toByte()
    }

private fun payloadTargets(): Map<RelayUdpPayloadFamily, InetSocketAddress> =
    mapOf(
        RelayUdpPayloadFamily.Ipv4 to InetSocketAddress("203.0.113.53", 53),
        RelayUdpPayloadFamily.Ipv6 to InetSocketAddress(InetAddress.getByName("2001:db8::53"), 53),
    )

private data class UdpFixtureRequest(
    val addressType: Int,
    val payloadSize: Int,
    val transactionId: Int,
    val dnsQuestion: ByteArray,
)

private fun ByteArray.readUnsignedShort(offset: Int): Int =
    (this[offset].toUByte().toInt() shl ByteBits) or this[offset + 1].toUByte().toInt()

private fun ByteArray.dnsQuestion(dnsOffset: Int): ByteArray {
    var offset = dnsOffset + DnsHeaderBytes
    while (this[offset].toUByte().toInt() > 0) {
        offset += DnsLabelLengthBytes + this[offset].toUByte().toInt()
    }
    val questionEnd = offset + DnsRootLabelBytes + DnsQuestionTailBytes
    return copyOfRange(dnsOffset + DnsHeaderBytes, questionEnd)
}

private fun skipAddress(input: DataInputStream) {
    when (input.readUnsignedByte()) {
        1 -> input.readNBytes(4)
        3 -> input.readNBytes(input.readUnsignedByte())
        4 -> input.readNBytes(16)
        else -> error("Unsupported test SOCKS address")
    }
    input.readUnsignedShort()
}

private fun socksPayloadOffset(
    frame: ByteArray,
    length: Int,
): Int {
    val addressLength =
        when (frame[3].toInt()) {
            1 -> {
                4
            }

            3 -> {
                check(length >= 5) { "Invalid domain frame" }
                1 + frame[4].toUByte().toInt()
            }

            4 -> {
                16
            }

            else -> {
                error("Unsupported test SOCKS UDP address")
            }
        }
    return 4 + addressLength + 2
}

private const val ByteBits = 8
private const val InitialWraparoundTransactionId = 65_534
private const val MaximumTransactionId = 65_535
private const val DnsFlagsHighByteOffset = 2
private const val DnsResponseFlagHighByte = 0x80
private const val DnsTransactionHighByteOffset = 0
private const val DnsHeaderBytes = 12
private const val DnsLabelLengthBytes = 1
private const val DnsRootLabelBytes = 1
private const val DnsQuestionTailBytes = 4
private const val SocksAddressTypeOffset = 3
private const val SocksAddressOffset = 4
private const val SocksIpv4AddressType: Byte = 1
private const val DelayedLegitimateResponseMillis = 50L

// Positive-path probes return as soon as the acknowledgement arrives, so this bound only limits how
// long a stalled scheduler may delay the fixture; it never lengthens a passing run.
private const val LivenessTimeoutMillis = 5_000

// Probes that must observe a mismatching datagram wait for their full deadline. The bound also
// covers the SOCKS handshake, so it must stay well above scheduler jitter.
private const val MismatchTimeoutMillis = 1_000

// Payload ladder attempts that the fixture deliberately drops each wait for the full deadline.
private const val PayloadProbeTimeoutMillis = 1_000

// The fixture must stay up longer than any single probe deadline.
private const val FixtureIdleMillis = 10_000
private const val HangDetectionMillis = 15_000L
private val FixtureUdpTarget = InetSocketAddress("203.0.113.53", 53)
