package com.poyka.ripdpi.service.relay.model

import com.poyka.ripdpi.data.RelayKindObfs4
import com.poyka.ripdpi.data.RelayKindSnowflake
import com.poyka.ripdpi.data.RelayKindWebTunnel

internal fun Map<String, Boolean>.isEnabled(flagId: String): Boolean = this[flagId] == true

internal fun isPluggableTransportRelay(kind: String): Boolean =
    kind == RelayKindSnowflake ||
        kind == RelayKindWebTunnel ||
        kind == RelayKindObfs4
