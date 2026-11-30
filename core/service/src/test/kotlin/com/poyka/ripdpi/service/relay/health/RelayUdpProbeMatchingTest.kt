package com.poyka.ripdpi.service.relay.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class RelayUdpProbeMatchingTest {
    @Test
    fun `dns matcher accepts a case insensitive question and an NXDOMAIN response`() {
        val query = dnsQuery(FirstTransactionId)
        val response =
            query.copyOf().also {
                it[2] = 0x81.toByte()
                it[3] = 0x83.toByte()
                it[13] = 'E'.code.toByte()
            }

        assertTrue(isMatchingDnsResponse(query, response))
    }

    @Test
    fun `dns matcher rejects malformed truncated and mismatched messages`() {
        val query = dnsQuery(FirstTransactionId)
        val response = query.copyOf().also { it[2] = 0x81.toByte() }
        val wrongQuestion = response.copyOf().also { it[13] = 'z'.code.toByte() }
        val truncated = response.copyOf().also { it[2] = 0x83.toByte() }
        val missingAnswer = response.copyOf().also { it[7] = 1 }
        val wrongOpcode = response.copyOf().also { it[2] = 0x89.toByte() }
        val invalidClass = response.copyOf().also { it[it.lastIndex] = 0 }
        val wrongId = response.copyOf().also { it[0] = 0 }

        val invalidResponses =
            listOf(query, wrongQuestion, truncated, missingAnswer, wrongOpcode, invalidClass, wrongId, response + 0)
        for (invalid in invalidResponses) {
            assertFalse(isMatchingDnsResponse(query, invalid))
        }
    }

    @Test
    fun `probe socket binds to the given local address instead of the wildcard`() {
        val localAddress = InetAddress.getLoopbackAddress()

        openUdpProbeSocket(localAddress).use { socket ->
            assertEquals(localAddress, socket.localAddress)
            assertTrue(socket.localPort > 0)
        }
    }

    @Test
    fun `probe socket binds the wildcard address when the relay uses another address family`() {
        val ipv4Loopback = InetAddress.getByName("127.0.0.1")
        val ipv6Relay = InetAddress.getByName("::1")

        openUdpProbeSocket(ipv4Loopback, ipv6Relay).use { socket ->
            assertTrue(socket.localAddress.isAnyLocalAddress)
        }
    }

    @Test
    fun `payload probe discards delayed response from previous attempt`() {
        DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { relay ->
            openUdpProbeSocket(InetAddress.getLoopbackAddress()).use { client ->
                val relayAddress = relay.localSocketAddress as InetSocketAddress
                val target = InetSocketAddress("203.0.113.53", DnsPort)
                val serverFailure = AtomicReference<Throwable?>()
                val worker =
                    thread(name = "relay-udp-delayed-response") {
                        try {
                            val first = relay.receiveFrame()
                            val second = relay.receiveFrame()
                            relay.sendFrame(first.asDnsResponse(), second.source)
                            relay.sendFrame(second.bytes.asDnsResponse(), second.source)
                        } catch (failure: Throwable) {
                            serverFailure.set(failure)
                        }
                    }

                val firstAcknowledged =
                    sendDnsProbePayload(client, relayAddress, target, dnsQuery(FirstTransactionId), ShortTimeoutMillis)
                val secondAcknowledged =
                    sendDnsProbePayload(client, relayAddress, target, dnsQuery(SecondTransactionId), TestTimeoutMillis)

                worker.join(TestThreadJoinMillis)
                assertNull(serverFailure.get())
                assertFalse(firstAcknowledged)
                assertTrue(secondAcknowledged)
            }
        }
    }

    @Test
    fun `payload probe discards wrong relay and embedded target`() {
        DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { relay ->
            DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { unrelatedSender ->
                openUdpProbeSocket(InetAddress.getLoopbackAddress()).use { client ->
                    val relayAddress = relay.localSocketAddress as InetSocketAddress
                    val target = InetSocketAddress("203.0.113.53", DnsPort)
                    val serverFailure = AtomicReference<Throwable?>()
                    val worker =
                        thread(name = "relay-udp-unrelated-response") {
                            try {
                                val request = relay.receiveFrame()
                                unrelatedSender.sendFrame(request.bytes.asDnsResponse(), request.source)
                                relay.sendFrame(
                                    request.bytes.withDifferentIpv4Target().asDnsResponse(),
                                    request.source,
                                )
                                relay.sendFrame(request.bytes.asDnsResponse(), request.source)
                            } catch (failure: Throwable) {
                                serverFailure.set(failure)
                            }
                        }

                    val acknowledged =
                        sendDnsProbePayload(
                            client,
                            relayAddress,
                            target,
                            dnsQuery(FirstTransactionId),
                            TestTimeoutMillis,
                        )

                    worker.join(TestThreadJoinMillis)
                    assertNull(serverFailure.get())
                    assertTrue(acknowledged)
                }
            }
        }
    }

    @Test
    fun `payload probe rejects matching response from wrong relay`() {
        DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { relay ->
            DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { unrelatedSender ->
                openUdpProbeSocket(InetAddress.getLoopbackAddress()).use { client ->
                    val serverFailure = AtomicReference<Throwable?>()
                    val worker =
                        thread(name = "relay-udp-wrong-relay-only") {
                            try {
                                val request = relay.receiveFrame()
                                unrelatedSender.sendFrame(request.bytes.asDnsResponse(), request.source)
                            } catch (failure: Throwable) {
                                serverFailure.set(failure)
                            }
                        }

                    val acknowledged =
                        sendDnsProbePayload(
                            client,
                            relay.localSocketAddress as InetSocketAddress,
                            InetSocketAddress("203.0.113.53", DnsPort),
                            dnsQuery(FirstTransactionId),
                            ShortTimeoutMillis,
                        )

                    worker.join(TestThreadJoinMillis)
                    assertNull(serverFailure.get())
                    assertFalse(acknowledged)
                }
            }
        }
    }

    @Test
    fun `payload probe rejects continuous wrong targets at absolute deadline`() {
        DatagramSocket(InetSocketAddress(InetAddress.getLoopbackAddress(), 0)).use { relay ->
            openUdpProbeSocket(InetAddress.getLoopbackAddress()).use { client ->
                val serverFailure = AtomicReference<Throwable?>()
                val stopStreaming = AtomicBoolean(false)
                val worker =
                    thread(name = "relay-udp-wrong-target-stream") {
                        try {
                            val request = relay.receiveFrame()
                            while (!stopStreaming.get()) {
                                relay.sendFrame(
                                    request.bytes.withDifferentIpv4Target().asDnsResponse(),
                                    request.source,
                                )
                                Thread.sleep(1)
                            }
                        } catch (failure: Throwable) {
                            serverFailure.set(failure)
                        }
                    }

                // The relay sends wrong-target datagrams until the probe returns, so the call can
                // only finish if the deadline is absolute. The get() bound only detects a hang.
                val acknowledged =
                    try {
                        CompletableFuture
                            .supplyAsync {
                                sendDnsProbePayload(
                                    client,
                                    relay.localSocketAddress as InetSocketAddress,
                                    InetSocketAddress("203.0.113.53", DnsPort),
                                    dnsQuery(FirstTransactionId),
                                    ShortTimeoutMillis,
                                )
                            }.get(HangDetectionMillis, TimeUnit.MILLISECONDS)
                    } finally {
                        stopStreaming.set(true)
                    }

                worker.join(TestThreadJoinMillis)
                assertNull(serverFailure.get())
                assertFalse(acknowledged)
            }
        }
    }

    @Test
    fun `payload probe preserves interrupted IO from send and receive`() {
        val relay = InetSocketAddress(InetAddress.getLoopbackAddress(), DnsPort)
        val target = InetSocketAddress("203.0.113.53", DnsPort)
        listOf(
            ThrowingDatagramSocket(sendFailure = InterruptedIOException("send interrupted")),
            ThrowingDatagramSocket(receiveFailure = InterruptedIOException("receive interrupted")),
        ).forEach { socket ->
            socket.use {
                val failure =
                    assertThrows(InterruptedIOException::class.java) {
                        sendDnsProbePayload(
                            socket,
                            relay,
                            target,
                            dnsQuery(FirstTransactionId),
                            TestTimeoutMillis,
                        )
                    }
                assertTrue(failure.message?.endsWith("interrupted") == true)
            }
        }
    }

    @Test
    fun `payload probe converts ordinary datagram IO to no acknowledgement`() {
        ThrowingDatagramSocket(sendFailure = IOException("expected send failure")).use { socket ->
            assertFalse(
                sendDnsProbePayload(
                    socket,
                    InetSocketAddress(InetAddress.getLoopbackAddress(), DnsPort),
                    InetSocketAddress("203.0.113.53", DnsPort),
                    dnsQuery(FirstTransactionId),
                    TestTimeoutMillis,
                ),
            )
        }
    }
}

