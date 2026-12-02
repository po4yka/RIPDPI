package com.poyka.ripdpi.ui.theme.state

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.poyka.ripdpi.ui.theme.LightRipDpiExtendedColors
import com.poyka.ripdpi.ui.theme.RipDpiExtendedColors
import com.poyka.ripdpi.ui.theme.ripDpiLightColorScheme

@Immutable
data class RipDpiStateTokens(
    val banner: RipDpiBannerStateTokens,
    val actuator: RipDpiActuatorStateTokens,
    val route: RipDpiRouteStateTokens,
)

fun ripDpiStateTokens(
    colors: RipDpiExtendedColors,
    colorScheme: ColorScheme,
): RipDpiStateTokens =
    RipDpiStateTokens(
        banner = RipDpiBannerStateTokens(colors),
        actuator = RipDpiActuatorStateTokens(colors, colorScheme),
        route = RipDpiRouteStateTokens(colors, colorScheme),
    )

internal val LocalRipDpiStateTokens =
    staticCompositionLocalOf {
        ripDpiStateTokens(
            colors = LightRipDpiExtendedColors,
            colorScheme = ripDpiLightColorScheme(),
        )
    }
