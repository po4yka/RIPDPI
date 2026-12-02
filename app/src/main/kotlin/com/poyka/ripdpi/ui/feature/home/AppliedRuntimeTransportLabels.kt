package com.poyka.ripdpi.ui.feature.home

internal fun String?.confirmedTransportLabel(): String? =
    when (this) {
        "tcp", "reality_tcp" -> "TCP"
        "udp" -> "UDP"
        "quic" -> "QUIC"
        "grpc" -> "gRPC"
        "ws", "websocket" -> "WebSocket"
        "wireguard" -> "WireGuard"
        else -> null
    }
