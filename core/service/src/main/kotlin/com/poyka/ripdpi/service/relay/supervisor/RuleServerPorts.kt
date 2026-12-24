package com.poyka.ripdpi.service.relay.supervisor

import com.poyka.ripdpi.core.routing.DestinationRoutingUpstream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

private const val LoopbackNetwork: Byte = 127

internal class RuleServerPorts {
    private val stoppedServers = mutableSetOf<Long>()
    private val usedPorts = mutableMapOf<Long, Int>()
    private val heldPorts = mutableListOf<ServerSocket>()
    private var released = false

    @Synchronized
    fun handToProxy(upstreams: List<DestinationRoutingUpstream>): List<DestinationRoutingUpstream> =
        upstreams.filter { it.id !in stoppedServers }.onEach { usedPorts[it.id] = it.port }

    @Synchronized
    fun tryHoldAfterStop(id: Long): Boolean {
        stoppedServers += id
        val port = usedPorts[id]
        return port == null || released || hold(port)
    }

    private fun hold(port: Int): Boolean =
        runCatching { ServerSocket(port, 0, InetAddress.getByAddress(byteArrayOf(LoopbackNetwork, 0, 0, 1))) }
            .onSuccess { socket ->
                heldPorts += socket
                thread(name = "ripdpi-held-port", isDaemon = true) {
                    runCatching { while (true) socket.accept().close() }
                }
            }.isSuccess

    @Synchronized
    fun release() {
        released = true
        heldPorts.forEach(ServerSocket::close)
        heldPorts.clear()
    }
}
