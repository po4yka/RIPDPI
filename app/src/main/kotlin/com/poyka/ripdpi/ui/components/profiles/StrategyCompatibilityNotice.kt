package com.poyka.ripdpi.ui.components.profiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityMode
import com.poyka.ripdpi.service.session.config.StrategyCompatibilityReport
import com.poyka.ripdpi.service.session.config.strategyCompatibilityReport
import com.poyka.ripdpi.ui.components.buttons.RipDpiIconButton
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import kotlinx.coroutines.delay

private const val DraftDelayMillis = 250L
private const val StepsPerPage = 5

@Composable
internal fun StrategyCompatibilityNotice(
    text: String,
    mode: StrategyCompatibilityMode,
    commandLine: Boolean = false,
    conflictingProfiles: Boolean = false,
) {
    if (text.isEmpty()) return
    key(text, mode, commandLine, conflictingProfiles) {
        StrategyCompatibilityNotice(mode) { strategyCompatibilityReport(text, mode, commandLine, conflictingProfiles) }
    }
}

@Composable
internal fun StrategyCompatibilityNotice(
    mode: StrategyCompatibilityMode,
    inspect: suspend () -> StrategyCompatibilityReport?,
) {
    val report by produceState<StrategyCompatibilityReport?>(null) {
        delay(DraftDelayMillis)
        value = inspect()
    }
    report?.let { StrategyCompatibilityDetails(it, mode) }
}

@Composable
internal fun CommandLineProfileNotices(
    text: String,
    mode: StrategyCompatibilityMode?,
    conflictingProfiles: Boolean,
) {
    ProfileReachabilityNotice(text)
    if (mode !=
        null
    ) {
        StrategyCompatibilityNotice(text, mode, commandLine = true, conflictingProfiles = conflictingProfiles)
    }
}

@Composable
internal fun StrategyCompatibilityDetails(
    report: StrategyCompatibilityReport,
    mode: StrategyCompatibilityMode,
) {
    var page by remember(report, mode) { mutableIntStateOf(0) }
    val first = page * StepsPerPage
    val end = (first + StepsPerPage).coerceAtMost(report.rows.size)
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
        Text(
            stringResource(R.string.strategy_compat_title, stringResource(mode.label())),
            modifier = Modifier.semantics { heading() },
            style = RipDpiThemeTokens.type.bodyEmphasis,
        )
        report.issue?.let { Text(stringResource(it.label()), style = RipDpiThemeTokens.type.secondaryBody) }
        if (report.externalHosts) {
            Text(
                stringResource(R.string.strategy_compat_external_hosts),
                style = RipDpiThemeTokens.type.secondaryBody,
            )
        }
        for (row in report.rows.subList(first, end)) {
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                if (row.strategy.isNotBlank()) Text(row.strategy, style = RipDpiThemeTokens.type.caption)
                Text(
                    stringResource(R.string.strategy_compat_step, row.step, row.name),
                    style = RipDpiThemeTokens.type.monoSmall,
                )
                Text(stringResource(row.reason.status.label()), style = RipDpiThemeTokens.type.bodyEmphasis)
                Text(stringResource(row.reason.label()), style = RipDpiThemeTokens.type.secondaryBody)
            }
        }
        if (report.rows.size > StepsPerPage) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RipDpiIconButton(
                    icon = RipDpiIcons.Back,
                    contentDescription = stringResource(R.string.strategy_compat_previous),
                    onClick = { page = (page - 1).coerceAtLeast(0) },
                    enabled = page > 0,
                )
                Text(stringResource(R.string.strategy_compat_range, first + 1, end, report.rows.size))
                RipDpiIconButton(
                    icon = RipDpiIcons.ChevronRight,
                    contentDescription = stringResource(R.string.strategy_compat_next),
                    onClick = { page = (page + 1).coerceAtMost(report.rows.lastIndex / StepsPerPage) },
                    enabled = end < report.rows.size,
                )
            }
        }
    }
}
