package com.poyka.ripdpi.service.check.tlsfallback

import java.net.InetAddress
import javax.net.ssl.SSLContext

suspend fun measureLoopbackTls(
    port: Int,
    serverName: String,
    newContext: () -> SSLContext,
): TlsFallbackReport =
    TlsFallbackExperiment(newContext).measure(InetAddress.getByName("127.0.0.1"), port, serverName) {}
