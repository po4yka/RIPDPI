package com.poyka.ripdpi.service.lifecycle.controller

import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus

internal fun AndroidHardKillSwitchSnapshot.allowsServiceStop(action: String): Boolean =
    when (action) {
        // A notification is not the only way to recover on platforms where the
        // public VpnService lockdown flags are unavailable, so fail closed here.
        notificationStopAction -> status == AndroidHardKillSwitchStatus.NOT_ENABLED

        else -> status != AndroidHardKillSwitchStatus.ENABLED
    }
