package com.poyka.ripdpi.ui.shell

import androidx.navigation.NavHostController
import com.poyka.ripdpi.ui.navigation.Route

internal fun NavHostController.navigateToConnectionFromHistory() {
    navigate(Route.Connection) {
        launchSingleTop = true
    }
}

internal fun NavHostController.navigateToDiagnosticsFromHistory() {
    navigate(Route.Diagnostics(autoStartScan = false)) {
        launchSingleTop = true
    }
}
