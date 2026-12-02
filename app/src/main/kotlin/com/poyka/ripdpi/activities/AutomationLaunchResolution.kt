package com.poyka.ripdpi.activities

import com.poyka.ripdpi.platform.AutomationDataPreset
import com.poyka.ripdpi.platform.AutomationLaunchConfig
import com.poyka.ripdpi.platform.AutomationLaunchContract
import com.poyka.ripdpi.platform.AutomationPermissionPreset
import com.poyka.ripdpi.platform.AutomationServicePreset
import com.poyka.ripdpi.platform.AutomationThemePreset
import com.poyka.ripdpi.ui.navigation.Route

internal fun resolveAutomationLaunchConfig(
    instrumentationArgs: Map<String, Any?> = emptyMap(),
    intentArgs: Map<String, Any?> = emptyMap(),
): AutomationLaunchConfig {
    val enabled =
        readBoolean(
            intentArgs = intentArgs,
            instrumentationArgs = instrumentationArgs,
            key = AutomationLaunchContract.Enabled,
        ) ?: false
    if (!enabled) {
        return AutomationLaunchConfig()
    }

    return AutomationLaunchConfig(
        enabled = true,
        resetState =
            readBoolean(
                intentArgs = intentArgs,
                instrumentationArgs = instrumentationArgs,
                key = AutomationLaunchContract.ResetState,
            ) ?: false,
        startRoute =
            readString(
                intentArgs = intentArgs,
                instrumentationArgs = instrumentationArgs,
                key = AutomationLaunchContract.StartRoute,
            )?.takeIf { it.isNotBlank() && it in ValidAutomationRoutes },
        disableMotion =
            readBoolean(
                intentArgs = intentArgs,
                instrumentationArgs = instrumentationArgs,
                key = AutomationLaunchContract.DisableMotion,
            ) ?: false,
        permissionPreset =
            AutomationPermissionPreset.fromWireValue(
                readString(
                    intentArgs = intentArgs,
                    instrumentationArgs = instrumentationArgs,
                    key = AutomationLaunchContract.PermissionPreset,
                ),
            ) ?: AutomationPermissionPreset.Granted,
        servicePreset =
            AutomationServicePreset.fromWireValue(
                readString(
                    intentArgs = intentArgs,
                    instrumentationArgs = instrumentationArgs,
                    key = AutomationLaunchContract.ServicePreset,
                ),
            ) ?: AutomationServicePreset.Idle,
        dataPreset =
            AutomationDataPreset.fromWireValue(
                readString(
                    intentArgs = intentArgs,
                    instrumentationArgs = instrumentationArgs,
                    key = AutomationLaunchContract.DataPreset,
                ),
            ) ?: AutomationDataPreset.CleanHome,
        themePreset =
            AutomationThemePreset.fromWireValue(
                readString(
                    intentArgs = intentArgs,
                    instrumentationArgs = instrumentationArgs,
                    key = AutomationLaunchContract.Theme,
                ),
            ) ?: AutomationThemePreset.System,
    )
}

private val ValidAutomationRoutes: Set<String> = Route.all.mapTo(linkedSetOf()) { it.stableRoute }

private fun readBoolean(
    intentArgs: Map<String, Any?>,
    instrumentationArgs: Map<String, Any?>,
    key: String,
): Boolean? = parseBoolean(intentArgs[key]) ?: parseBoolean(instrumentationArgs[key])

private fun readString(
    intentArgs: Map<String, Any?>,
    instrumentationArgs: Map<String, Any?>,
    key: String,
): String? = parseString(intentArgs[key]) ?: parseString(instrumentationArgs[key])

private fun parseBoolean(value: Any?): Boolean? =
    when (value) {
        is Boolean -> value
        is String -> value.toBooleanStrictOrNull()
        else -> null
    }

private fun parseString(value: Any?): String? =
    when (value) {
        null -> null
        is String -> value
        else -> value.toString()
    }
