package com.poyka.ripdpi.ui.navigation

import com.poyka.ripdpi.ui.testing.RipDpiTestTags

internal val RipDpiTestTags.connectionRelayCreateProfile: (Route) -> String
    get() = { route -> "connection-relay-create-${sanitize(route.stableRoute)}" }

internal val RipDpiTestTags.screen: (Route) -> String
    get() = { route -> "${route.stableRoute}-screen" }

internal val RipDpiTestTags.bottomNav: (Route) -> String
    get() = { route -> "bottom-nav-${route.stableRoute}" }
