package com.poyka.ripdpi.ui.screens.settings.advanced.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.StrategyPackCatalogSourceDownloaded
import com.poyka.ripdpi.data.StrategyPackChannelBeta
import com.poyka.ripdpi.data.StrategyPackChannelStable
import com.poyka.ripdpi.data.StrategyPackRefreshPolicyAutomatic
import com.poyka.ripdpi.data.StrategyPackRefreshPolicyManual
import com.poyka.ripdpi.data.strategy.StrategyPackSettingsModel
import com.poyka.ripdpi.platform.locale.deviceIs24HourFormat
import com.poyka.ripdpi.platform.locale.formatLocalizedTimestamp
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.indicators.StatusIndicator
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.feature.settings.hosts.StrategyPackCatalogUiState
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.StrategyPackPin
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

internal fun LazyListScope.strategyPackSection(
    settings: StrategyPackSettingsModel,
    strategyPackCatalog: StrategyPackCatalogUiState,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
    onRefreshStrategyPackCatalog: () -> Unit,
) {
    item(key = "advanced_strategy_packs") {
        AdvancedSettingsSection(
            title = stringResource(R.string.strategy_pack_section_title),
            testTag = RipDpiTestTags.advancedSection("strategy_packs"),
        ) {
            StrategyPackCatalogStatusCard(
                strategyPackCatalog = strategyPackCatalog,
                onRefreshCatalog = onRefreshStrategyPackCatalog,
            )
            StrategyPackOptionsCard(
                settings = settings,
                strategyPackCatalog = strategyPackCatalog,
                onOptionSelected = onOptionSelected,
            )
        }
    }
}

@Composable
internal fun StrategyPackOptionsCard(
    settings: StrategyPackSettingsModel,
    strategyPackCatalog: StrategyPackCatalogUiState,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
) {
    val pin = StrategyPackPin(settings.pinnedPackId, settings.pinnedPackVersion)
    val packs = strategyPackCatalog.packs.map { StrategyPackPin(it.id, it.version) }
    val pinMissing = pin.id.isNotBlank() && packs.none { it.id == pin.id && pin.version in setOf("", it.version) }
    val pinLabel =
        if (pinMissing) stringResource(R.string.strategy_pack_option_pack_missing, pin.label) else pin.label
    RipDpiCard {
        AdvancedDropdownSetting(
            title = stringResource(R.string.strategy_pack_option_refresh_policy),
            value = settings.refreshPolicy,
            options =
                listOf(StrategyPackRefreshPolicyAutomatic, StrategyPackRefreshPolicyManual)
                    .map { RipDpiDropdownOption(it, stringResource(strategyPackRefreshPolicyLabelResId(it))) }
                    .toImmutableList(),
            setting = AdvancedOptionSetting.StrategyPackRefreshPolicy,
            onSelected = onOptionSelected,
            showDivider = true,
        )
        AdvancedDropdownSetting(
            title = stringResource(R.string.strategy_pack_option_channel),
            value = settings.channel,
            options =
                persistentListOf(
                    RipDpiDropdownOption(
                        StrategyPackChannelStable,
                        stringResource(R.string.strategy_pack_option_channel_stable),
                    ),
                    RipDpiDropdownOption(
                        StrategyPackChannelBeta,
                        stringResource(R.string.strategy_pack_option_channel_beta),
                    ),
                ),
            setting = AdvancedOptionSetting.StrategyPackChannel,
            onSelected = onOptionSelected,
            showDivider = true,
        )
        AdvancedDropdownSetting(
            title = stringResource(R.string.strategy_pack_option_pack),
            value = pin.encode(),
            options =
                buildList {
                    add(RipDpiDropdownOption("", stringResource(R.string.strategy_pack_option_pack_latest)))
                    if (pin.id.isNotBlank() && pin !in packs) add(RipDpiDropdownOption(pin.encode(), pinLabel))
                    packs.distinct().mapTo(this) { RipDpiDropdownOption(it.encode(), it.label) }
                }.toImmutableList(),
            setting = AdvancedOptionSetting.StrategyPackPin,
            onSelected = onOptionSelected,
        )
    }
}

private data class StrategyPackCatalogStatusContent(
    val label: String,
    val body: String,
    val tone: com.poyka.ripdpi.ui.components.indicators.StatusIndicatorTone,
)

