package com.poyka.ripdpi.service.runtime.policy

import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.data.toRelaySettingsModel
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution

internal fun ConnectionPolicyResolution.rejectCommandLineWithServer() {
    val hasServer =
        settings.toRelaySettingsModel().enabled ||
            settings.warpEnabled ||
            requestedConfiguration.selection.selectorGroupId != null
    if (proxyPreferences is RipDpiProxyCmdPreferences && hasServer) {
        throw ServiceStartupRejectedException(
            FailureReason.RelayConfigRejected(
                "Command line settings cannot use the selected server. Turn off command line settings or the server.",
            ),
        )
    }
}
