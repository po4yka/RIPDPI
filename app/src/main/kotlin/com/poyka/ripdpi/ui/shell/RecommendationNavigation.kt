package com.poyka.ripdpi.ui.shell

import com.poyka.ripdpi.core.detection.verdict.RecommendationDestination
import com.poyka.ripdpi.ui.navigation.Route

internal fun RecommendationDestination.toRoute(): Route =
    when (this) {
        RecommendationDestination.MODE_SETTINGS -> Route.ModeEditor
        RecommendationDestination.PROXY_SETTINGS -> Route.ConnectionDirect
        RecommendationDestination.DNS_SETTINGS -> Route.DnsSettings
        RecommendationDestination.GENERAL_SETTINGS -> Route.Settings
        RecommendationDestination.ADVANCED_SETTINGS -> Route.AdvancedSettings
    }
