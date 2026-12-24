package com.poyka.ripdpi.data.rules

import com.poyka.ripdpi.data.RelayCloudflareTunnelModePublishLocalOrigin
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindGoogleAppsScript
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindObfs4
import com.poyka.ripdpi.data.RelayKindOff
import com.poyka.ripdpi.data.RelayKindSnowflake
import com.poyka.ripdpi.data.RelayKindTor
import com.poyka.ripdpi.data.RelayKindWebTunnel
import com.poyka.ripdpi.data.RelayProfileRecord

private const val FnvOffsetBasis: Long = -3750763034362895579L
private const val FnvPrime: Long = 0x100000001B3
private const val ByteMask: Long = 0xFF

const val MaxRuleServers: Int = 8

fun ruleTargetId(stringId: String): Long {
    var hash = FnvOffsetBasis
    for (byte in stringId.toByteArray(Charsets.UTF_8)) {
        hash = hash xor (byte.toLong() and ByteMask)
        hash *= FnvPrime
    }
    return (hash and Long.MAX_VALUE) or 1L
}

fun RelayProfileRecord.canServeRules(): Boolean =
    kind !in HelperBackedKinds &&
        !(kind == RelayKindCloudflareTunnel && cloudflareTunnelMode == RelayCloudflareTunnelModePublishLocalOrigin)

private val HelperBackedKinds =
    setOf(
        RelayKindOff,
        RelayKindNaiveProxy,
        RelayKindTor,
        RelayKindGoogleAppsScript,
        RelayKindSnowflake,
        RelayKindWebTunnel,
        RelayKindObfs4,
    )
