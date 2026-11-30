package com.poyka.ripdpi.services

internal fun AndroidHardKillSwitchSnapshot.allowsServiceStop(action: String): Boolean =
    when (action) {
        // A notification is not the only way to recover on platforms where the
        // public VpnService lockdown flags are unavailable, so fail closed here.
        notificationStopAction -> status == AndroidHardKillSwitchStatus.NOT_ENABLED

        else -> status != AndroidHardKillSwitchStatus.ENABLED
    }
