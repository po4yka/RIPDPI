package com.poyka.ripdpi.activities

import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.service.platform.network.NetworkCondition
import com.poyka.ripdpi.service.platform.network.decideNetworkCondition

internal fun resolveMainNetworkCondition(
    appStatus: AppStatus,
    evidence: NetworkPathValidationEvidence?,
): NetworkCondition {
    val hasUsableNetwork =
        when {
            evidence?.captureStatus != "captured" -> true
            evidence.underlayPresent == false -> false
            evidence.underlayPresent == null && evidence.callingDefaultPresent == false -> false
            evidence.underlayInternet == false -> false
            evidence.underlayValidated == false -> false
            evidence.underlayCaptivePortal == true -> false
            else -> true
        }
    return decideNetworkCondition(
        hasUsableNetwork = hasUsableNetwork,
        lifecycleBlockedOrReconnecting = appStatus == AppStatus.Reconnecting,
        captivePortalAssist = null,
        whitelistEvidence = null,
        hasWhitelistRelayProfile = false,
        nowMillis = 0L,
    )
}