@Composable
internal fun StrategyPackCatalogStatusCard(
    strategyPackCatalog: StrategyPackCatalogUiState,
    onRefreshCatalog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val status = rememberStrategyPackCatalogStatus(strategyPackCatalog)
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = deviceIs24HourFormat()
    val lastFetchedAt =
        remember(strategyPackCatalog.lastFetchedAtEpochMillis, locale, is24Hour) {
            strategyPackCatalog.lastFetchedAtEpochMillis?.let { formatLocalizedTimestamp(it, locale, is24Hour) }
        }
    val lastRefreshAttempt =
        remember(strategyPackCatalog.lastRefreshAttemptAtEpochMillis, locale, is24Hour) {
            strategyPackCatalog.lastRefreshAttemptAtEpochMillis?.let { formatLocalizedTimestamp(it, locale, is24Hour) }
        }
    val downloadedBadge = stringResource(R.string.strategy_pack_badge_downloaded)
    val bundledBadge = stringResource(R.string.strategy_pack_badge_bundled)
    val selectedPackBadge =
        strategyPackCatalog.selectedPackId?.let { packId ->
            strategyPackCatalog.selectedPackVersion?.let { version ->
                stringResource(R.string.strategy_pack_badge_selected_pack, packId, version)
            } ?: stringResource(R.string.strategy_pack_badge_selected_pack_id_only, packId)
        }
    val policyBadge = stringResource(strategyPackRefreshPolicyLabelResId(strategyPackCatalog.refreshPolicy))
    val badges =
        remember(
            strategyPackCatalog.source,
            strategyPackCatalog.refreshPolicy,
            selectedPackBadge,
            downloadedBadge,
            bundledBadge,
            policyBadge,
        ) {
            buildList {
                add(
                    if (strategyPackCatalog.source == StrategyPackCatalogSourceDownloaded) {
                        downloadedBadge to SummaryCapsuleTone.Active
                    } else {
                        bundledBadge to SummaryCapsuleTone.Info
                    },
                )
                selectedPackBadge?.let { add(it to SummaryCapsuleTone.Neutral) }
                add(policyBadge to SummaryCapsuleTone.Neutral)
            }
        }

    RipDpiCard(
        modifier = modifier,
        variant = RipDpiCardVariant.Tonal,
    ) {
        StatusIndicator(label = status.label, tone = status.tone)
        Text(
            text = status.body,
            style = type.secondaryBody,
            color = colors.foreground,
        )
        SummaryCapsuleFlow(items = badges)
        StrategyPackMetadataLines(
            strategyPackCatalog = strategyPackCatalog,
            lastFetchedAt = lastFetchedAt,
            lastRefreshAttempt = lastRefreshAttempt,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            RipDpiButton(
                text =
                    if (strategyPackCatalog.isRefreshing) {
                        stringResource(R.string.strategy_pack_refresh_in_progress)
                    } else {
                        stringResource(R.string.strategy_pack_refresh_action)
                    },
                onClick = onRefreshCatalog,
                enabled = strategyPackRefreshEnabled(strategyPackCatalog),
                loading = strategyPackCatalog.isRefreshing,
                variant = RipDpiButtonVariant.Outline,
            )
        }
    }
}

@Composable
private fun StrategyPackMetadataLines(
    strategyPackCatalog: StrategyPackCatalogUiState,
    lastFetchedAt: String?,
    lastRefreshAttempt: String?,
) {
    val type = RipDpiThemeTokens.type
    val colors = RipDpiThemeTokens.colors
    strategyPackCatalog.selectedPackId?.let { packId ->
        ProfileSummaryLine(
            label = stringResource(R.string.strategy_pack_selected_pack_label),
            value =
                strategyPackCatalog.selectedPackVersion?.let { version ->
                    "$packId · $version"
                } ?: packId,
        )
    }
    ProfileSummaryLine(
        label = stringResource(R.string.strategy_pack_last_fetch_label),
        value = lastFetchedAt ?: stringResource(R.string.strategy_pack_last_fetch_never),
    )
    ProfileSummaryLine(
        label = stringResource(R.string.strategy_pack_last_refresh_attempt_label),
        value = lastRefreshAttempt ?: stringResource(R.string.strategy_pack_last_refresh_attempt_never),
    )
    strategyPackCatalog.lastAcceptedSequence?.let { acceptedSequence ->
        ProfileSummaryLine(
            label = stringResource(R.string.strategy_pack_last_accepted_sequence_label),
            value = acceptedSequence.toString(),
        )
    }
    strategyPackCatalog.lastRejectedSequence?.let { rejectedSequence ->
        ProfileSummaryLine(
            label = stringResource(R.string.strategy_pack_last_rejected_sequence_label),
            value = rejectedSequence.toString(),
        )
    }
    strategyPackCatalog.lastRefreshError
        ?.takeIf { strategyPackCatalog.lastRefreshFailureCode != null }
        ?.let { detail ->
            Text(
                text = detail,
                style = type.caption,
                color = colors.mutedForeground,
            )
        }
    Text(
        text = stringResource(R.string.strategy_pack_refresh_source_hint),
        style = type.caption,
        color = colors.mutedForeground,
    )
}

@Composable
private fun rememberStrategyPackCatalogStatus(
    strategyPackCatalog: StrategyPackCatalogUiState,
): StrategyPackCatalogStatusContent {
    val spec = strategyPackCatalogStatusSpec(strategyPackCatalog)
    val body =
        when (spec.bodyArgs.size) {
            0 -> stringResource(spec.bodyResId)
            1 -> stringResource(spec.bodyResId, spec.bodyArgs[0])
            2 -> stringResource(spec.bodyResId, spec.bodyArgs[0], spec.bodyArgs[1])
            else -> error("Unsupported strategy pack status body args size: ${spec.bodyArgs.size}")
        }
    return StrategyPackCatalogStatusContent(
        label = stringResource(spec.labelResId),
        body = body,
        tone = spec.tone,
    )
}
