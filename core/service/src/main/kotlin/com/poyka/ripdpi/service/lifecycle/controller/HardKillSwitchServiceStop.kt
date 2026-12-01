package com.poyka.ripdpi.service.lifecycle.controller

import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus

internal fun AndroidHardKillSwitchSnapshot.allowsServiceStop(action: String): Boolean =
    when (action) {
        notificationStopAction -> status == AndroidHardKillSwitchStatus.NOT_ENABLED
        else -> status != AndroidHardKillSwitchStatus.ENABLED
    }
