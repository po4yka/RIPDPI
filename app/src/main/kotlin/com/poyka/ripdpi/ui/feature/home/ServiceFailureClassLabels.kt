package com.poyka.ripdpi.ui.feature.home

import com.poyka.ripdpi.R

internal val serviceFailureClassLabels =
    mapOf(
        "warp_endpoint" to R.string.routing_protection_failure_warp,
        "fingerprint_policy" to R.string.routing_protection_failure_fingerprint,
        "network_handover" to R.string.routing_protection_failure_network_change,
        "relay_compatibility" to R.string.routing_protection_failure_compatibility,
        "tunnel_establish" to R.string.routing_protection_failure_tunnel,
        "warp_provisioning" to R.string.routing_protection_failure_warp_setup,
        "native_io" to R.string.routing_protection_failure_io,
        "helper_exit" to R.string.routing_protection_failure_helper,
        "unexpected" to R.string.routing_protection_failure_unexpected,
    )
