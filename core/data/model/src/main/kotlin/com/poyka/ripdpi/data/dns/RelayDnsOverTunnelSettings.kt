package com.poyka.ripdpi.data.dns

import com.poyka.ripdpi.proto.AppSettings

fun AppSettings.effectiveRelayDnsOverTunnelEnabled(): Boolean =
    !hasRelayDnsOverTunnelEnabled() || relayDnsOverTunnelEnabled
