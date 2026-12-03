package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.HostPackPreset
import com.poyka.ripdpi.data.HostPackRuleChanges
import com.poyka.ripdpi.data.HostPackTargetBlacklist
import com.poyka.ripdpi.data.HostPackTargetWhitelist
import com.poyka.ripdpi.data.previewHostPackChanges
import com.poyka.ripdpi.ui.components.buttons.RipDpiIconButton
import com.poyka.ripdpi.ui.components.indicators.RipDpiSpinner
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val RulesPerPage = 5

@Composable
internal fun rememberHostPackRuleChanges(
    uiState: SettingsUiState,
    preset: HostPackPreset,
    targetMode: String,
    applyMode: String,
): HostPackRuleChanges? {
    val current = if (targetMode == HostPackTargetWhitelist) uiState.hostsWhitelist else uiState.hostsBlacklist
    val result = remember(current, preset.hosts, applyMode, targetMode) { mutableStateOf<HostPackRuleChanges?>(null) }
    LaunchedEffect(result) {
        result.value = withContext(Dispatchers.Default) { previewHostPackChanges(current, preset.hosts, applyMode) }
    }
    return result.value
}

@Composable
internal fun HostPackCoveragePreview(
    activeMode: String,
    targetMode: String,
    changes: HostPackRuleChanges?,
) {
    if (changes == null) {
        RipDpiSpinner()
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
        if (targetMode != activeMode) {
            Text(
                text =
                    stringResource(
                        R.string.host_pack_preview_mode,
                        hostModeLabel(activeMode),
                        hostModeLabel(targetMode),
                    ),
                style = RipDpiThemeTokens.type.bodyEmphasis,
            )
        }
        if (changes.isEmpty) {
            Text(stringResource(R.string.host_pack_preview_unchanged), style = RipDpiThemeTokens.type.secondaryBody)
        }
        RuleChanges(R.string.host_pack_preview_added, changes.added)
        RuleChanges(R.string.host_pack_preview_removed, changes.removed)
        RuleChanges(R.string.host_pack_preview_subdomains, changes.includeSubdomains)
        RuleChanges(R.string.host_pack_preview_exact, changes.exactOnly)
        RuleChanges(R.string.host_pack_preview_changed, changes.changed)
    }
}

@Composable
private fun hostModeLabel(mode: String): String =
    stringResource(
        when (mode) {
            HostPackTargetBlacklist -> R.string.host_pack_target_blacklist
            HostPackTargetWhitelist -> R.string.host_pack_target_whitelist
            else -> R.string.semantic_state_off
        },
    )

@Composable
private fun RuleChanges(
    @StringRes title: Int,
    rules: List<String>,
) {
    if (rules.isEmpty()) return
    var first by remember(rules) { mutableIntStateOf(0) }
    val end = (first + RulesPerPage).coerceAtMost(rules.size)
    val label = stringResource(title, rules.size)
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.xs)) {
        Text(label, modifier = Modifier.semantics { heading() }, style = RipDpiThemeTokens.type.bodyEmphasis)
        Text(rules.subList(first, end).joinToString("\n"), style = RipDpiThemeTokens.type.monoSmall)
        if (rules.size > RulesPerPage) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RipDpiIconButton(
                    icon = RipDpiIcons.Back,
                    contentDescription = stringResource(R.string.host_pack_preview_previous, label),
                    onClick = { first = (first - RulesPerPage).coerceAtLeast(0) },
                    enabled = first > 0,
                )
                Text(
                    stringResource(R.string.host_pack_preview_range, first + 1, end, rules.size),
                    style = RipDpiThemeTokens.type.caption,
                )
                RipDpiIconButton(
                    icon = RipDpiIcons.ChevronRight,
                    contentDescription = stringResource(R.string.host_pack_preview_next, label),
                    onClick = { if (end < rules.size) first = end },
                    enabled = end < rules.size,
                )
            }
        }
    }
}
