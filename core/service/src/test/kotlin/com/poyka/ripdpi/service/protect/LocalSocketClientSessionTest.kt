package com.poyka.ripdpi.service.protect

import android.net.Credentials
import android.net.LocalSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileDescriptor
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalSocketClientSessionTest {
    @Test
    fun `only the app UID may give a descriptor to the protect server`() {
        val ownSocket = PeerLocalSocket(uid = 10_123)
        val foreignSocket = PeerLocalSocket(uid = 2_000)

        val accepted = acceptProtectSocketPeer(ownSocket, appUid = 10_123)
        assertNotNull(accepted)
        assertFalse(ownSocket.closed)
        accepted?.close()

        assertNull(acceptProtectSocketPeer(foreignSocket, appUid = 10_123))
        assertTrue(foreignSocket.closed)
    }

    @Test
    fun `silent clients expire so the next request can use a handler`() {
        val server =
            VpnProtectSocketServer(
                socketPath = "/tmp/unused-protect-deadline.sock",
                protectFailureMonitor = InMemoryVpnProtectFailureMonitor(),
                fdProtector = { false },
            )
        try {
            ServerSocket(0, 3, InetAddress.getLoopbackAddress()).use { listener ->
                assertHandlerRecovery(server, listener)
            }
        } finally {
            server.stop()
        }
    }

    private fun assertHandlerRecovery(
        server: VpnProtectSocketServer,
        listener: ServerSocket,
    ) {
        TcpClientSession(listener).use { first ->
            TcpClientSession(listener).use { second ->
                assertSilentClientsExpire(server, listener, first, second)
            }
        }
    }

    private fun assertSilentClientsExpire(
        server: VpnProtectSocketServer,
        listener: ServerSocket,
        first: TcpClientSession,
        second: TcpClientSession,
    ) {
        assertTrue(server.dispatchClientSession(first.session))
        assertTrue(server.dispatchClientSession(second.session))
        assertEquals(-1, first.client.getInputStream().read())
        assertEquals(-1, second.client.getInputStream().read())
        TcpClientSession(listener).use { next ->
            next.client.getOutputStream().write(1)
            assertTrue(server.dispatchClientSession(next.session))
            assertEquals(1, next.client.getInputStream().read())
        }
    }

    @Test
    fun `time spent queued does not use up the handshake deadline`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            TcpClientSession(listener).use { peer ->
                peer.client.getOutputStream().write(1)
                Thread.sleep(1_100L)
                assertEquals(1, peer.session.readHandshake())
            }
        }
    }
}

private class PeerLocalSocket(
    private val uid: Int,
) : LocalSocket() {
    var closed = false
        private set

    override fun getPeerCredentials() = Credentials(1, uid, uid)

    override fun shutdownInput() = Unit

    override fun close() {
        closed = true
    }
}

/** Kernel TCP I/O exercises the session deadline without claiming Android UDS behavior. */
private class TcpClientSession(
    listener: ServerSocket,
) : AutoCloseable {
    val client = Socket(listener.inetAddress, listener.localPort).apply { soTimeout = 3_000 }
    private val accepted = listener.accept()
    val session = LocalSocketClientSession(TcpBackedLocalSocket(accepted))

    override fun close() {
        session.close()
        client.close()
    }
}

private class TcpBackedLocalSocket(
    private val socket: Socket,
) : LocalSocket() {
    override fun getInputStream() = socket.getInputStream()

    override fun getOutputStream() = socket.getOutputStream()

    override fun getAncillaryFileDescriptors(): Array<FileDescriptor>? = null

    override fun setSoTimeout(timeout: Int) {
        socket.soTimeout = timeout
    }

    override fun shutdownInput() = socket.shutdownInput()

    override fun close() = socket.close()
}