private class ThrowingDatagramSocket(
    private val sendFailure: IOException? = null,
    private val receiveFailure: IOException? = null,
) : DatagramSocket() {
    override fun send(packet: DatagramPacket) {
        sendFailure?.let { throw it }
    }

    override fun receive(packet: DatagramPacket) {
        receiveFailure?.let { throw it }
        error("Receive failure was not configured")
    }
}

private data class ReceivedDatagram(
    val bytes: ByteArray,
    val source: InetSocketAddress,
) {
    fun asDnsResponse(): ByteArray = bytes.asDnsResponse()
}

private fun DatagramSocket.receiveFrame(): ReceivedDatagram {
    val packet = DatagramPacket(ByteArray(MaxTestDatagramBytes), MaxTestDatagramBytes)
    receive(packet)
    return ReceivedDatagram(
        bytes = packet.data.copyOf(packet.length),
        source = packet.socketAddress as InetSocketAddress,
    )
}

private fun DatagramSocket.sendFrame(
    bytes: ByteArray,
    target: InetSocketAddress,
) {
    send(DatagramPacket(bytes, bytes.size, target))
}

private fun ByteArray.asDnsResponse(): ByteArray =
    copyOf().also { response ->
        val dnsOffset = socksPayloadOffset(response)
        response[dnsOffset + DnsFlagsHighByteOffset] =
            (response[dnsOffset + DnsFlagsHighByteOffset].toInt() or DnsResponseFlagHighByte).toByte()
    }

