package com.poyka.ripdpi.ui.shell

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.poyka.ripdpi.ui.navigation.RootModeStrategies
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screens.settings.strategy.RootModeStrategiesRoute

internal fun NavGraphBuilder.addDistributionSettingsRoutes(navController: NavHostController) {
    composable<RootModeStrategies> {
        RootModeStrategiesRoute(
            onBack = { navController.popBackStack() },
            onOpenStrategyConfig = { navController.navigate(Route.StrategyConfig) },
        )
    }
}
