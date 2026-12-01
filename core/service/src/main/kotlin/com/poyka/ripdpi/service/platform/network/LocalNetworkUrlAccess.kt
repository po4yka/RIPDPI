package com.poyka.ripdpi.service.platform.network

import com.poyka.ripdpi.data.network.AndroidLocalNetworkAccess
import java.net.URI

private const val HttpPort = 80

private const val HttpsPort = 443

internal suspend fun AndroidLocalNetworkAccess.requireUrl(url: String): Boolean {
    val uri = url.takeIf(String::isNotBlank)?.let(::URI)
    val host = uri?.host
    return if (host == null) {
        false
    } else {
        requireDirectEndpoint(
            host,
            uri.port.takeIf { it > 0 } ?: if (uri.scheme == "http") HttpPort else HttpsPort,
        )
    }
}
