package com.poyka.ripdpi.ui.journeys.settings

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.ui.journeys.JourneyPage
import com.poyka.ripdpi.ui.journeys.JourneyRule
import com.poyka.ripdpi.ui.journeys.exists
import com.poyka.ripdpi.ui.journeys.tagStartingWith
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.bottomNav
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.settings.options.ActivationWindowDimension
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting
import com.poyka.ripdpi.ui.screens.settings.options.activationEnd
import com.poyka.ripdpi.ui.screens.settings.options.activationSave
import com.poyka.ripdpi.ui.screens.settings.options.activationStart
import com.poyka.ripdpi.ui.screens.settings.options.advancedInput
import com.poyka.ripdpi.ui.screens.settings.options.advancedOption
import com.poyka.ripdpi.ui.screens.settings.options.advancedSave
import com.poyka.ripdpi.ui.screens.settings.options.advancedToggle
import com.poyka.ripdpi.ui.testing.LogsTestTags
import com.poyka.ripdpi.ui.testing.RipDpiTestTags

private const val ProfileRowPrefix = "connection-relay-profile-row-"

internal class ConnectionPage(
    rule: JourneyRule,
) : JourneyPage<ConnectionPage>(rule, RipDpiTestTags.screen(Route.Connection)) {
    val vpnChip = RipDpiTestTags.connectionScope(Mode.VPN.name)
    val proxyChip = RipDpiTestTags.connectionScope(Mode.Proxy.name)
    val localBypassSummary = RipDpiTestTags.ConnectionDirectSummary
    val localBypassListenAddress = RipDpiTestTags.ConnectionDirectListenAddress
    val localBypassDesync = RipDpiTestTags.ConnectionDirectDesync
    val localBypassRetest = RipDpiTestTags.ConnectionDirectRetest
    val vpnSummary = RipDpiTestTags.ConnectionRelaySummary
    val vpnRelay = RipDpiTestTags.ConnectionRelayRelay
    val vpnAddServerPaste = RipDpiTestTags.ConnectionRelayAddServerPaste
    val vpnAddServerScan = RipDpiTestTags.ConnectionRelayAddServerScan
    val dnsSettings = RipDpiTestTags.ConnectionDnsSettings
    val profileChange = RipDpiTestTags.ConnectionProfileChange
    val profileChoices = RipDpiTestTags.ConnectionProfileChoices
    val bottomNavConfig = RipDpiTestTags.bottomNav(Route.Connection)

    fun pathOption(id: String): String = RipDpiTestTags.connectionPath(id)

    fun preset(id: String): String = RipDpiTestTags.connectionPreset(id)

    fun awaitProfileRow(timeoutMillis: Long = 15_000) {
        rule.waitUntil(timeoutMillis) { rule.exists(tagStartingWith(ProfileRowPrefix)) }
    }
}

internal class ModeEditorPage(
    rule: JourneyRule,
) : JourneyPage<ModeEditorPage>(rule, RipDpiTestTags.screen(Route.ModeEditor)) {
    val proxyIp = RipDpiTestTags.ModeEditorProxyIp
    val proxyPort = RipDpiTestTags.ModeEditorProxyPort
    val save = RipDpiTestTags.ModeEditorSave
    val advanced = RipDpiTestTags.ModeEditorAdvanced
    val maxConnections = RipDpiTestTags.ModeEditorMaxConnections
    val bufferSize = RipDpiTestTags.ModeEditorBufferSize
    val defaultTtl = RipDpiTestTags.ModeEditorDefaultTtl
    val commandLineToggle = RipDpiTestTags.ModeEditorCommandLineToggle
    val commandLineArgs = RipDpiTestTags.ModeEditorCommandLineArgs
    val chainRawToggle = RipDpiTestTags.ModeEditorChainRawToggle
    val chainDsl = RipDpiTestTags.ModeEditorChainDsl
    val validationSnackbar = RipDpiTestTags.ModeEditorValidationSnackbar

    fun replaceText(
        tag: String,
        value: String,
    ) {
        require(tag)
        node(tag).performTextReplacement(value)
    }

    fun expandAdvanced() {
        click(advanced)
        waitFor(maxConnections)
    }
}

internal class DnsSettingsPage(
    rule: JourneyRule,
) : JourneyPage<DnsSettingsPage>(rule, RipDpiTestTags.screen(Route.DnsSettings)) {
    val plainMode = RipDpiTestTags.dnsMode(DnsModePlainUdp)
    val encryptedMode = RipDpiTestTags.dnsMode(DnsModeEncrypted)
    val plainAddress = RipDpiTestTags.DnsPlainAddress
    val plainSave = RipDpiTestTags.DnsPlainSave
    val advanced = RipDpiTestTags.DnsAdvanced

    fun protocolTag(id: String): String = RipDpiTestTags.dnsProtocol(id)
}

