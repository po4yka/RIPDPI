package com.poyka.ripdpi.service.routing.destination

import com.poyka.ripdpi.core.routing.DestinationRoutingPolicy

internal val EmptyDestinationRoutingPolicySource =
    DestinationRoutingPolicySource {
        DestinationRoutingPolicySnapshot.Available(DestinationRoutingPolicy(canonicalDigest = ""))
    }
