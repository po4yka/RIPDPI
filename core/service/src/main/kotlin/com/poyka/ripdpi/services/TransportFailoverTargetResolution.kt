package com.poyka.ripdpi.services

import com.poyka.ripdpi.core.awgConfigOrNull
import com.poyka.ripdpi.core.relayConfigOrNull

internal fun ConnectionPolicyResolution.transportFailoverTargetOrNull(): TransportFailoverTarget? =
    proxyPreferences.awgConfigOrNull()?.let { awg ->
        TransportFailoverTarget(
            transportKind = TransportKindAmneziaWg,
            profileId = awg.profileId,
        )
    } ?: proxyPreferences.relayConfigOrNull()?.let { relay ->
        TransportFailoverTarget(
            transportKind = relay.kind,
            profileId = relay.profileId,
        )
    }
