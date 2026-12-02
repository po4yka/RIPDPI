package com.poyka.ripdpi.ui.feature.connection.config

internal enum class TransportRemediationKind {
    OWNED_STACK_ACTION,
    BROWSER_FALLBACK,
    QUIC_FALLBACK,
    DOMESTIC_DIRECT_RELAY_FOREIGN,
    NO_RELIABLE_RELAY_HINT,
}
