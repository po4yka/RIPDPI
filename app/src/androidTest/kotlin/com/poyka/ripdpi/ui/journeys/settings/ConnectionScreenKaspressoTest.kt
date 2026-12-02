package com.poyka.ripdpi.ui.journeys.settings

import androidx.compose.ui.test.assertIsDisplayed
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.integration.RipDpiKaspressoTest
import com.poyka.ripdpi.integration.automationLaunchIntent
import com.poyka.ripdpi.platform.AutomationDataPreset
import com.poyka.ripdpi.ui.journeys.waitForSettings
import com.poyka.ripdpi.ui.journeys.waitForTag
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Test
import javax.inject.Inject

@HiltAndroidTest
class ConnectionScreenKaspressoTest :
    RipDpiKaspressoTest(
        automationLaunchIntent(
            startRoute = Route.Connection.stableRoute,
            dataPreset = AutomationDataPreset.SettingsReady,
        ),
    ) {
    @Inject
    lateinit var appSettingsRepository: AppSettingsRepository

    @Test
    fun sectionsAndModeChipsSwitchTheVisibleConfiguration() =
        run {
            step("Config opens on the local bypass section with both mode chips") {
                with(ConnectionPage(composeRule)) {
                    awaitScreen()
                    node(vpnChip).assertIsDisplayed()
                    node(proxyChip).assertIsDisplayed()
                    require(localBypassSummary)
                }
            }
            step("The server section shows the VPN summary and relay row") {
                with(ConnectionPage(composeRule)) {
                    click(pathOption("relay"))
                    waitFor(vpnSummary)
                    awaitDisplayed(vpnRelay)
                }
            }
            step("Selecting the proxy chip selects it, deselects VPN and persists proxy mode") {
                with(ConnectionPage(composeRule)) {
                    click(pathOption("direct"))
                    click(proxyChip)
                    awaitSelected(proxyChip)
                    composeRule.waitForSettings(appSettingsRepository) { it.ripdpiMode == Mode.Proxy.preferenceValue }
                    require(localBypassListenAddress)
                    require(localBypassDesync)
                }
            }
            step("Selecting the VPN chip switches back") {
                with(ConnectionPage(composeRule)) {
                    click(vpnChip)
                    awaitSelected(vpnChip)
                    composeRule.waitForSettings(appSettingsRepository) { it.ripdpiMode == Mode.VPN.preferenceValue }
                }
            }
        }

    @Test
    fun dnsRowOpensDnsSettingsAndBackReturnsToConfig() =
        run {
            step("Open DNS settings from the local bypass section") {
                with(ConnectionPage(composeRule)) { click(dnsSettings) }
                DnsSettingsPage(composeRule).awaitScreen()
            }
            step("Back returns to the config screen") {
                device.exploit.pressBack()
                ConnectionPage(composeRule).awaitScreen()
            }
        }

    @Test
    fun scopeChipKeepsTheRecommendedProfileAndCustomOpensTheModeEditor() =
        run {
            step("Select proxy scope") {
                with(ConnectionPage(composeRule)) {
                    click(proxyChip)
                    composeRule.waitForSettings(appSettingsRepository) { it.ripdpiMode == Mode.Proxy.preferenceValue }
                }
            }
            step("The recommended profile stays selected in the profile choices") {
                with(ConnectionPage(composeRule)) {
                    click(profileChange)
                    waitFor(profileChoices)
                    node(preset("recommended")).assertIsDisplayed()
                }
            }
            step("The custom preset opens the mode editor with its fields") {
                with(ConnectionPage(composeRule)) { click(preset("custom")) }
                with(ModeEditorPage(composeRule)) {
                    awaitScreen()
                    node(proxyIp).assertIsDisplayed()
                    node(proxyPort).assertIsDisplayed()
                    require(save)
                }
            }
        }

    @Test
    fun localBypassShowsStrategyAndRetestOpensDiagnostics() =
        run {
            step("Select proxy mode") {
                with(ConnectionPage(composeRule)) {
                    click(proxyChip)
                    awaitSelected(proxyChip)
                }
            }
            step("The direct section shows the bypass strategy") {
                with(ConnectionPage(composeRule)) { awaitDisplayed(localBypassDesync) }
            }
            step("Retest strategies opens diagnostics") {
                with(ConnectionPage(composeRule)) { click(localBypassRetest) }
                composeRule.waitForTag(RipDpiTestTags.screen(Route.Diagnostics()))
            }
        }
}
