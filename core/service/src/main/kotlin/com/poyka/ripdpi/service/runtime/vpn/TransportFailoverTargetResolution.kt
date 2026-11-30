package com.poyka.ripdpi.service.runtime.vpn

import com.poyka.ripdpi.core.awgConfigOrNull
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import com.poyka.ripdpi.service.relay.model.TransportKindAmneziaWg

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
