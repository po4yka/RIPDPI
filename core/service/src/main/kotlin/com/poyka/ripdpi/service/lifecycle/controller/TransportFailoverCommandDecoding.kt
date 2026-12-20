package com.poyka.ripdpi.service.lifecycle.controller

import android.content.Intent
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget

internal data class DecodedTransportFailoverCommand(
    val requestId: Long?,
    val target: TransportFailoverTarget?,
)

internal fun Intent?.decodeTransportFailoverCommand(): DecodedTransportFailoverCommand {
    val requestId =
        runCatching {
            this
                ?.takeIf { it.hasExtra(transportFailoverRequestIdExtra) }
                ?.getLongExtra(transportFailoverRequestIdExtra, 0L)
                ?.takeIf { it > 0L }
        }.getOrNull()
    val transportKind =
        runCatching { this?.getStringExtra(transportFailoverTargetKindExtra) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    val profileId =
        runCatching { this?.getStringExtra(transportFailoverTargetProfileIdExtra) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    val target =
        if (transportKind != null && profileId != null) {
            TransportFailoverTarget(transportKind, profileId)
        } else {
            null
        }
    return DecodedTransportFailoverCommand(requestId, target)
}

interface ServiceTransportMaintenance {
    fun restartVpnForTransportFailover(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        reference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
    ): ServiceStartResult

    fun refreshHardKillSwitchState() = Unit
}

interface VpnTransportActivationController {
    fun startVpnTransport(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
    ): ServiceStartResult
}
