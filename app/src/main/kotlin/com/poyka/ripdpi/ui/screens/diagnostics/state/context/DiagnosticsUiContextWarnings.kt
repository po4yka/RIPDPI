package com.poyka.ripdpi.ui.screens.diagnostics.state.context

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone

internal fun DiagnosticsUiFactorySupport.buildContextWarnings(
    context: DiagnosticContextModel?,
): List<DiagnosticsEventUiModel> {
    if (context == null) {
        return emptyList()
    }
    return buildList {
        if (context.permissions.vpnPermissionState == "disabled") {
            add(contextWarning("context-vpn-permission", R.string.diagnostics_warn_vpn_permission))
        }
        if (context.permissions.notificationPermissionState == "disabled") {
            add(contextWarning("context-notification-permission", R.string.diagnostics_warn_notification_permission))
        }
        if (context.hasPowerRestriction()) {
            add(contextWarning("context-power-restriction", R.string.diagnostics_warn_power_restriction))
        }
    }
}

private fun DiagnosticContextModel.hasPowerRestriction(): Boolean =
    permissions.dataSaverState == "enabled" || environment.powerSaveModeState == "enabled"

private fun DiagnosticsUiFactorySupport.contextWarning(
    id: String,
    messageRes: Int,
): DiagnosticsEventUiModel =
    DiagnosticsEventUiModel(
        id = id,
        source = "Context",
        severity = "WARN",
        message = context.getString(messageRes),
        createdAtLabel = "now",
        tone = DiagnosticsTone.Warning,
    )
