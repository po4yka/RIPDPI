package com.poyka.ripdpi.ui.theme.state

import com.poyka.ripdpi.ui.components.feedback.WarningBannerTone
import com.poyka.ripdpi.ui.theme.LightRipDpiExtendedColors
import com.poyka.ripdpi.ui.theme.ripDpiLightColorScheme
import com.poyka.ripdpi.ui.theme.style.DefaultRipDpiStateRoleMappings
import org.junit.Assert.assertEquals
import org.junit.Test

class RipDpiStateTokensTest {
    private val tokens =
        ripDpiStateTokens(
            colors = LightRipDpiExtendedColors,
            colorScheme = ripDpiLightColorScheme(),
        )

    @Test
    fun `warning banner resolves semantic warning surface`() {
        val style = tokens.banner.resolve(RipDpiBannerStateRole.Warning)

        assertEquals(LightRipDpiExtendedColors.warningContainer, style.container)
        assertEquals(LightRipDpiExtendedColors.warning, style.icon)
        assertEquals(LightRipDpiExtendedColors.warningContainerForeground, style.title)
    }

    @Test
    fun `route states resolve semantic availability surfaces`() {
        val active = tokens.route.resolve(RipDpiRouteAvailabilityStateRole.Active)
        val setup = tokens.route.resolve(RipDpiRouteAvailabilityStateRole.NeedsSetup)
        val failed = tokens.route.resolve(RipDpiRouteAvailabilityStateRole.Failed)

        assertEquals(LightRipDpiExtendedColors.foreground, active.container)
        assertEquals(LightRipDpiExtendedColors.background, active.content)
        assertEquals(LightRipDpiExtendedColors.infoContainer, setup.container)
        assertEquals(LightRipDpiExtendedColors.destructiveContainer, failed.container)
        assertEquals(LightRipDpiExtendedColors.destructive, failed.border)
    }

    @Test
    fun `state role mappings centralize component variant translation`() {
        assertEquals(
            RipDpiBannerStateRole.Restricted,
            DefaultRipDpiStateRoleMappings.banner.fromTone(WarningBannerTone.Restricted),
        )
    }
}
