package com.poyka.ripdpi.ui.feature.connection.runtime

import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectFailure

internal fun RunningReconnectFailure.message(strings: StringResolver): String = strings.getString(messageResource())

internal fun RunningReconnectFailure.messageResource(): Int =
    when (this) {
        RunningReconnectFailure.PermissionRequired -> R.string.runtime_config_permission
        RunningReconnectFailure.Lockdown -> R.string.runtime_config_lockdown
        RunningReconnectFailure.LockdownUnknown -> R.string.runtime_config_lockdown_unknown
        RunningReconnectFailure.StopTimedOut -> R.string.runtime_config_stop_timeout
        RunningReconnectFailure.Superseded -> R.string.runtime_config_superseded
        else -> R.string.runtime_config_start_failed
    }
