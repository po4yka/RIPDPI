package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.strategy.AppRoutingPolicyModeOff
import com.poyka.ripdpi.data.strategy.AppRoutingPolicyModePrompt
import com.poyka.ripdpi.data.strategy.DhtMitigationModeBypass
import com.poyka.ripdpi.data.strategy.DhtMitigationModeDropWarn
import com.poyka.ripdpi.data.strategy.DhtMitigationModeOff
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.chrome.RipDpiPanelHeader
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedDropdownSetting
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsSection
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

internal fun LazyListScope.routingProtectionSection(
    uiState: SettingsUiState,
    visualEditorEnabled: Boolean,
    onRoutingPolicyModeSelected: (String) -> Unit,
    onDhtMitigationModeSelected: (String) -> Unit,
    onAntiCorrelationEnabledChanged: (Boolean) -> Unit,
    onAppRoutingPresetEnabledChanged: (String, Boolean) -> Unit,
) {
    item(key = "advanced_routing_protection") {
        val presenter = RoutingProtectionPresenter(AndroidStringResolver(LocalContext.current))
        val sectionEnabled = visualEditorEnabled && !uiState.enableCmdSettings
        val policyOptions = routingProtectionPolicyOptions()
        val dhtOptions = routingProtectionDhtOptions()
        AdvancedSettingsSection(
            title = stringResource(R.string.routing_protection_section_title),
            testTag = RipDpiTestTags.advancedSection("routing_protection"),
        ) {
            RoutingProtectionSummaryCard(uiState = uiState)
            RipDpiCard {
                AdvancedDropdownSetting(
                    title = stringResource(R.string.routing_protection_policy_title),
                    description = stringResource(R.string.routing_protection_policy_body),
                    value = uiState.trafficPolicy.policyMode,
                    enabled = sectionEnabled,
                    options = policyOptions,
                    setting = AdvancedOptionSetting.AppRoutingPolicyMode,
                    onSelected = { _, value -> onRoutingPolicyModeSelected(value) },
                    showDivider = true,
                )
                SettingsRow(
                    title = stringResource(R.string.routing_protection_anti_correlation_title),
                    subtitle = stringResource(R.string.routing_protection_anti_correlation_body),
                    checked = uiState.trafficPolicy.antiCorrelationEnabled,
                    enabled = sectionEnabled && !uiState.trafficPolicy.fullTunnelMode,
                    onCheckedChange = onAntiCorrelationEnabledChanged,
                    showDivider = true,
                )
                AdvancedDropdownSetting(
                    title = stringResource(R.string.routing_protection_dht_title),
                    description = stringResource(R.string.routing_protection_dht_body),
                    value = uiState.trafficPolicy.dhtMitigationMode,
                    enabled = sectionEnabled && !uiState.trafficPolicy.fullTunnelMode,
                    options = dhtOptions,
                    setting = AdvancedOptionSetting.DhtMitigationMode,
                    onSelected = { _, value -> onDhtMitigationModeSelected(value) },
                    showDivider = uiState.trafficPolicy.presets.isNotEmpty(),
                )
                uiState.trafficPolicy.presets.forEachIndexed { index, sourcePreset ->
                    val preset = presenter.preset(sourcePreset)
                    SettingsRow(
                        title = preset.title,
                        subtitle = routingProtectionPresetSubtitle(preset.fixCoverage, preset.detectionMethod),
                        checked = preset.enabled,
                        enabled = sectionEnabled && !uiState.trafficPolicy.fullTunnelMode,
                        onCheckedChange = { enabled -> onAppRoutingPresetEnabledChanged(preset.id, enabled) },
                        showDivider = index != uiState.trafficPolicy.presets.lastIndex,
                    )
                    if (preset.matchedPackages.isNotEmpty()) {
                        Text(
                            text =
                                stringResource(
                                    R.string.routing_protection_detected_packages,
                                    preset.matchedPackages.joinToString(", "),
                                ),
                            style = RipDpiThemeTokens.type.caption,
                            color = RipDpiThemeTokens.colors.mutedForeground,
                            modifier = Modifier.padding(bottom = RipDpiThemeTokens.spacing.sm),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun routingProtectionPolicyOptions(): ImmutableList<RipDpiDropdownOption<String>> =
    persistentListOf(
        RipDpiDropdownOption(
            value = AppRoutingPolicyModePrompt,
            label = stringResource(R.string.routing_protection_policy_prompt_title),
        ),
        RipDpiDropdownOption(
            value = AppRoutingPolicyModeOff,
            label = stringResource(R.string.routing_protection_policy_off_title),
        ),
    )

@Composable
private fun routingProtectionDhtOptions(): ImmutableList<RipDpiDropdownOption<String>> =
    persistentListOf(
        RipDpiDropdownOption(
            value = DhtMitigationModeOff,
            label = stringResource(R.string.routing_protection_dht_off_title),
        ),
        RipDpiDropdownOption(
            value = DhtMitigationModeBypass,
            label = stringResource(R.string.routing_protection_dht_bypass_title),
        ),
        RipDpiDropdownOption(
            value = DhtMitigationModeDropWarn,
            label = stringResource(R.string.routing_protection_dht_drop_warn_title),
        ),
    )

private fun routingProtectionPresetSubtitle(
    fixCoverage: String,
    detectionMethod: String,
): String =
    buildString {
        append(fixCoverage)
        if (detectionMethod.isNotBlank()) {
            append(" (")
            append(detectionMethod)
            append(")")
        }
    }

@Composable
private fun RoutingProtectionSummaryCard(
    uiState: SettingsUiState,
    modifier: Modifier = Modifier,
) {
    val presenter = RoutingProtectionPresenter(AndroidStringResolver(LocalContext.current))
    val spacing = RipDpiThemeTokens.spacing
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    RipDpiCard(variant = RipDpiCardVariant.Tonal, modifier = modifier.padding(bottom = spacing.sm)) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
            RipDpiPanelHeader(title = stringResource(R.string.routing_protection_summary_title))
            Text(
                text =
                    if (uiState.trafficPolicy.fullTunnelMode) {
                        stringResource(R.string.routing_protection_full_tunnel_active)
                    } else {
                        stringResource(
                            R.string.routing_protection_summary_body,
                            uiState.trafficPolicy.detectedAppCount,
                            uiState.trafficPolicy.enabledPresetCount,
                        )
                    },
                style = type.secondaryBody,
                color = colors.foreground,
            )
            Text(
                text = presenter.disclosure(),
                style = type.caption,
                color = colors.mutedForeground,
            )
            uiState.trafficPolicy.suggestions.forEach { sourceSuggestion ->
                val suggestion = presenter.suggestion(sourceSuggestion)
                Text(
                    text =
                        stringResource(
                            R.string.routing_protection_suggestion_line,
                            suggestion.title,
                            suggestion.body,
                        ),
                    style = type.caption,
                    color = colors.mutedForeground,
                )
            }
        }
    }
}
