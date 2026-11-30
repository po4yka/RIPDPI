package com.poyka.ripdpi.service.vpn.tunnel

import android.os.ParcelFileDescriptor

interface VpnTunnelSession {
    val tunFd: Int

    fun close()
}

internal class ParcelFileDescriptorVpnTunnelSession(
    private val descriptor: ParcelFileDescriptor,
) : VpnTunnelSession {
    override val tunFd: Int
        get() = descriptor.fd

    override fun close() {
        descriptor.close()
    }
}
