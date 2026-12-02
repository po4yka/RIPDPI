package com.poyka.ripdpi.activities

import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.platform.AutomationDataPreset
import com.poyka.ripdpi.platform.AutomationLaunchConfig
import com.poyka.ripdpi.platform.AutomationLaunchContract
import com.poyka.ripdpi.platform.AutomationPermissionPreset
import com.poyka.ripdpi.platform.AutomationServicePreset
import com.poyka.ripdpi.platform.AutomationThemePreset
import com.poyka.ripdpi.ui.navigation.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationLaunchContractTest {
    @Test
    fun `intent extras override instrumentation args`() {
        val config =
            resolveAutomationLaunchConfig(
                instrumentationArgs =
                    mapOf(
                        AutomationLaunchContract.Enabled to "true",
                        AutomationLaunchContract.StartRoute to Route.Status.stableRoute,
                        AutomationLaunchContract.DisableMotion to "false",
                        AutomationLaunchContract.PermissionPreset to AutomationPermissionPreset.Granted.wireValue,
                        AutomationLaunchContract.ServicePreset to AutomationServicePreset.Idle.wireValue,
                        AutomationLaunchContract.DataPreset to AutomationDataPreset.CleanHome.wireValue,
                        AutomationLaunchContract.Theme to AutomationThemePreset.Light.wireValue,
                    ),
                intentArgs =
                    mapOf(
                        AutomationLaunchContract.Enabled to true,
                        AutomationLaunchContract.StartRoute to Route.AdvancedSettings.stableRoute,
                        AutomationLaunchContract.DisableMotion to true,
                        AutomationLaunchContract.PermissionPreset to AutomationPermissionPreset.VpnMissing.wireValue,
                        AutomationLaunchContract.ServicePreset to AutomationServicePreset.ConnectedVpn.wireValue,
                        AutomationLaunchContract.DataPreset to AutomationDataPreset.BiometricLocked.wireValue,
                        AutomationLaunchContract.Theme to AutomationThemePreset.Dark.wireValue,
                    ),
            )

        assertEquals(
            AutomationLaunchConfig(
                enabled = true,
                startRoute = Route.AdvancedSettings.stableRoute,
                disableMotion = true,
                permissionPreset = AutomationPermissionPreset.VpnMissing,
                servicePreset = AutomationServicePreset.ConnectedVpn,
                dataPreset = AutomationDataPreset.BiometricLocked,
                themePreset = AutomationThemePreset.Dark,
            ),
            config,
        )
    }

    @Test
    fun `unknown values fall back to defaults and invalid route is ignored`() {
        val config =
            resolveAutomationLaunchConfig(
                instrumentationArgs =
                    mapOf(
                        AutomationLaunchContract.Enabled to "true",
                        AutomationLaunchContract.StartRoute to "not_a_route",
                        AutomationLaunchContract.PermissionPreset to "invalid_permission",
                        AutomationLaunchContract.ServicePreset to "invalid_service",
                        AutomationLaunchContract.DataPreset to "invalid_data",
                        AutomationLaunchContract.Theme to "invalid_theme",
                    ),
            )

        assertEquals(true, config.enabled)
        assertNull(config.startRoute)
        assertEquals(AutomationPermissionPreset.Granted, config.permissionPreset)
        assertEquals(AutomationServicePreset.Idle, config.servicePreset)
        assertEquals(AutomationDataPreset.CleanHome, config.dataPreset)
        assertEquals(AutomationThemePreset.System, config.themePreset)
    }

    @Test
    fun `root strategies launch route is accepted in extended distributions`() {
        val rootRoute = "root_mode_strategies"
        val config =
            resolveAutomationLaunchConfig(
                intentArgs =
                    mapOf(
                        AutomationLaunchContract.Enabled to true,
                        AutomationLaunchContract.StartRoute to rootRoute,
                    ),
            )

        assertEquals(rootRoute.takeUnless { BuildConfig.DISTRIBUTION_CHANNEL == "play" }, config.startRoute)
    }

    @Test
    fun `disabled automation ignores auxiliary values`() {
        val config =
            resolveAutomationLaunchConfig(
                instrumentationArgs =
                    mapOf(
                        AutomationLaunchContract.Enabled to "false",
                        AutomationLaunchContract.ResetState to "true",
                        AutomationLaunchContract.StartRoute to Route.Diagnostics().stableRoute,
                        AutomationLaunchContract.DisableMotion to "true",
                    ),
            )

        assertFalse(config.enabled)
        assertEquals(AutomationLaunchConfig(), config)
    }
}