internal class AdvancedSettingsPage(
    rule: JourneyRule,
) : JourneyPage<AdvancedSettingsPage>(rule, RipDpiTestTags.screen(Route.AdvancedSettings)) {
    val retentionInput = RipDpiTestTags.advancedInput(AdvancedTextSetting.DiagnosticsHistoryRetentionDays)
    val retentionSave = RipDpiTestTags.advancedSave(AdvancedTextSetting.DiagnosticsHistoryRetentionDays)
    val proxyPortInput = RipDpiTestTags.advancedInput(AdvancedTextSetting.ProxyPort)
    val proxyPortSave = RipDpiTestTags.advancedSave(AdvancedTextSetting.ProxyPort)
    val tlsFingerprintDropdown = RipDpiTestTags.advancedOption(AdvancedOptionSetting.TlsFingerprintProfile)

    fun section(id: String): String = RipDpiTestTags.advancedSection(id)

    fun toggle(setting: AdvancedToggleSetting): String = RipDpiTestTags.advancedToggle(setting)

    fun dropdownOption(
        dropdown: String,
        value: String,
    ): String = RipDpiTestTags.dropdownOption(dropdown, value)

    fun activationStart(dimension: ActivationWindowDimension): String = RipDpiTestTags.activationStart(dimension)

    fun activationEnd(dimension: ActivationWindowDimension): String = RipDpiTestTags.activationEnd(dimension)

    fun activationSave(dimension: ActivationWindowDimension): String = RipDpiTestTags.activationSave(dimension)

    fun hostPackPreset(id: String): String = RipDpiTestTags.hostPackPreset(id)

    fun replaceText(
        tag: String,
        value: String,
    ) {
        require(tag)
        node(tag).performTextReplacement(value)
    }
}

internal class SettingsPage(
    rule: JourneyRule,
) : JourneyPage<SettingsPage>(rule, RipDpiTestTags.screen(Route.Settings)) {
    val themeDropdown = RipDpiTestTags.SettingsThemeDropdown
    val customization = RipDpiTestTags.SettingsCustomization
    val dataTransparency = RipDpiTestTags.SettingsDataTransparency
    val about = RipDpiTestTags.SettingsAbout
    val logs = RipDpiTestTags.SettingsLogs
    val backupPinWarning = RipDpiTestTags.SettingsBackupPinWarning
    val backupPinClear = RipDpiTestTags.SettingsBackupPinClear
    val backupPinClearConfirm = RipDpiTestTags.SettingsBackupPinClearConfirm
    val bottomNavSettings = RipDpiTestTags.bottomNav(Route.Settings)

    fun themeOption(value: String): String = RipDpiTestTags.dropdownOption(themeDropdown, value)
}

internal class LogsEntryPage(
    rule: JourneyRule,
) : JourneyPage<LogsEntryPage>(rule, LogsTestTags.LogsScreen)

internal class AppCustomizationPage(
    rule: JourneyRule,
) : JourneyPage<AppCustomizationPage>(rule, RipDpiTestTags.screen(Route.AppCustomization)) {
    val themedIcon = RipDpiTestTags.CustomizationThemedIcon
    val shapeInfo = RipDpiTestTags.CustomizationShapeInfo
    val shapeInfoSheet = RipDpiTestTags.CustomizationShapeInfoSheet
    val shapeInfoSheetConfirm = RipDpiTestTags.CustomizationShapeInfoSheetConfirm
}

internal class DataTransparencyPage(
    rule: JourneyRule,
) : JourneyPage<DataTransparencyPage>(rule, RipDpiTestTags.screen(Route.DataTransparency))

internal class AboutPage(
    rule: JourneyRule,
) : JourneyPage<AboutPage>(rule, RipDpiTestTags.screen(Route.About)) {
    val sourceCode = RipDpiTestTags.AboutSourceCode
    val readme = RipDpiTestTags.AboutReadme
}

internal class ProfileImportConfirmPage(
    rule: JourneyRule,
) : JourneyPage<ProfileImportConfirmPage>(rule, RipDpiTestTags.screen(Route.ProfileImportConfirm())) {
    fun awaitText(
        text: String,
        timeoutMillis: Long = 10_000,
    ) {
        rule.waitUntil(timeoutMillis) { rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    }

    fun confirmAdd() {
        click(RipDpiTestTags.ImportAdd)
    }

    fun finishWithoutSelecting(timeoutMillis: Long) {
        waitFor(RipDpiTestTags.ImportSelect, timeoutMillis)
        val back = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.navigation_back)
        rule.onNode(hasContentDescription(back)).performClick()
        waitGone(screenTag, timeoutMillis)
    }
}
