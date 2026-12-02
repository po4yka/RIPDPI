package com.poyka.ripdpi.ui.feature.connection.relay

import com.poyka.ripdpi.data.RelayFinalmaskTypeFragment
import com.poyka.ripdpi.data.RelayFinalmaskTypeHeaderCustom
import com.poyka.ripdpi.data.RelayFinalmaskTypeNoise
import com.poyka.ripdpi.data.RelayFinalmaskTypeOff
import com.poyka.ripdpi.data.RelayFinalmaskTypeSudoku
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindShadowsocks
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.normalizeRelayFinalmaskType
import com.poyka.ripdpi.data.relay.isShadowsocks2022Method
import com.poyka.ripdpi.ui.components.inputs.validateIntRange
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentBytesMax
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentBytesMin
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentPacketsMax
import com.poyka.ripdpi.ui.feature.connection.relayFinalmaskFragmentPacketsMin

// A settings-only draft has no credentials; a blank method keeps the kind-level answer for SS2022 profiles.
internal fun ConnectionDraft.supportsUdpRelay(): Boolean =
    relayKind.supportsRelayUdpMode() &&
        (
            relayKind != RelayKindShadowsocks ||
                relayShadowsocksMethod.isBlank() ||
                isShadowsocks2022Method(relayShadowsocksMethod)
        )

internal fun ConnectionDraft.supportsFinalmask(): Boolean =
    when (relayKind) {
        RelayKindCloudflareTunnel -> true
        RelayKindVless, RelayKindVlessReality -> relayVlessTransport == RelayVlessTransportXhttp
        else -> false
    }

@Suppress("ReturnCount")
internal fun validateRelayFinalmaskDraft(draft: ConnectionDraft): String? {
    val finalmaskType = normalizeRelayFinalmaskType(draft.relayFinalmaskType)
    if (finalmaskType == RelayFinalmaskTypeOff) {
        return null
    }
    if (!draft.supportsFinalmask()) {
        return "unsupported"
    }
    // The Cloudflare edge terminates the masked TLS and cannot remove a mask; native accepts only fragment.
    if (draft.relayKind == RelayKindCloudflareTunnel && finalmaskType != RelayFinalmaskTypeFragment) {
        return "unsupported"
    }
    return when (finalmaskType) {
        RelayFinalmaskTypeHeaderCustom -> validateHeaderCustomFinalmaskDraft(draft)
        RelayFinalmaskTypeNoise -> validateNoiseFinalmaskDraft(draft)
        RelayFinalmaskTypeSudoku -> if (draft.relayFinalmaskSudokuSeed.isBlank()) "required" else null
        RelayFinalmaskTypeFragment -> validateFragmentFinalmaskDraft(draft)
        else -> "unsupported"
    }
}

private fun validateHeaderCustomFinalmaskDraft(draft: ConnectionDraft): String? =
    when {
        draft.relayFinalmaskRandRange.isNotBlank() &&
            !draft.relayFinalmaskRandRange.matches(Regex("\\d+-\\d+")) -> "invalid_range"

        draft.relayFinalmaskHeaderHex.isBlank() && draft.relayFinalmaskTrailerHex.isBlank() -> "required"

        else -> null
    }

private fun validateNoiseFinalmaskDraft(draft: ConnectionDraft): String? =
    when {
        draft.relayFinalmaskRandRange.isBlank() -> {
            "required"
        }

        !draft.relayFinalmaskRandRange.matches(Regex("\\d+-\\d+")) -> {
            "invalid_range"
        }

        else -> {
            val (min, max) =
                draft.relayFinalmaskRandRange
                    .split('-', limit = 2)
                    .mapNotNull { it.toIntOrNull() }
                    .let { values ->
                        if (values.size == 2) values[0] to values[1] else return "invalid_range"
                    }
            if (min > max) "invalid_range" else null
        }
    }

private fun validateFragmentFinalmaskDraft(draft: ConnectionDraft): String? =
    if (
        !validateIntRange(
            draft.relayFinalmaskFragmentPackets,
            relayFinalmaskFragmentPacketsMin,
            relayFinalmaskFragmentPacketsMax,
        ) ||
        !validateIntRange(
            draft.relayFinalmaskFragmentMinBytes,
            relayFinalmaskFragmentBytesMin,
            relayFinalmaskFragmentBytesMax,
        ) ||
        !validateIntRange(
            draft.relayFinalmaskFragmentMaxBytes,
            relayFinalmaskFragmentBytesMin,
            relayFinalmaskFragmentBytesMax,
        )
    ) {
        "out_of_range"
    } else {
        null
    }
