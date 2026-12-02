package com.poyka.ripdpi.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.session.config.LearnedHostEntry
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.hostAutolearnBlockProviderLabel
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.hostAutolearnBlockSignalLabel
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import java.text.DateFormat
import java.util.Date

@Composable
internal fun LearnedHostDetail(
    host: LearnedHostEntry,
    enabled: Boolean,
    onRecheck: (LearnedHostEntry) -> Unit,
    onForget: (LearnedHostEntry) -> Unit,
) {
    val spacing = RipDpiThemeTokens.spacing
    Column(
        Modifier.padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        val routes = host.preferredGroups.map { stringResource(R.string.host_autolearn_route_group, it) }
        Text(
            if (routes.isEmpty()) {
                stringResource(R.string.host_autolearn_no_preference)
            } else {
                stringResource(R.string.host_autolearn_preferred, routes.joinToString(" → "))
            },
        )
        LearnedHostEvidence(host)
        if (!host.canRecheck) Text(stringResource(R.string.host_autolearn_unavailable, host.host))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            RipDpiButton(
                text = stringResource(R.string.host_autolearn_recheck),
                enabled = enabled && host.canRecheck,
                onClick = { onRecheck(host) },
            )
            RipDpiButton(
                text = stringResource(R.string.confirm_forget_learned_hosts_confirm),
                enabled = enabled,
                onClick = { onForget(host) },
                variant = RipDpiButtonVariant.DestructiveGhost,
            )
        }
    }
}

@Composable
private fun LearnedHostEvidence(host: LearnedHostEntry) {
    val now = System.currentTimeMillis()
    val locale = LocalConfiguration.current.locales[0]
    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale)
    host.groupStats.toSortedMap().forEach { (group, stats) ->
        Text(
            listOfNotNull(
                stringResource(R.string.host_autolearn_route_group, group),
                stringResource(R.string.host_autolearn_group_stats, stats.successCount, stats.failureCount),
                stats.penaltyUntilMs
                    .takeIf {
                        it > now
                    }?.let { stringResource(R.string.host_autolearn_penalty_until, date.format(Date(it))) },
            ).joinToString(" · "),
        )
    }
    host.blockedUntilMs
        ?.takeIf {
            it > now
        }?.let { Text(stringResource(R.string.host_autolearn_block_until, date.format(Date(it)))) }
    val signal = host.lastBlockSignal?.let { hostAutolearnBlockSignalLabel(it) }
    val provider = host.lastBlockProvider?.let(::hostAutolearnBlockProviderLabel)
    if (signal != null) Text(listOfNotNull(signal, provider).joinToString(" · "))
}