private fun ByteArray.withDifferentIpv4Target(): ByteArray =
    copyOf().also { response ->
        check(response[SocksAddressTypeOffset] == SocksIpv4AddressType)
        response[SocksAddressOffset] = DifferentIpv4FirstOctet
    }

private fun dnsQuery(transactionId: Int): ByteArray =
    "000001000001000000000000076578616d706c6503636f6d0000010001"
        .chunked(2)
        .map { it.toInt(16).toByte() }
        .toByteArray()
        .also { query ->
            query[DnsTransactionHighByteOffset] = (transactionId ushr ByteBits).toByte()
            query[DnsTransactionLowByteOffset] = transactionId.toByte()
        }

private fun socksPayloadOffset(frame: ByteArray): Int {
    check(frame[SocksAddressTypeOffset] == SocksIpv4AddressType)
    return SocksAddressOffset + Ipv4AddressBytes + SocksPortBytes
}

private const val DnsPort = 53
private const val FirstTransactionId = 0x1234
private const val SecondTransactionId = 0x5678
private const val ShortTimeoutMillis = 50

// Positive-path probes return as soon as the acknowledgement arrives; the bound is liveness only.
private const val TestTimeoutMillis = 5_000
private const val HangDetectionMillis = 15_000L
private const val TestThreadJoinMillis = 1_000L
private const val MaxTestDatagramBytes = 4_096
private const val DnsTransactionHighByteOffset = 0
private const val DnsTransactionLowByteOffset = 1
private const val DnsFlagsHighByteOffset = 2
private const val DnsResponseFlagHighByte = 0x80
private const val SocksAddressTypeOffset = 3
private const val SocksAddressOffset = 4
private const val SocksPortBytes = 2
private const val Ipv4AddressBytes = 4
private const val ByteBits = 8
private const val SocksIpv4AddressType: Byte = 1
private const val DifferentIpv4FirstOctet: Byte = 198.toByte()
