package com.poyka.ripdpi.ui.screens.status.state

import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.service.platform.network.NetworkCondition
import com.poyka.ripdpi.service.platform.network.decideNetworkCondition

internal fun resolveMainNetworkCondition(
    appStatus: AppStatus,
    evidence: NetworkPathValidationEvidence?,
): NetworkCondition {
    if (appStatus == AppStatus.Blocked) return NetworkCondition.BlockedReconnecting
    val captivePortal =
        evidence?.captureStatus == "captured" &&
            when (evidence.underlayPresent) {
                true -> evidence.underlayCaptivePortal == true
                false -> false
                null -> evidence.callingDefaultPhysicalCaptivePortal == true
            }
    val hasUsableNetwork =
        when {
            evidence?.captureStatus != "captured" -> true
            evidence.underlayPresent == false -> false
            evidence.underlayPresent == null && evidence.callingDefaultPresent == false -> false
            evidence.underlayInternet == false -> false
            captivePortal -> true
            evidence.underlayValidated == false -> false
            else -> true
        }
    return decideNetworkCondition(
        hasUsableNetwork = hasUsableNetwork,
        lifecycleBlockedOrReconnecting = appStatus == AppStatus.Reconnecting,
        captivePortalAssist = null,
        captivePortalDetected = captivePortal,
        whitelistEvidence = null,
        hasWhitelistRelayProfile = false,
        nowMillis = 0L,
    )
}
