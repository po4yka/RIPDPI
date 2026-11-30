package com.poyka.ripdpi.service.provider.warp.enrollment

import java.net.InetSocketAddress
import java.net.Proxy

data class WarpBootstrapProxyConfig(
    val host: String,
    val port: Int,
) {
    fun asOkHttpProxy(): Proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port))
}

interface WarpBootstrapProxyRunner {
    suspend fun <T> withBootstrapProxy(block: suspend (WarpBootstrapProxyConfig?) -> T): T
}
