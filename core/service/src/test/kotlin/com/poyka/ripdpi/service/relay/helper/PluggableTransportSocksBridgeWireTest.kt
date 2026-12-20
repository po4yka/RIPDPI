package com.poyka.ripdpi.service.relay.helper

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.runtime.LocalSocks5Client
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PluggableTransportSocksBridgeWireTest {
    private val credentials = LocalSocksCredentials("local-user", "local-pass")
    // -------------------------------------------------------------------------
    // parseManagedClientListenerLine
    // -------------------------------------------------------------------------

    @Test
    fun `closing bridge ends a handshake and prevents restart`() {
        val port = ServerSocket(0).use { it.localPort }
        val bridge =
            ManagedClientSocksBridge(
                "127.0.0.1",
                port,
                InetSocketAddress("127.0.0.1", 9),
                ManagedClientSocksBridgeSpec("obfs4", "192.0.2.1", 443, ""),
                credentials,
            )
        try {
            bridge.start()
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                socket.getOutputStream().write(byteArrayOf(5, 1, 2))
                val reply = ByteArray(2)
                DataInputStream(socket.getInputStream()).readFully(reply)
                assertArrayEquals(byteArrayOf(5, 2), reply)
                bridge.close()
                assertEquals(-1, socket.getInputStream().read())
            }
            org.junit.Assert.assertThrows(IllegalStateException::class.java) { bridge.start() }
        } finally {
            bridge.close()
        }
    }

    @Test
    fun `managed listener requires numeric loopback and valid port`() {
        listOf("192.0.2.1:1234", "localhost:1234", "127.0.0.1:0", "127.0.0.1:65536").forEach {
            assertNull(parseManagedClientListenerLine("CMETHOD obfs4 socks5 $it", "obfs4"))
        }
        assertEquals(
            InetSocketAddress("::1", 1234),
            parseManagedClientListenerLine("CMETHOD obfs4 socks5 [::1]:1234", "obfs4"),
        )
    }

    @Test
    fun `parseManagedClientListenerLine returns address for well-formed webtunnel line`() {
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks5 127.0.0.1:43123", "webtunnel")
        assertEquals(InetSocketAddress("127.0.0.1", 43123), result)
    }

    @Test
    fun `parseManagedClientListenerLine returns null when method name does not match`() {
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks5 127.0.0.1:43123", "obfs4")
        assertNull(result)
    }

    @Test
    fun `parseManagedClientListenerLine returns null when protocol is not socks5`() {
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks4 127.0.0.1:43123", "webtunnel")
        assertNull(result)
    }

    @Test
    fun `parseManagedClientListenerLine returns null when field count is wrong (extra token)`() {
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks5 127.0.0.1:43123 extra", "webtunnel")
        assertNull(result)
    }

    @Test
    fun `parseManagedClientListenerLine returns null when field count is wrong (missing token)`() {
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks5", "webtunnel")
        assertNull(result)
    }

    @Test
    fun `parseManagedClientListenerLine returns null when address field has no colon`() {
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks5 127.0.0.143123", "webtunnel")
        assertNull(result)
    }

    @Test
    fun `parseManagedClientListenerLine returns null when colon is at the end of address field`() {
        // delimiter == lastIndex → guard fires → null
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks5 127.0.0.1:", "webtunnel")
        assertNull(result)
    }

    @Test
    fun `parseManagedClientListenerLine returns null when port is non-numeric`() {
        val result = parseManagedClientListenerLine("CMETHOD webtunnel socks5 127.0.0.1:notaport", "webtunnel")
        assertNull(result)
    }

    // -------------------------------------------------------------------------
    // splitPtAuthArgs
    // -------------------------------------------------------------------------

    @Test
    fun `splitPtAuthArgs empty string produces empty first segment and null-byte second`() {
        val (first, second) = splitPtAuthArgs("")
        assertArrayEquals(byteArrayOf(), first)
        assertArrayEquals(byteArrayOf(0x00), second)
    }

    @Test
    fun `splitPtAuthArgs exactly 255 bytes stays in first segment with null-byte second`() {
        val input = "A".repeat(255)
        val (first, second) = splitPtAuthArgs(input)
        assertArrayEquals(input.toByteArray(Charsets.UTF_8), first)
        assertArrayEquals(byteArrayOf(0x00), second)
    }

    @Test
    fun `splitPtAuthArgs 256 bytes splits into 255 plus 1`() {
        val input = "B".repeat(256)
        val bytes = input.toByteArray(Charsets.UTF_8)
        val (first, second) = splitPtAuthArgs(input)
        assertArrayEquals(bytes.copyOfRange(0, 255), first)
        assertArrayEquals(bytes.copyOfRange(255, 256), second)
    }

    @Test
    fun `splitPtAuthArgs exactly 510 bytes splits into 255 plus 255`() {
        val input = "C".repeat(510)
        val bytes = input.toByteArray(Charsets.UTF_8)
        val (first, second) = splitPtAuthArgs(input)
        assertArrayEquals(bytes.copyOfRange(0, 255), first)
        assertArrayEquals(bytes.copyOfRange(255, 510), second)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `splitPtAuthArgs 511 bytes throws IllegalArgumentException`() {
        splitPtAuthArgs("D".repeat(511))
    }

    @Test
    fun `splitPtAuthArgs byte-based split works correctly for multi-byte UTF-8 chars`() {
        // é is a 2-byte UTF-8 sequence (0xC3 0xA9), so 128 × é = 256 bytes but 128 chars
        val input = "é".repeat(128)
        val bytes = input.toByteArray(Charsets.UTF_8)
        assertEquals(256, bytes.size) // sanity: byte count ≠ char count
        val (first, second) = splitPtAuthArgs(input)
        assertArrayEquals(bytes.copyOfRange(0, 255), first)
        assertArrayEquals(bytes.copyOfRange(255, 256), second)
    }

    // -------------------------------------------------------------------------
    // encodeManagedClientSocksConnectRequest
    // -------------------------------------------------------------------------

    @Test
    fun `encodeManagedClientSocksConnectRequest domain host produces correct byte sequence`() {
        // Use a single-label hostname (no dots) so Robolectric's InetAddresses shadow cannot
        // misclassify it as a numeric address. The domain code path (ATYP=0x03) is exercised
        // whenever parseNumericAddressOrNull returns null — guaranteed here because parseIpv4Literal
        // requires exactly 4 dot-separated octets, and InetAddresses.isNumericAddress on a
        // non-numeric string returns false on both real Android and Robolectric.
        // Port 443 = 0x01BB
        val host = "example-host"
        val domainBytes = host.toByteArray(Charsets.UTF_8)
        val expected =
            byteArrayOf(
                0x05,
                0x01,
                0x00, // VER, CMD=CONNECT, RSV
                0x03, // ATYP=DOMAIN
                domainBytes.size.toByte(), // domain length (13 = 0x0D)
                *domainBytes, // domain bytes
                0x01,
                0xBB.toByte(), // port 443
            )
        assertArrayEquals(expected, encodeManagedClientSocksConnectRequest(host, 443))
    }

    @Test
    fun `encodeManagedClientSocksConnectRequest IPv4 literal produces correct byte sequence`() {
        // 127.0.0.1, port 1080 = 0x0438
        val expected =
            byteArrayOf(
                0x05,
                0x01,
                0x00, // VER, CMD=CONNECT, RSV
                0x01, // ATYP=IPv4
                127.toByte(),
                0,
                0,
                1, // address bytes
                0x04,
                0x38, // port 1080
            )
        assertArrayEquals(expected, encodeManagedClientSocksConnectRequest("127.0.0.1", 1080))
    }

    @Test
    fun `encodeManagedClientSocksConnectRequest IPv6 loopback produces correct byte sequence`() {
        // ::1 = 16 bytes with last byte = 1, port 443 = 0x01BB
        val expected =
            byteArrayOf(
                0x05,
                0x01,
                0x00, // VER, CMD=CONNECT, RSV
                0x04, // ATYP=IPv6
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                1, // ::1
                0x01,
                0xBB.toByte(), // port 443
            )
        assertArrayEquals(expected, encodeManagedClientSocksConnectRequest("::1", 443))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `encodeManagedClientSocksConnectRequest port 0 throws IllegalArgumentException`() {
        encodeManagedClientSocksConnectRequest("example.com", 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `encodeManagedClientSocksConnectRequest port 65536 throws IllegalArgumentException`() {
        encodeManagedClientSocksConnectRequest("example.com", 65536)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `encodeManagedClientSocksConnectRequest domain host longer than 255 bytes throws IllegalArgumentException`() {
        // 256 ASCII chars = 256 UTF-8 bytes → exceeds limit
        encodeManagedClientSocksConnectRequest("a".repeat(256), 443)
    }

    @Test
    fun `malformed client handshake ends only its own client thread`() {
        val uncaught = AtomicReference<Throwable?>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught.set(error) }
        val port = ServerSocket(0).use { it.localPort }
        val bridge =
            ManagedClientSocksBridge(
                credentials = credentials,
                listenHost = "127.0.0.1",
                listenPort = port,
                upstreamListener = InetSocketAddress("127.0.0.1", 9),
                bridgeSpec = ManagedClientSocksBridgeSpec("obfs4", "192.0.2.1", 443, ""),
            )
        try {
            bridge.start()
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                socket.getOutputStream().write(0x04) // SOCKS4 version byte: rejected
                assertEquals(-1, socket.getInputStream().read())
            }
            // A second client still gets the SOCKS5 greeting, so the bridge survived.
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                socket.getOutputStream().write(byteArrayOf(0x05, 0x01, 0x02))
                val reply = ByteArray(2)
                DataInputStream(socket.getInputStream()).readFully(reply)
                assertArrayEquals(byteArrayOf(0x05, 0x02), reply)
            }
        } finally {
            bridge.close()
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
        assertNull("client failure must not reach the process handler", uncaught.get())
    }

    @Test
    fun `slow PT connect reply and idle relayed flow survive past the handshake timeout`() {
        val idleMillis = 6_000L
        ServerSocket(0).use { fakePt ->
            val ptThread =
                Thread {
                    fakePt.accept().use { pt ->
                        val input = DataInputStream(pt.getInputStream())
                        val output = pt.getOutputStream()
                        input.readFully(ByteArray(3)) // greeting: VER, NMETHODS=1, NO-AUTH
                        output.write(byteArrayOf(0x05, 0x00))
                        val target = ByteArray(10)
                        input.readFully(target)
                        assertArrayEquals(
                            byteArrayOf(5, 1, 0, 1, 192.toByte(), 0, 2, 1, 1, 187.toByte()),
                            target,
                        )
                        Thread.sleep(idleMillis) // a slow bridge dial before the reply
                        output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                        output.flush()
                        Thread.sleep(idleMillis) // relayed flow idles before the server answers
                        output.write("pong".toByteArray())
                        output.flush()
                        input.read()
                    }
                }.apply {
                    isDaemon = true
                    start()
                }
            val port = ServerSocket(0).use { it.localPort }
            val bridge =
                ManagedClientSocksBridge(
                    credentials = credentials,
                    listenHost = "127.0.0.1",
                    listenPort = port,
                    upstreamListener = InetSocketAddress("127.0.0.1", fakePt.localPort),
                    bridgeSpec = ManagedClientSocksBridgeSpec("obfs4", "192.0.2.1", 443, ""),
                )
            try {
                bridge.start()
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 30_000
                    val input = DataInputStream(socket.getInputStream())
                    val output = socket.getOutputStream()
                    LocalSocks5Client.authenticate(input, output, credentials)
                    output.write(byteArrayOf(0x05, 0x01, 0x00, 0x01, 198.toByte(), 51, 100, 2, 0, 80))
                    val reply = ByteArray(10)
                    input.readFully(reply)
                    assertEquals("CONNECT reply code", 0x00, reply[1].toInt())
                    val payload = ByteArray(4)
                    input.readFully(payload)
                    assertEquals("pong", String(payload))
                }
            } finally {
                bridge.close()
                ptThread.join(1_000)
            }
        }
    }
}
