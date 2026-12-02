package com.poyka.ripdpi.ui.feature.connection.config

internal enum class TransportRemediationKind {
    OWNED_STACK_ACTION,
    BROWSER_FALLBACK,
    QUIC_FALLBACK,
    DOMESTIC_DIRECT_RELAY_FOREIGN,
    NO_RELIABLE_RELAY_HINT,
}

internal fun TransportRemediationKind.toRelayPresetReason(): String =
    when (this) {
        TransportRemediationKind.OWNED_STACK_ACTION -> {
            "Direct-mode diagnostics report owned-stack only is viable on this network. " +
                "The suggested preset is a remediation hint pending an owned-stack switch."
        }

        TransportRemediationKind.BROWSER_FALLBACK -> {
            "Direct-mode diagnostics flagged transparent-TLS interference on this network. " +
                "Use the suggested preset to favour a browser-camouflage relay path."
        }

        TransportRemediationKind.QUIC_FALLBACK -> {
            "Direct-mode diagnostics report TCP-only direct paths on this network. " +
                "Use the suggested preset to favour a QUIC-capable relay path."
        }

        TransportRemediationKind.DOMESTIC_DIRECT_RELAY_FOREIGN -> {
            "Direct-mode diagnostics report foreign-destination IP blocking on this network. " +
                "Use the suggested preset to route foreign-destination traffic via a domestic-egress relay."
        }

        TransportRemediationKind.NO_RELIABLE_RELAY_HINT -> {
            "Direct-mode diagnostics report no reliable transparent direct path yet. " +
                "Use the suggested preset until further evidence narrows the relay choice."
        }
    }
