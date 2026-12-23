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
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmask
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmaskFragmentBytes
import com.poyka.ripdpi.ui.feature.connection.ConnectionFieldRelayFinalmaskRange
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

private fun validateHeaderCustomFinalmaskDraft(draft: ConnectionDraft): String? {
    val range = draft.relayFinalmaskRandRange
    return when {
        range.isNotBlank() && !isFinalmaskRange(range) -> "invalid_range"
        draft.relayFinalmaskHeaderHex.isBlank() && draft.relayFinalmaskTrailerHex.isBlank() -> "required"
        else -> null
    }
}

private fun validateNoiseFinalmaskDraft(draft: ConnectionDraft): String? =
    when {
        draft.relayFinalmaskRandRange.isBlank() -> "required"
        !isFinalmaskRange(draft.relayFinalmaskRandRange) -> "invalid_range"
        else -> null
    }

private const val FinalmaskRangeMaxBytes = 16 * 1024
private val FinalmaskRange = Regex("(\\d+)-(\\d+)")

private fun isFinalmaskRange(value: String): Boolean {
    val bounds =
        FinalmaskRange.matchEntire(value.trim())?.destructured?.toList()?.map {
            it.toIntOrNull()
                ?: Int.MAX_VALUE
        }
    return bounds != null && bounds[0] <= bounds[1] && bounds[1] <= FinalmaskRangeMaxBytes
}

internal fun relayFinalmaskErrorField(
    draft: ConnectionDraft,
    error: String,
): String =
    when {
        error == "invalid_range" -> {
            ConnectionFieldRelayFinalmaskRange
        }

        error == "required" && normalizeRelayFinalmaskType(draft.relayFinalmaskType) == RelayFinalmaskTypeNoise -> {
            ConnectionFieldRelayFinalmaskRange
        }

        error == "out_of_range" && fragmentPacketsValid(draft) -> {
            ConnectionFieldRelayFinalmaskFragmentBytes
        }

        else -> {
            ConnectionFieldRelayFinalmask
        }
    }

private fun fragmentPacketsValid(draft: ConnectionDraft): Boolean =
    validateIntRange(
        draft.relayFinalmaskFragmentPackets,
        relayFinalmaskFragmentPacketsMin,
        relayFinalmaskFragmentPacketsMax,
    )

private fun validateFragmentFinalmaskDraft(draft: ConnectionDraft): String? =
    if (
        !fragmentPacketsValid(draft) ||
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
