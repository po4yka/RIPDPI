package com.poyka.ripdpi.diagnostics.model.network

enum class DnsClassification {
    CLEAN,

    POISONED,

    DIVERGENT,

    ECH_CAPABLE,

    NO_HTTPS_RR,
}
