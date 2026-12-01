package com.poyka.ripdpi.activities

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationPendingStatus
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectFailure
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectState
import com.poyka.ripdpi.ui.screens.status.confirmedRuntimeSummary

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

internal fun buildAppliedConfigurationUiState(
    inputs: MainUiInputs,
    strings: StringResolver,
): StatusAppliedConfigurationUiState {
    val (status, mode) = inputs.statusAndMode
    val application = inputs.applications[mode] ?: RuntimeConfigurationApplication.Unknown
    val reconnecting =
        inputs.reconnectState is RunningReconnectState.Stopping ||
            inputs.reconnectState is RunningReconnectState.Starting
    val confirmed =
        when (application) {
            is RuntimeConfigurationApplication.Applied -> application.configuration
            is RuntimeConfigurationApplication.Applying -> application.previous
            is RuntimeConfigurationApplication.Failed -> application.previous
            RuntimeConfigurationApplication.Unknown -> null
        }
    val pending = inputs.pendingConfigurations[mode] == RuntimeConfigurationPendingStatus.SavedChangesPending
    val statusKey = application.statusKey(pending, reconnecting)
    val message =
        when (val reconnect = inputs.reconnectState) {
            is RunningReconnectState.Failed -> reconnect.reason.message(strings)
            is RunningReconnectState.Cancelled -> strings.getString(R.string.runtime_config_cancelled)
            else -> null
        }
    return StatusAppliedConfigurationUiState(
        visible =
            status != AppStatus.Halted || application is RuntimeConfigurationApplication.Failed || message != null,
        status = strings.getString(statusKey),
        confirmedSummary =
            confirmed?.let {
                // Whitelisted applied facets only; profile names, endpoint hosts and credentials never enter the view.
                confirmedRuntimeSummary(it, strings)
            },
        previous = application !is RuntimeConfigurationApplication.Applied && confirmed != null,
        pending = pending,
        reconnecting = reconnecting,
        // The unknown state needs its meaning and next step; it never makes the panel visible by itself.
        message =
            message
                ?: strings.getString(R.string.runtime_config_unknown_body).takeIf {
                    statusKey == R.string.runtime_config_unknown
                },
        confirmation = application.reconnectConfirmation(mode, status, pending, reconnecting),
        reconnectSettingsIdentity = inputs.reconnectSettingsIdentity,
        reconnectComparison = confirmed?.let { buildReconnectComparison(it, inputs.settings, strings) },
    )
}

private fun RuntimeConfigurationApplication.statusKey(
    pending: Boolean,
    reconnecting: Boolean,
): Int =
    when {
        reconnecting || this is RuntimeConfigurationApplication.Applying -> R.string.runtime_config_applying
        this is RuntimeConfigurationApplication.Failed -> R.string.runtime_config_failed
        pending -> R.string.runtime_config_pending
        this is RuntimeConfigurationApplication.Applied -> R.string.runtime_config_applied
        else -> R.string.runtime_config_unknown
    }

private fun RuntimeConfigurationApplication.reconnectConfirmation(
    mode: com.poyka.ripdpi.data.status.Mode,
    status: AppStatus,
    pending: Boolean,
    reconnecting: Boolean,
): com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest.ConfirmedRuntime? =
    when {
        status != AppStatus.Running -> {
            null
        }

        !pending || reconnecting -> {
            null
        }

        this !is RuntimeConfigurationApplication.Applied -> {
            null
        }

        else -> {
            com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest.ConfirmedRuntime(
                mode,
                configuration.runtimeId,
                configuration.revision,
            )
        }
    }
