package com.poyka.ripdpi.service.provider.warp.enrollment

internal class PassthroughWarpBootstrapProxyRunner : WarpBootstrapProxyRunner {
    override suspend fun <T> withBootstrapProxy(block: suspend (WarpBootstrapProxyConfig?) -> T): T = block(null)
}
